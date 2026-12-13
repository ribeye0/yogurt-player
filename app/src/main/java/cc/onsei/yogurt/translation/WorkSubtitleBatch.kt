package cc.onsei.yogurt.translation

import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.WorkDeletionIssue
import cc.onsei.yogurt.data.db.*
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

enum class BatchPhase { IDLE, RUNNING, PAUSED, FINISHED, START_FAILED }

data class SubtitleBatchStatus(
    val phase: BatchPhase = BatchPhase.IDLE,
    val workId: String = "",
    val workTitle: String = "",
    val task: SubtitleTask = SubtitleTask.CHINESE,
    val total: Int = 0,
    val processed: Int = 0,
    val currentTitle: String = "",
    val windowsDone: Int = 0,
    val windowsTotal: Int = 0,
    val failures: List<String> = emptyList(),
    val exportPending: List<String> = emptyList(),
    val trackIds: Set<Long> = emptySet(),
    val resumable: Boolean = false,
    val ready: Boolean = true,
    val needsModel: Boolean = true,
    val waitingModel: String? = null,
    val currentTrackId: Long? = null,
    val interruption: SubtitleInterruption? = null,
    val showRecovery: Boolean = false,
) {
    val running get() = phase == BatchPhase.RUNNING
    fun covers(track: Track, language: SubtitleTask) = running && workId == track.workId && task == language && track.id in trackIds
}

