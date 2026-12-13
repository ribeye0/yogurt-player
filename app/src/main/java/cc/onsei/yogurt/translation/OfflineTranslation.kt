package cc.onsei.yogurt.translation

import android.content.Context
import android.net.Uri
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.ManualSubtitle
import cc.onsei.yogurt.data.repository.ManualSubtitleStore
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.revised
import cc.onsei.yogurt.data.repository.SubtitleRevisions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class TranslationPhase { IDLE, PREPARING, TRANSLATING, COMPLETE, ERROR, DELETING, DELETE_FAILED }

internal enum class ScriptSaveResult { SAVED, LOCAL_ONLY, GENERATING, FAILED }

enum class SubtitleSource { SUPPLIED, GENERATED, HIDDEN, MANUAL }

data class TranslationStatus(
    val phase: TranslationPhase = TranslationPhase.IDLE,
    val source: SubtitleSource = SubtitleSource.HIDDEN,
    val task: SubtitleTask = SubtitleTask.CHINESE,
    val completed: Int = 0,
    val total: Int = 0,
    val cues: List<Cue> = emptyList(),
    val ready: List<SubtitleSpan> = emptyList(),
    val durationMs: Long = 0,
    val storageIssue: SubtitleStorageIssue? = null,
    val manual: ManualSubtitle? = null,
    val manualReadFailed: Boolean = false,
) {
    val selected get() = source == SubtitleSource.GENERATED
    val displayCues: List<Cue>? get() = when (source) {
        SubtitleSource.MANUAL -> manual?.displayCues.orEmpty()
        SubtitleSource.SUPPLIED -> null
        SubtitleSource.GENERATED -> cues
        SubtitleSource.HIDDEN -> emptyList()
    }
    val canDelete get() = phase != TranslationPhase.DELETING &&
        (completed > 0 || total > 0 || running || phase == TranslationPhase.COMPLETE || phase == TranslationPhase.DELETE_FAILED)
    val running get() = phase == TranslationPhase.PREPARING || phase == TranslationPhase.TRANSLATING
}

