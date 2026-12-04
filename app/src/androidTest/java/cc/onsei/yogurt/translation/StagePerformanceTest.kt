package cc.onsei.yogurt.translation

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.*
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.ui.library.LibraryViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

/** Opt-in measurements in an isolated application installation; no network or account needed. */
class StagePerformanceTest {
    @Test fun libraryAndSubtitles() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val fixture = args.getString("fullFixture")
        assumeNotNull(fixture)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        repeat(3) { round ->
            val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
            val folder = Files.createTempDirectory(app.filesDir.toPath(), "perf").toFile()
            val media = File(requireNotNull(fixture)).copyTo(folder.resolve("speech.mp3"))
            val work = Work("perf","Perf")
            val tracks = (1L..4096L).map { Track(id = it, workId = work.id, title = "Track $it", trackNumber = it.toInt(),
                fileUri = Uri.fromFile(if (it == 1L) media else folder.resolve("$it.wav")).toString()) }
            val vm = withContext(Dispatchers.Main) { LibraryViewModel(LibraryRepository(db), app.playbackManager) }
            val engine = TrackSubtitleGenerator(app)
            val task = SubtitleTask.CHINESE
            val cache = TranslationCache(app.noBackupFilesDir.resolve("${task.cacheDirectory}/${subtitleKey(tracks.first())}.json"))
            try {
                db.workDao().insertWork(work)
                db.trackDao().insertTracks(tracks)
                val start = SystemClock.elapsedRealtime()
                val changes = AtomicInteger()
                val observer = launch { vm.uiState.collect { if (it.totalTrackCount == tracks.size) changes.incrementAndGet() } }
                withTimeout(15000) { vm.uiState.first { it.totalTrackCount == tracks.size } }
                val libraryMs = SystemClock.elapsedRealtime() - start
                delay(100)
                val initial = changes.get()
                repeat(5) { db.trackDao().updatePlaybackPosition(1L,(it + 1L) * 5000); delay(200) }
                val emissions = changes.get() - initial
                observer.cancelAndJoin()
                val pickerStart = SystemClock.elapsedRealtime()
                engine.completedTracks(tracks.take(100), task)
                val pickerMs = SystemClock.elapsedRealtime() - pickerStart
                val testFile = folder.resolve("snapshot.vtt")
                val store = GeneratedSubtitleStore(TranslationCache(folder.resolve("checkpoint.json")),task,
                    subtitleDirectory(app, Uri.fromFile(testFile), task))
                val saved = Checkpoint()
                var written = 0L
                val writesStart = SystemClock.elapsedRealtime()
                for (i in 0 until 160) {
                    saved.windows[Window(i*100, (i+1)*100)] = listOf(Cue(i.toDouble(), i + 0.8,"字幕 $i"))
                    store.save(saved)
                    written += folder.resolve("sub/snapshot.vtt.zh.vtt").length()
                }
                val writesMs = SystemClock.elapsedRealtime() - writesStart
                val fullStart = SystemClock.elapsedRealtime()
                engine.generate(tracks.first(), task, app.noBackupFilesDir.resolve(task.defaultModel.modelName), { 0L }) { _,_,_ -> }
                val fullMs = SystemClock.elapsedRealtime() - fullStart
                assertTrue(cache.read().complete)
                Log.i("YogurtPerf","round=$round libraryMs=$libraryMs emissions=$emissions pickerMs=$pickerMs writeMs=$writesMs vttBytes=$written fullMs=$fullMs")
            } finally { vm.viewModelScope.cancel(); cache.delete(); db.close(); folder.deleteRecursively() }
        }
    }
}

/** Measures reopening the model separately from another decode using the same resident handle. */
class ResidentModelTest {
    @Test fun timeModelOpenAndRepeatedDecode() = runBlocking {
        val fixture = InstrumentationRegistry.getArguments().getString("midTrackFixture")
        assumeNotNull(fixture)
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val input = requireNotNull(priorityInput(app, Uri.fromFile(File(requireNotNull(fixture))), 31000, null, emptySet()))
        repeat(3) { round ->
            val order = SubtitleTask.entries.let { if (round % 2 == 0) it else it.reversed() }
            for (task in order) {
                val start = SystemClock.elapsedRealtime()
                val handle = NativeWhisper.open(app.noBackupFilesDir.resolve(task.defaultModel.modelName).absolutePath, task == SubtitleTask.JAPANESE)
                check(handle != 0L)
                try {
                    val opened = SystemClock.elapsedRealtime()
                    checkNotNull(NativeWhisper.decode(handle, input.pcm))
                    val first = SystemClock.elapsedRealtime()
                    checkNotNull(NativeWhisper.decode(handle, input.pcm))
                    val second = SystemClock.elapsedRealtime()
                    Log.i("YogurtWarm", "round=$round task=$task openMs=${opened-start} firstDecodeMs=${first-opened} residentDecodeMs=${second-first}")
                } finally { NativeWhisper.close(handle) }
            }
        }
    }
}
