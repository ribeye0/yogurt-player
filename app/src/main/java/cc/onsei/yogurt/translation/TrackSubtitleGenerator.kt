package cc.onsei.yogurt.translation

import android.content.Context
import android.net.Uri
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.revised
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

internal fun subtitleKey(track: Track): String = MessageDigest.getInstance("SHA-256")
    .digest("${track.id}:${track.subtitleIdentityUri ?: track.fileUri}".encodeToByteArray()).toHex()

/** Shared by playback and whole-work jobs. Hold the storage lock only while touching files. */
internal class TrackSubtitleGenerator(private val context: Context) {
    private val inference = Mutex()
    private val storage = Any()
    private var generating: Pair<String, SubtitleTask>? = null

    /** Only commit the exact script the user reviewed, never a newer generation. */
    fun revise(track: Track, task: SubtitleTask, expected: List<Cue>, changes: Map<Int, String>) =
        synchronized(storage) {
            check(generating != (subtitleKey(track) to task))
            val store = storeFor(track, task)
            val saved = store.restore()
            check(saved.cues() == expected)
            val updated = expected.revised(changes)
            var start = 0
            for (window in saved.windows.keys.sortedBy { it.start }) {
                val end = start + saved.windows.getValue(window).size
                saved.windows[window] = updated.subList(start, end)
                start = end
            }
            val revised = saved.copy(revision = Math.addExact(saved.revision, 1L))
            require(GeneratedVtt.encode(task, revised).encodeToByteArray().size <= 16 * 1024 * 1024)
            store.save(revised)
            updated to store.issue
        }

    suspend fun recognizeLine(track: Track, task: SubtitleTask, model: File, range: LineRange, original: String) =
        withContext(Dispatchers.IO) {
            if (!inference.tryLock()) return@withContext LineResult.Busy
            try {
                recognizeClip(context, Uri.parse(track.fileUri), task, model, range, original)
            } finally {
                inference.unlock()
            }
        }

    private fun cacheFor(track: Track, task: SubtitleTask) =
        TranslationCache(File(context.noBackupFilesDir, "${task.cacheDirectory}/${subtitleKey(track)}.json"))

    fun discardPrivateCaches(tracks: List<Track>) = synchronized(storage) {
        for (track in tracks) for (task in SubtitleTask.entries) cacheFor(track, task).delete()
    }

    fun storeFor(track: Track, task: SubtitleTask): GeneratedSubtitleStore {
        val audio = Uri.parse(track.fileUri)
        return GeneratedSubtitleStore(cacheFor(track, task), task, subtitleDirectory(context, audio, task),
            subtitleDirectory(context, audio, task, legacy = true))
    }

    suspend fun completedTracks(tracks: List<Track>, task: SubtitleTask): Set<Long> = withContext(Dispatchers.IO) {
        buildSet {
            for (track in tracks) {
                currentCoroutineContext().ensureActive()
                if (synchronized(storage) { storeFor(track, task).isComplete() }) add(track.id)
            }
        }
    }

    suspend fun savedProgress(track: Track, task: SubtitleTask) = withContext(Dispatchers.IO) {
        synchronized(storage) { storeFor(track, task).inspectProgress() }
    }

    fun restore(cache: GeneratedSubtitleStore) = synchronized(storage) { cache.restore() }
    fun delete(cache: GeneratedSubtitleStore) = synchronized(storage) { cache.delete() }

    private suspend fun <T> duringInference(track: Track, task: SubtitleTask, block: suspend () -> T): T =
        inference.withLock {
            synchronized(storage) { generating = subtitleKey(track) to task }
            try { block() } finally { synchronized(storage) { generating = null } }
        }

    suspend fun generate(
        current: Track, task: SubtitleTask, model: File, positionMs: () -> Long,
        publish: suspend (Checkpoint, TranslationPhase, SubtitleStorageIssue?) -> Unit,
    ) = withContext(Dispatchers.IO) {
        duringInference(current, task) {
            val cache = storeFor(current, task)
            val saved = restore(cache)
            if (saved.complete) {
                publish(saved, TranslationPhase.COMPLETE, cache.issue)
                return@duringInference
            }
            val uri = Uri.parse(current.fileUri)
            val alternate = synchronized(storage) { cacheFor(current, SubtitleTask.entries.single { it != task }).read() }
            val pcm = File.createTempFile("offline-subtitles-", ".pcm", SubtitleScratch.directory(context))
            var whisper = 0L
            fun position() = (positionMs().coerceAtLeast(0) / 10).coerceAtMost(Int.MAX_VALUE - 6200L).toInt()
            suspend fun saveProgress() {
                val owner = currentCoroutineContext()
                synchronized(storage) {
                    owner.ensureActive()
                    cache.saveProgress(saved)
                }
                publish(saved, if (saved.complete) TranslationPhase.COMPLETE else TranslationPhase.TRANSLATING, cache.issue)
            }
            suspend fun infer(input: SubtitleInput) {
                currentCoroutineContext().ensureActive()
                if (whisper == 0L) {
                    whisper = NativeWhisper.open(model.path, task == SubtitleTask.JAPANESE)
                    check(whisper != 0L)
                }
                val utf8 = checkNotNull(NativeWhisper.decode(whisper, input.pcm))
                currentCoroutineContext().ensureActive()
                saved.windows[input.window] = translatedCues(input.window, utf8)
            }

            try {
                val knownPlan = saved.plan ?: alternate.plan
                val initialPosition = position()
                val first = priorityInput(context, uri, initialPosition, knownPlan, saved.windows.keys)
                suspend fun publishPriority(input: SubtitleInput) {
                    infer(input)
                    saveProgress()
                }
                // Give Whisper the CPU until the first result is on screen.
                if (first != null) {
                    publish(saved, TranslationPhase.TRANSLATING, cache.issue)
                    publishPriority(first)
                }
                coroutineScope {
                    // Only the complete scan can certify silence and the final window count.
                    val full = async(Dispatchers.IO) {
                        decodeTrack(context, uri, pcm)
                        RandomAccessFile(pcm, "r").use { reader ->
                            val duration = (reader.length() + 31) / 32
                            val plan = saved.plan.takeIf { saved.durationMs == duration }
                                ?: alternate.plan.takeIf { alternate.durationMs == duration }
                                ?: detectWindows(context, reader)
                            duration to plan
                        }
                    }
                    var recent = first
                    var requested = initialPosition
                    while (recent != null && !full.isCompleted) {
                        val now = position()
                        requested = if (now in minOf(requested, recent.window.start)..recent.window.end)
                            recent.window.end else now
                        recent = priorityInput(context, uri, requested, knownPlan, saved.windows.keys, singleBlock = true)
                        if (recent != null && !full.isCompleted) publishPriority(recent)
                    }
                    val (duration, plan) = full.await()
                    saved.durationMs = duration
                    val windows = includeCompleted(plan, saved.windows.keys)
                    saved.plan = windows
                    val pending = windows.filterNot { it in saved.windows }.toMutableList()
                    saved.complete = pending.isEmpty()
                    saveProgress()
                    RandomAccessFile(pcm, "r").use { reader ->
                        while (pending.isNotEmpty()) {
                            val window = checkNotNull(nextWindow(pending, position()))
                            infer(SubtitleInput(window, reader.samples(window.start, window.end)))
                            pending.remove(window)
                            saved.complete = pending.isEmpty()
                            saveProgress()
                        }
                    }
                }
            } finally {
                try {
                    synchronized(storage) { cache.flush() }
                } finally {
                    if (whisper != 0L) NativeWhisper.close(whisper)
                    pcm.delete()
                }
            }
        }
    }
}