/** Shared application coordinator for playback and foreground batch jobs. */
class OfflineTranslation(
    private val context: Context,
    private val scope: CoroutineScope,
    private val database: YogurtDatabase,
    private val playhead: (() -> Long)? = null,
    private val display: (List<Cue>?) -> Unit = {},
) {
    @Volatile internal var playbackPositionMs = 0L
    private fun positionMs() = playhead?.invoke() ?: playbackPositionMs
    private val models = SubtitleModelSpec.entries.associateWith { TranslationModel(context, scope, it) }
    private val modelPreferences = context.getSharedPreferences("subtitle-models", Context.MODE_PRIVATE)
    private val selectedJapanese = MutableStateFlow(SubtitleTask.JAPANESE.models.firstOrNull {
        it.name == modelPreferences.getString("japanese", null)
    } ?: SubtitleTask.JAPANESE.defaultModel)
    val japaneseModel = selectedJapanese.asStateFlow()

    fun modelFor(spec: SubtitleModelSpec) = models.getValue(spec)
    fun modelFor(task: SubtitleTask) = modelFor(if (task == SubtitleTask.JAPANESE) japaneseModel.value else task.defaultModel)

    fun selectJapaneseModel(spec: SubtitleModelSpec) {
        require(spec in SubtitleTask.JAPANESE.models)
        if (!canChangeJapaneseModel(state.value, batch.state.value)) return
        modelPreferences.edit().putString("japanese", spec.name).apply()
        selectedJapanese.value = spec
    }

    val model get() = modelFor(state.value.task)
    private val status = MutableStateFlow(TranslationStatus())
    val state = status.asStateFlow()
    private val generator = TrackSubtitleGenerator(context)
    internal suspend fun completedTracks(tracks: List<Track>, task: SubtitleTask) = generator.completedTracks(tracks, task)

    internal suspend fun savedProgress(track: Track, task: SubtitleTask) = generator.savedProgress(track, task)

    val batch = WorkSubtitleBatch(database, scope,
        modelReady = { modelFor(it).state.value.ready },
        startService = { SubtitleBatchService.start(context, it) },
        canStart = { !state.value.running && state.value.phase != TranslationPhase.DELETING },
        exitReason = { pid, since -> interruptedProcess(context, pid, since) },
        awaitInstalled = { spec -> modelFor(spec).state.first { it.ready } },
        process = { target, task, progress ->
            modelFor(task).withModelFile { file ->
                generator.generate(target, task, file, {
                    val playing = track
                    if (playing?.id == target.id && playing.fileUri == target.fileUri) positionMs() else 0L
                }) { saved, phase, issue ->
                    withContext(Dispatchers.Main.immediate) {
                        progress(saved.windows.size, saved.plan?.size ?: 0, issue)
                        if (target.id == track?.id && target.fileUri == track?.fileUri && state.value.task == task) {
                            publish(saved, if (phase == TranslationPhase.COMPLETE) phase else TranslationPhase.IDLE, issue)
                        }
                    }
                }
            }
        })
    private val engine = Mutex()
    private var job: Job? = null
    @Volatile private var track: Track? = null
    private var key = ""
    private val selections = context.getSharedPreferences("subtitle-source", Context.MODE_PRIVATE)

    private val revisions = SubtitleRevisions(context)
    private val manualStore = ManualSubtitleStore(context)
    private val manualLock = Mutex()
    private var manualRead: Job? = null

    internal suspend fun detachDeletingWork(workId: String) {
        if (track?.workId != workId) return
        if (state.value.running || state.value.phase == TranslationPhase.DELETING)
            throw cc.onsei.yogurt.data.repository.WorkDeletionIssue(cc.onsei.yogurt.R.string.delete_local_busy)
        val loading = job
        attach(null)
        loading?.join()
    }

    // The original picked document can belong to another work. Only touch our own private copies.
    internal suspend fun discardLocalCopies(tracks: List<Track>) = manualLock.withLock {
        withContext(Dispatchers.IO) {
            generator.discardPrivateCaches(tracks)
            val keys = tracks.mapTo(mutableSetOf(), ::subtitleKey)
            keys.forEach(manualStore::deleteCopy)
            keys.forEach(revisions::delete)
            val edit = selections.edit()
            selections.all.keys.filter { it.substringBefore('.') in keys }.forEach(edit::remove)
            if (!edit.commit()) throw java.io.IOException("Could not clear subtitle preferences")
        }
    }

    internal fun importManualSubtitle(targetKey: String, uri: Uri, trackId: Long? = null, onResult: (Boolean) -> Unit) {
        scope.launch {
            val imported = try {
                manualLock.withLock {
                    if (trackId != null) {
                        val owner = database.trackDao().getTrackById(trackId)
                        if (owner == null || subtitleKey(owner) != targetKey || database.workDeletionDao().pending(owner.workId))
                            return@withLock false
                    }
                    val subtitle = withContext(Dispatchers.IO) { manualStore.import(targetKey, uri).withRevisions(targetKey) }.withOffset(targetKey)
                    selections.edit().putString("$targetKey.manual", subtitle.name)
                        .putString("$targetKey.source", SubtitleSource.MANUAL.name).apply()
                    if (track != null && key == targetKey) {
                        status.value = status.value.copy(source = SubtitleSource.MANUAL,
                            manual = subtitle, manualReadFailed = false)
                        display(subtitle.displayCues)
                    }
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            onResult(imported)
        }
    }

    private fun ManualSubtitle.withRevisions(targetKey: String) =
        copy(cues = revisions.load(targetKey, fingerprint, cues))

    internal suspend fun suppliedRevisions(target: Track, cues: List<Cue>) = manualLock.withLock {
        revisions.load(subtitleKey(target), "supplied", cues)
    }

    internal suspend fun recognizeLine(
        target: Track, task: SubtitleTask, cues: List<Cue>, index: Int, spec: SubtitleModelSpec, paddingMs: Int,
    ): LineResult {
        fun matches(): Boolean {
            val current = state.value
            return track?.id == target.id && track?.fileUri == target.fileUri &&
                current.selected && current.task == task && current.cues == cues && index in cues.indices
        }
        if (!matches() || spec !in task.models || state.value.phase == TranslationPhase.DELETING)
            return LineResult.Failed
        if (state.value.running || batch.state.value.running) return LineResult.Busy
        val model = modelFor(spec)
        return try {
            val range = lineRange(cues, index, paddingMs)
            val result = model.withModelFile { file ->
                if (!model.state.value.ready) return@withModelFile LineResult.Failed
                generator.recognizeLine(target, task, file, range, cues[index].text)
            }
            if (matches()) result else LineResult.Failed
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            LineResult.Failed
        } catch (_: LinkageError) {
            LineResult.Failed
        }
    }

    // Run in application scope: leaving the reader must not cancel a confirmed save.
    internal fun editScript(target: Track, before: TranslationStatus, expected: List<Cue>,
        changes: Map<Int, String>, supplied: () -> List<Cue>, updateSupplied: (List<Cue>) -> Unit,
        done: (ScriptSaveResult) -> Unit) {
        val targetKey = subtitleKey(target)
        scope.launch {
            val result = try {
                manualLock.withLock {
                    check(track != null && key == targetKey && state.value.source == before.source)
                    when (before.source) {
                        SubtitleSource.SUPPLIED -> {
                            check(target.subtitleUri == track?.subtitleUri && supplied() == expected)
                            val revised = withContext(Dispatchers.IO) {
                                expected.revised(changes).also { revisions.save(targetKey, "supplied", it) }
                            }
                            if (key == targetKey && target.subtitleUri == track?.subtitleUri) updateSupplied(revised)
                        }
                        SubtitleSource.MANUAL -> {
                            val manual = requireNotNull(before.manual)
                            check(state.value.manual == manual && manual.displayCues == expected)
                            val updated = withContext(Dispatchers.IO) {
                                manual.reviseDisplayed(changes).also { revisions.save(targetKey, manual.fingerprint, it.cues) }
                            }
                            val current = state.value
                            if (key == targetKey && current.manual?.fingerprint == manual.fingerprint) {
                                status.value = current.copy(manual = updated.withOffset(targetKey))
                                if (current.source == SubtitleSource.MANUAL) display(status.value.displayCues)
                            }
                        }
                        SubtitleSource.GENERATED -> {
                            if (state.value.running || batch.state.value.covers(target, before.task))
                                return@withLock ScriptSaveResult.GENERATING
                            return@withLock engine.withLock {
                                val current = state.value
                                check(key == targetKey && current.task == before.task && current.cues == expected &&
                                    current.phase != TranslationPhase.DELETING)
                                val (updated, issue) = withContext(Dispatchers.IO) {
                                    generator.revise(target, before.task, expected, changes)
                                }
                                if (key == targetKey && state.value.task == before.task && state.value.cues == expected) {
                                    status.value = state.value.copy(cues = updated, storageIssue = issue)
                                    if (state.value.selected) display(updated)
                                }
                                if (issue == null) ScriptSaveResult.SAVED else ScriptSaveResult.LOCAL_ONLY
                            }
                        }
                        SubtitleSource.HIDDEN -> error("No active subtitles")
                    }
                    ScriptSaveResult.SAVED
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ScriptSaveResult.FAILED
            }
            done(result)
        }
    }

    private fun ManualSubtitle.withOffset(targetKey: String) =
        copy(offsetMs = selections.getInt("$targetKey.offset.$fingerprint", 0))

    fun setManualOffset(offsetMs: Int) {
        val current = status.value
        if (current.source != SubtitleSource.MANUAL) return
        val manual = current.manual ?: return
        val updated = manual.copy(offsetMs = offsetMs.coerceIn(-600_000, 600_000))
        selections.edit().putInt("$key.offset.${manual.fingerprint}", updated.offsetMs).apply()
        status.value = current.copy(manual = updated)
        display(updated.displayCues)
    }

    private fun restoreManual(targetKey: String) {
        if (!selections.contains("$targetKey.manual")) return
        manualRead = scope.launch {
            manualLock.withLock {
                val name = selections.getString("$targetKey.manual", null) ?: return@withLock
                val subtitle = try {
                    withContext(Dispatchers.IO) { manualStore.read(targetKey, name).withRevisions(targetKey) }.withOffset(targetKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                status.value = status.value.copy(manual = subtitle, manualReadFailed = subtitle == null)
                if (status.value.source == SubtitleSource.MANUAL) display(status.value.displayCues)
            }
        }
    }

    fun attach(next: Track?) {
        if (next?.id == track?.id && next?.fileUri == track?.fileUri) {
            if (next != null && next.subtitleUri != track?.subtitleUri) {
                track = next
                status.value = status.value.copy(source = preferredSource(next))
            }
            return
        }
        job?.cancel()
        manualRead?.cancel()
        track = next
        status.value = TranslationStatus()
        if (next == null) return
        key = subtitleKey(next)
        val task = SubtitleTask.entries.firstOrNull { it.name == selections.getString("$key.task", null) } ?: SubtitleTask.CHINESE
        restore(task, preferredSource(next))
        restoreManual(key)
    }

    private fun preferredSource(track: Track): SubtitleSource {
        val name = selections.getString("$key.source", null)
        val saved = SubtitleSource.entries.firstOrNull { it.name == name }
        // Older versions stored an explicit machine-subtitle choice as a boolean.
        val source = saved ?: if (selections.getBoolean(key, false)) SubtitleSource.GENERATED else SubtitleSource.SUPPLIED
        return if (source == SubtitleSource.SUPPLIED && track.subtitleUri == null) SubtitleSource.HIDDEN else source
    }

    fun selectTask(task: SubtitleTask) {
        if (state.value.phase == TranslationPhase.DELETING || (state.value.running && state.value.task != task)) return
        if (state.value.task == task) {
            select(true)
            return
        }
        selections.edit().putString("$key.task", task.name).putString("$key.source", SubtitleSource.GENERATED.name).apply()
        restore(task, SubtitleSource.GENERATED)
        display(emptyList())
    }

    private fun restore(task: SubtitleTask, source: SubtitleSource) {
        status.value = TranslationStatus(task = task, source = source, manual = state.value.manual,
            manualReadFailed = state.value.manualReadFailed)
        val current = track ?: return
        val cache = generator.storeFor(current, task)
        runTask {
            val saved = generator.restore(cache)
            publish(saved, if (saved.complete) TranslationPhase.COMPLETE else TranslationPhase.IDLE, cache.issue)
        }
    }

    fun retrySubtitleFolder() {
        val current = state.value
        if (track != null && !current.running && current.phase != TranslationPhase.DELETING) {
            restore(current.task, current.source)
        }
    }

    fun select(machine: Boolean) = selectSource(if (machine) SubtitleSource.GENERATED else SubtitleSource.SUPPLIED)

    fun selectSource(source: SubtitleSource) {
        if (state.value.phase == TranslationPhase.DELETING) return
        selections.edit().putString("$key.source", source.name).apply()
        status.value = status.value.copy(source = source)
        display(status.value.displayCues)
    }

    fun stop() {
        if (state.value.phase == TranslationPhase.DELETING) return
        job?.cancel()
        status.value = status.value.copy(phase = TranslationPhase.IDLE)
    }

    fun deleteGenerated(target: Track, task: SubtitleTask) {
        val before = state.value
        if (track?.id != target.id || track?.fileUri != target.fileUri || before.task != task ||
            !before.canDelete || batch.state.value.covers(target, task)) return
        val targetKey = key
        val cache = generator.storeFor(target, task)
        job?.cancel()
        // Save the source choice before another track can attach and restore it.
        val source = when {
            !before.selected -> before.source
            target.subtitleUri != null -> SubtitleSource.SUPPLIED
            else -> SubtitleSource.HIDDEN
        }
        selections.edit().putString("$key.source", source.name).apply()
        status.value = before.copy(phase = TranslationPhase.DELETING, source = source)
        display(if (source == SubtitleSource.GENERATED) emptyList() else status.value.displayCues)

        // Queue behind any in-flight write before returning to the UI. Switching track or
        // language can cancel its own worker, but must not cancel a confirmed deletion.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            engine.withLock {
                val removed = withContext(Dispatchers.IO) {
                    try {
                        generator.delete(cache)
                        true
                    } catch (_: Exception) {
                        false
                    }
                }
                if (key == targetKey && state.value.task == task && state.value.phase == TranslationPhase.DELETING) {
                    if (removed) {
                        status.value = TranslationStatus(task = task, source = state.value.source,
                            manual = state.value.manual, manualReadFailed = state.value.manualReadFailed)
                        display(status.value.displayCues)
                    } else {
                        status.value = state.value.copy(phase = TranslationPhase.DELETE_FAILED, storageIssue = SubtitleStorageIssue.FOLDER)
                        if (state.value.source != SubtitleSource.MANUAL) selectSource(before.source)
                    }
                }
            }
        }
    }

    internal fun removeModel(spec: SubtitleModelSpec) {
        if (modelInUse(spec, state.value, batch.state.value, japaneseModel.value)) return
        modelFor(spec).removeInstalled()
    }

    fun requestSubtitles(work: Work, target: Track, task: SubtitleTask, url: String?) {
        val model = modelFor(task)
        if (url == null && !model.state.value.ready) return
        val targetKey = subtitleKey(target)
        batch.start(work, listOf(target), task, waitingFor = model.spec.takeUnless { model.state.value.ready }) {
            if (key == targetKey && track != null) selectTask(task)
            else selections.edit().putString("$targetKey.task", task.name)
                .putString("$targetKey.source", SubtitleSource.GENERATED.name).apply()
            if (url != null && !model.state.value.ready) model.download(url)
        }
    }

    internal fun generateInProcess() {
        val current = track ?: return
        val task = state.value.task
        val activeModel = modelFor(task)
        if (status.value.phase == TranslationPhase.DELETING || status.value.running || !activeModel.state.value.ready) return
        if (batch.state.value.running || batch.state.value.waitingModel != null) return
        if (status.value.source != SubtitleSource.HIDDEN) select(true)
        status.value = status.value.copy(phase = TranslationPhase.PREPARING)
        runTask {
            activeModel.withModelFile { generator.generate(current, task, it, ::positionMs, ::publish) }
        }
    }

    private fun runTask(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    engine.withLock {
                        block()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isActive) status.value = status.value.copy(phase = TranslationPhase.ERROR)
            } catch (_: LinkageError) {
                if (isActive) status.value = status.value.copy(phase = TranslationPhase.ERROR)
            }
        }
    }

    private suspend fun publish(saved: Checkpoint, phase: TranslationPhase, issue: SubtitleStorageIssue?) {
        val cues = saved.cues()
        val ready = readySpans(saved.plan, saved.windows.keys, saved.durationMs)
        withContext(Dispatchers.Main.immediate) {
            status.value = status.value.copy(phase = phase, storageIssue = issue, completed = saved.windows.size,
                total = saved.plan?.size ?: 0, cues = cues, ready = ready, durationMs = saved.durationMs)
            if (status.value.selected) display(status.value.displayCues)
        }
    }
}

internal fun canChangeJapaneseModel(single: TranslationStatus, batch: SubtitleBatchStatus): Boolean =
    batch.ready && !(single.running && single.task == SubtitleTask.JAPANESE) &&
        !((batch.running || batch.waitingModel != null) && batch.task == SubtitleTask.JAPANESE)

internal fun modelInUse(spec: SubtitleModelSpec, single: TranslationStatus, batch: SubtitleBatchStatus,
    japanese: SubtitleModelSpec): Boolean {
    val task = if (spec == SubtitleModelSpec.CHINESE) SubtitleTask.CHINESE else SubtitleTask.JAPANESE
    if (task == SubtitleTask.JAPANESE && spec != japanese) return false
    return (single.running && single.task == task) || ((batch.running || batch.waitingModel != null) && batch.task == task)
}