/** Room owns the selected batch. A foreground service only executes a user-started attempt. */
class WorkSubtitleBatch internal constructor(
    private val database: YogurtDatabase,
    private val scope: CoroutineScope,
    private val modelReady: (SubtitleTask) -> Boolean,
    private val startService: (Long) -> Unit,
    private val canStart: () -> Boolean,
    private val awaitInstalled: suspend (SubtitleModelSpec) -> Unit = {},
    private val exitReason: suspend (Int, Long) -> SubtitleInterruption = { _, _ -> SubtitleInterruption.UNKNOWN },
    private val process: suspend (Track, SubtitleTask, (Int, Int, SubtitleStorageIssue?) -> Unit) -> Unit,
) {
    private val dao = database.subtitleBatchDao()
    private val status = MutableStateFlow(SubtitleBatchStatus(ready = false))
    val state = status.asStateFlow()
    private val commands = Mutex()
    private var batchId: String? = null
    private var request = android.os.SystemClock.elapsedRealtimeNanos()
    private var worker: Job? = null
    private var modelWaiter: Job? = null

    init {
        command {
            val saved = dao.load()
            if (saved == null) status.value = SubtitleBatchStatus()
            else {
                batchId = saved.record.id
                val done = saved.tracks.all { it.outcome == BatchOutcome.DONE }
                val record = saved.record
                // A legacy queue, a manual pause and a model download have no active attempt.
                val interrupted = !done && record.waitingModel == null &&
                    record.attemptPid != null && record.attemptStarted != null
                val reason = when {
                    done -> { clearRecord(); null }
                    interrupted -> exitReason(requireNotNull(record.attemptPid), requireNotNull(record.attemptStarted))
                        .also { dao.endAttempt(record.id, it.name) }
                    else -> SubtitleInterruption.entries.firstOrNull { it.name == record.interruption }
                }
                status.value = snapshot(saved, if (done) BatchPhase.FINISHED else BatchPhase.PAUSED)
                    .copy(interruption = reason, showRecovery = interrupted || (!done && record.recoveryPending))
                if (!done && saved.record.waitingModel != null) waitForModel(saved)
            }
        }
    }

    private fun command(action: suspend () -> Unit) = scope.launch(Dispatchers.Main.immediate) {
        commands.withLock {
            try { action() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status.value = state.value.copy(phase = BatchPhase.START_FAILED, ready = true, resumable = batchId != null) }
        }
    }

    internal suspend fun whileDeletingLocalWork(id: String, delete: suspend () -> Unit) = commands.withLock {
        if (dao.load()?.record?.workId == id)
            throw WorkDeletionIssue(R.string.delete_local_busy)
        delete()
    }

    private fun snapshot(saved: SavedBatch, phase: BatchPhase): SubtitleBatchStatus {
        val rows = saved.tracks
        val next = rows.firstOrNull { it.outcome == BatchOutcome.PENDING } ?: rows.firstOrNull()
        return SubtitleBatchStatus(phase, saved.record.workId, saved.record.title, SubtitleTask.valueOf(saved.record.language),
            total = rows.size, processed = rows.count { it.outcome != BatchOutcome.PENDING },
            failures = rows.filter { it.outcome == BatchOutcome.FAILED }.map { it.title },
            exportPending = rows.filter { it.outcome == BatchOutcome.EXPORT_PENDING }.map { it.title },
            currentTrackId = next?.trackId,
            currentTitle = next?.title.orEmpty(),
            trackIds = rows.map { it.trackId }.toSet(), resumable = batchId != null && phase != BatchPhase.RUNNING,
            waitingModel = saved.record.waitingModel,
            needsModel = rows.any { it.outcome == BatchOutcome.PENDING || it.outcome == BatchOutcome.FAILED })
    }

    fun start(work: Work, tracks: List<Track>, task: SubtitleTask, waitingFor: SubtitleModelSpec? = null,
        onReserved: () -> Unit = {}) = command {
        if (batchId != null || !canStart() || (waitingFor == null && !modelReady(task))) return@command
        if (database.workDao().getWorkById(work.id) == null) return@command
        val selected = tracks.filter { it.workId == work.id }.distinctBy { it.id }.sortedBy { it.trackNumber }
        if (selected.isEmpty()) return@command
        val record = BatchRecord(UUID.randomUUID().toString(), work.id, work.title, task.name, waitingFor?.name)
        val saved = SavedBatch(record, selected.mapIndexed { index, track -> BatchTrack(record.id, track.id, index, track.title) })
        // Reserve inference while the transaction is being written.
        status.value = snapshot(saved, BatchPhase.RUNNING)
        val attempt = ++request
        dao.create(saved)
        batchId = record.id
        onReserved()
        if (waitingFor != null && isCurrent(attempt)) {
            status.value = snapshot(saved, BatchPhase.PAUSED)
            waitForModel(saved)
        } else if (isCurrent(attempt)) launchAttempt(record.id, attempt)
        else status.value = snapshot(saved, BatchPhase.PAUSED)
    }

    private fun waitForModel(saved: SavedBatch) {
        val spec = SubtitleModelSpec.valueOf(requireNotNull(saved.record.waitingModel))
        modelWaiter?.cancel()
        modelWaiter = scope.launch {
            awaitInstalled(spec)
            command { if (batchId == saved.record.id) resumeSaved() }
        }
    }

    fun resume() = command { resumeSaved() }

    private suspend fun resumeSaved() {
        if (state.value.running || !canStart()) return
        val saved = dao.load() ?: return
        val overview = snapshot(saved, BatchPhase.RUNNING)
        if (!canStart() || (overview.needsModel && !modelReady(overview.task))) return
        batchId = saved.record.id
        status.value = overview.copy(waitingModel = null)
        launchAttempt(saved.record.id, ++request)
    }

    private suspend fun launchAttempt(batch: String, attempt: Long) {
        dao.beginAttempt(batch, android.os.Process.myPid(), System.currentTimeMillis())
        if (!isCurrent(attempt)) return
        try {
            startService(attempt)
        } catch (e: CancellationException) { throw e }
        catch (_: IllegalStateException) { startFailed(attempt) }
        catch (_: SecurityException) { startFailed(attempt) }
    }

    private suspend fun clearRecord() {
        modelWaiter?.cancel()
        modelWaiter = null
        batchId?.let { dao.remove(it) }
        batchId = null
    }

    fun discard() = command {
        if (!state.value.running) {
            clearRecord()
            status.value = SubtitleBatchStatus()
        }
    }

    fun dismissRecovery() {
        if (!state.value.showRecovery) return
        status.value = state.value.copy(showRecovery = false)
        command { batchId?.let { dao.acknowledge(it) } }
    }

    fun pause() = stopAttempt(null)

    internal fun interrupted(id: Long, reason: SubtitleInterruption) {
        if (isCurrent(id)) stopAttempt(reason)
    }

    private fun stopAttempt(reason: SubtitleInterruption?) {
        if (!state.value.running) return
        request++
        worker?.cancel()
        worker = null
        status.value = state.value.copy(
            phase = if (reason == SubtitleInterruption.START_DENIED) BatchPhase.START_FAILED else BatchPhase.PAUSED,
            resumable = batchId != null, interruption = reason, showRecovery = reason != null)
        // Serialize the durable pause with any pending reservation or immediate resume.
        command { batchId?.let { dao.endAttempt(it, reason?.name) } }
    }

    internal fun isCurrent(id: Long) = request == id && state.value.running

    internal fun startFailed(id: Long) {
        interrupted(id, SubtitleInterruption.START_DENIED)
    }

    internal suspend fun run(id: Long) {
        if (!isCurrent(id) || worker != null) return
        worker = currentCoroutineContext().job
        try {
            val saved = dao.load() ?: error("Missing subtitle batch")
            val task = SubtitleTask.valueOf(saved.record.language)
            val rows = saved.tracks.toMutableList()
            val completed = rows.count { it.outcome == BatchOutcome.DONE }
            status.value = state.value.copy(processed = completed, failures = emptyList(), exportPending = emptyList())
            // Flush completed private checkpoints before using the model for unfinished audio.
            val order = rows.indices.sortedByDescending { rows[it].outcome == BatchOutcome.EXPORT_PENDING }
            for (index in order) {
                val row = rows[index]
                if (row.outcome == BatchOutcome.DONE) continue
                currentCoroutineContext().ensureActive()
                status.value = state.value.copy(currentTrackId = row.trackId, currentTitle = row.title, windowsDone = 0, windowsTotal = 0)
                var issue: SubtitleStorageIssue? = null
                val outcome = try {
                    val track = database.trackDao().getTrackById(row.trackId)
                    check(track != null && track.available && track.workId == saved.record.workId)
                    process(track, task) { done, total, storageIssue ->
                        if (isCurrent(id)) status.value = state.value.copy(windowsDone = done, windowsTotal = total)
                        issue = storageIssue
                    }
                    if (issue == null) BatchOutcome.DONE else BatchOutcome.EXPORT_PENDING
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { BatchOutcome.FAILED }
                catch (_: LinkageError) { BatchOutcome.FAILED }
                currentCoroutineContext().ensureActive()
                dao.finishTrack(saved.record.id, row.trackId, outcome)
                rows[index] = row.copy(outcome = outcome)
                val previous = state.value
                status.value = previous.copy(processed = previous.processed + 1,
                    failures = if (outcome == BatchOutcome.FAILED) previous.failures + row.title else previous.failures,
                    exportPending = if (outcome == BatchOutcome.EXPORT_PENDING) previous.exportPending + row.title else previous.exportPending)
            }
            withContext(NonCancellable) {
                commands.withLock {
                    if (isCurrent(id)) {
                        if (rows.all { it.outcome == BatchOutcome.DONE }) clearRecord()
                        else dao.endAttempt(saved.record.id, null)
                        if (request == id || batchId == null) {
                            status.value = snapshot(SavedBatch(saved.record, rows), BatchPhase.FINISHED)
                        }
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { interrupted(id, SubtitleInterruption.UNKNOWN) }
        finally { if (request == id) worker = null }
    }
}
