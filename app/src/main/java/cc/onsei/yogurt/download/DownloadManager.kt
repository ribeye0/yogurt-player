package cc.onsei.yogurt.download

import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.WorkDeletionIssue
import java.nio.file.StandardCopyOption
import java.nio.file.Files
import cc.onsei.yogurt.dlsite.downloadProgress
import android.content.Context
import android.os.SystemClock
import cc.onsei.yogurt.data.db.DownloadDao
import cc.onsei.yogurt.data.db.DownloadRecord
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.dlsite.WorkIdParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipException

enum class DownloadStatus { Queued, Downloading, Unpacking, Paused, Completed, Failed }

internal val activeDownloadStatuses = setOf(DownloadStatus.Queued, DownloadStatus.Downloading, DownloadStatus.Unpacking)

data class DownloadTask(val workId: String, val title: String, val status: DownloadStatus = DownloadStatus.Queued,
    val progress: Float = 0f, val bytesDownloaded: Long = 0L, val totalBytes: Long = 0L,
    val speedText: String = "", val issue: DownloadIssue? = null, val conflictingSource: String? = null, val addedAt: Long = 0L)

/** Commands for one work wait for the previous writer. Different works can transfer concurrently. */
class DownloadManager internal constructor(
    private val context: Context,
    private val repository: LibraryRepository,
    private val dao: DownloadDao,
    private val policy: Flow<NetworkPermit>,
    private val source: ArchiveSource,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val newDestination: suspend () -> String? = { null },
) {
    private val state = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks = state.asStateFlow()
    private val locks = ConcurrentHashMap<String, Mutex>()
    @Volatile internal var onProgress: (() -> Unit)? = null
    private fun progress() { onProgress?.invoke() }

    private val jobs = mutableMapOf<String, Job>()
    private val sizes = ConcurrentHashMap<String, Long>()
    private fun storage() = context.getExternalFilesDir(null) ?: throw TransferFailure(DownloadIssue.Storage)
    private fun staging(row: DownloadRecord) = storage().resolve(".yogurt-downloads/${UUID.fromString(row.attempt)}")

    private val initialization = Mutex()
    private var initialized = false

    private suspend fun restore() = initialization.withLock {
        if (initialized) return@withLock
        val saved = dao.all()
        for (row in saved) {
            if (row.publishing && row.conflictingSource == null) {
                try { finishPublication(row) } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    val issue = (e as? TransferFailure)?.issue ?: DownloadIssue.Import
                    persist(row.copy(phase = "Failed", issue = issue.name,
                        conflictingSource = (e as? TransferFailure)?.conflictingSource,
                        publishing = (e as? TransferFailure)?.conflictingSource != null || issue in setOf(DownloadIssue.Storage, DownloadIssue.Import)))
                }
            } else {
                val task = if (row.phase in setOf("Downloading", "Unpacking", "Queued"))
                    row.copy(phase = "Paused") else row
                if (task != row) persist(task) else display(task)
            }
        }
        withContext(Dispatchers.IO) {
            val retained = dao.all().filter { it.phase != "Completed" }.map { it.attempt }.toSet()
            context.getExternalFilesDir(null)?.resolve(".yogurt-downloads")?.listFiles()?.filter {
                it.name !in retained && runCatching { UUID.fromString(it.name) }.isSuccess
            }?.forEach { it.deleteRecursively() }
        }
        initialized = true
    }

    init {
        scope.launch {
            // A command will retry recovery if storage was unavailable at startup.
            try { restore() } catch (_: android.database.SQLException) { }
        }
    }

    private suspend fun persist(row: DownloadRecord) {
        dao.put(row)
        display(row)
    }

    private suspend fun display(row: DownloadRecord) {
        val status = DownloadStatus.valueOf(row.phase)
        val complete = status == DownloadStatus.Completed
        val partial = if (status in setOf(DownloadStatus.Paused, DownloadStatus.Failed, DownloadStatus.Queued))
            withContext(Dispatchers.IO) { context.getExternalFilesDir(null)?.let { root ->
                downloadProgress(root.resolve(".yogurt-downloads/${row.attempt}/work.zip"))
            } } else null
        val task = DownloadTask(row.workId, row.title, status,
            if (complete) 1f else partial?.let { it.size.toFloat() / it.total } ?: 0f,
            if (complete) row.total else partial?.size ?: 0, partial?.total ?: row.total,
            issue = row.issue?.let(DownloadIssue::valueOf), conflictingSource = row.conflictingSource, addedAt = row.addedAt)
        state.update { all -> if (all.any { it.workId == row.workId }) all.map { if (it.workId == row.workId) task else it }
            else all + task }
    }

    internal suspend fun destinationFor(id: String): String? {
        val task = dao.get(id)
        return if (task == null) newDestination() else task.destination
    }

    suspend fun probeFileSize(workId: String): Long? {
        val id = WorkIdParser.parse(workId) ?: return null
        sizes[id]?.let { return it }
        return try { withDownloadNetwork(policy) { source.probe(id, it) }?.also { sizes[id] = it } }
        catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }

    private fun command(rawId: String, action: suspend (String) -> Unit) = scope.launch(Dispatchers.Main.immediate) {
        val id = WorkIdParser.parse(rawId) ?: return@launch
        try {
            restore()
            locks.getOrPut(id) { Mutex() }.withLock { action(id) }
        } catch (_: android.database.SQLException) {
            showStorageFailure(id)
        } catch (_: java.io.IOException) {
            showStorageFailure(id)
        }
    }

    private fun showStorageFailure(id: String) {
        val old = state.value.firstOrNull { it.workId == id } ?: DownloadTask(id, id, addedAt = System.currentTimeMillis())
        state.update { it.filterNot { item -> item.workId == id } + old.copy(status = DownloadStatus.Failed, issue = DownloadIssue.Storage) }
    }

    fun enqueue(workId: String, title: String? = null) = command(workId) { id ->
        startIfReady(id, title)
    }

    private suspend fun startIfReady(id: String, title: String? = null) {
        val row = dao.get(id)
        if (row?.phase == "Completed" || row?.conflictingSource != null) return
        val previous = jobs[id]
        if (previous?.isActive == true) {
            if (row?.phase !in setOf("Paused", "Failed")) return
            // The terminal state is visible before the previous attempt has cleaned its files.
            previous.join()
        }
        start(id, title ?: row?.title ?: id, row)
    }

    fun pause(workId: String) = command(workId) { id ->
        jobs[id]?.cancelAndJoin()
        // An import may have committed, or the network policy may have paused the transfer.
        val row = dao.get(id) ?: return@command
        if (DownloadStatus.valueOf(row.phase) in activeDownloadStatuses) persist(row.copy(phase = "Paused", issue = null))
    }

    // Called by the service on the main thread after its per-work command has been accepted.
    internal suspend fun awaitTransfer(id: String) { jobs[id]?.join() }

    internal fun startDenied(workId: String, title: String?) = command(workId) { id ->
        val row = dao.get(id) ?: DownloadRecord(id, title ?: id, "Queued", UUID.randomUUID().toString(), destination = newDestination())
        if (row.phase != "Completed" && jobs[id]?.isActive != true && row.conflictingSource == null) {
            persist(row.copy(phase = "Failed", issue = DownloadIssue.Background.name))
        }
    }

    fun resume(workId: String) = command(workId) { id -> startIfReady(id) }

    fun approveSource(workId: String, expected: String) = command(workId) { id ->
        val row = dao.get(id) ?: return@command
        if (!row.publishing || row.conflictingSource != expected) return@command
        jobs[id]?.join()
        start(id, row.title, row.copy(conflictingSource = null, approvedSource = expected))
    }

    internal suspend fun whileDeletingLocalWork(id: String, delete: suspend () -> Unit) {
        restore()
        locks.getOrPut(id) { Mutex() }.withLock {
            val row = dao.get(id)
            if (row != null && (row.phase != "Completed" || jobs[id]?.isActive == true))
                throw WorkDeletionIssue(R.string.delete_local_busy)
            delete()
            if (row != null) state.update { tasks -> tasks.filterNot { it.workId == id } }
        }
    }

    fun cancel(workId: String) = command(workId) { id ->
        jobs.remove(id)?.cancelAndJoin()
        val row = dao.get(id) ?: return@command
        withContext(Dispatchers.IO) { context.getExternalFilesDir(null)?.resolve(".yogurt-downloads/${row.attempt}")?.deleteRecursively() }
        dao.remove(id)
        state.update { rows -> rows.filterNot { it.workId == id } }
    }

    private suspend fun start(id: String, title: String, previous: DownloadRecord?) {
        val row = if (previous?.publishing == true) previous.copy(phase = "Unpacking", issue = null)
            else previous?.copy(phase = "Queued", issue = null) ?: DownloadRecord(id, title, "Queued", UUID.randomUUID().toString(), destination = newDestination())
        persist(row)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try { transfer(row) } catch (_: android.database.SQLException) { showStorageFailure(id) }
        }
        jobs[id] = job
        job.invokeOnCompletion { scope.launch { if (jobs[id] === job) jobs.remove(id) } }
        job.start()
    }

    private suspend fun transfer(initial: DownloadRecord) {
        var row = initial
        try {
            if (!row.publishing) {
                val directory = staging(row)
                val zip = directory.resolve("received.zip")
                if (!withContext(Dispatchers.IO) { zip.exists() }) {
                    row = row.copy(phase = "Downloading")
                    persist(row)
                    receiveArchive(row.workId, directory, zip)
                }
                val size = withContext(Dispatchers.IO) { zip.archiveParts().sumOf { it.length() } }
                row = row.copy(phase = "Unpacking", total = size)
                persist(row)
                withContext(Dispatchers.IO) {
                    val album = directory.resolve("album")
                    if (album.exists() && !album.deleteRecursively()) throw TransferFailure(DownloadIssue.Storage)
                    unpackArchive(zip, album, ::progress)
                }
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                if (!row.publishing) {
                    val publishing = row.copy(publishing = true)
                    persist(publishing)
                    row = publishing
                }
                withContext(Dispatchers.IO) { staging(row).resolve("received.zip").deleteRecursively() }
                finishPublication(row)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val issue = when {
                e is TransferFailure -> e.issue
                generateSequence<Throwable>(e) { it.cause }.filterIsInstance<android.system.ErrnoException>()
                    .any { it.errno == android.system.OsConstants.ENOSPC } -> DownloadIssue.Storage
                e is ZipException -> DownloadIssue.Archive
                else -> if (row.publishing) DownloadIssue.Import else DownloadIssue.Transfer
            }
            // Invalid/conflicting archives require a new download; an interrupted import can replay locally.
            row = row.copy(phase = if (issue == DownloadIssue.Wifi) "Paused" else "Failed", issue = issue.name,
                conflictingSource = (e as? TransferFailure)?.conflictingSource,
                publishing = row.publishing && (issue in setOf(DownloadIssue.Import, DownloadIssue.Storage) ||
                    (e as? TransferFailure)?.conflictingSource != null))
            persist(row)
        } finally {
            if (!row.publishing) withContext(NonCancellable + Dispatchers.IO) {
                val dir = context.getExternalFilesDir(null)?.resolve(".yogurt-downloads/${row.attempt}")
                if (dir != null) {
                    val invalid = row.issue in setOf(DownloadIssue.Archive.name, DownloadIssue.Conflict.name, DownloadIssue.Split.name)
                    if (invalid || (!dir.resolve("received.zip").exists() && downloadProgress(dir.resolve("work.zip")) == null)) {
                        dir.deleteRecursively()
                    }
                }
            }
        }
    }

    private suspend fun receiveArchive(id: String, directory: File, received: File) = withContext(Dispatchers.IO) {
        if (!directory.isDirectory && !directory.mkdirs()) throw TransferFailure(DownloadIssue.Storage)
        val partial = directory.resolve("work.zip")
        var lastTime = 0L
        var lastBytes = 0L
        withDownloadNetwork(policy) { network ->
            source.download(id, network, partial) { bytes, expected ->
                if (bytes > lastBytes) progress()
                val now = SystemClock.elapsedRealtime()
                if (lastTime == 0L || now - lastTime >= 500) {
                    val speed = if (lastTime > 0 && bytes >= lastBytes) String.format(java.util.Locale.getDefault(),
                        "%.2f MiB/s", (bytes - lastBytes) * 1000.0 / (now - lastTime) / (1024 * 1024)) else ""
                    state.update { list -> list.map { task ->
                        if (task.workId != id) task else task.copy(
                            progress = if (expected > 0) (bytes.toFloat() / expected).coerceIn(0f, 1f) else 0f,
                            totalBytes = expected.coerceAtLeast(0), bytesDownloaded = bytes,
                            speedText = speed)
                    } }
                    lastTime = now
                    lastBytes = bytes
                }
            }
            Files.move(partial.toPath(), received.toPath(), StandardCopyOption.ATOMIC_MOVE)
        }
    }

    private suspend fun finishPublication(row: DownloadRecord) {
        val directory = staging(row)
        if (row.destination == null) {
            // Tasks queued before shared download folders were introduced finish at their original location.
            publishWork(context, repository, storage(), directory.resolve("album"), row.workId, row.title, row.approvedSource)
        } else {
            publishTreeWork(context, repository, directory.resolve("album"), row, ::progress)
        }
        persist(row.copy(phase = "Completed", publishing = false, issue = null, conflictingSource = null, approvedSource = null))
        withContext(Dispatchers.IO) { directory.deleteRecursively() }
    }

    companion object {
        fun formatFileSize(bytes: Long): String {
            if (bytes <= 0L) return ""
            val kb = bytes / 1024.0
            val mb = kb / 1024.0
            val gb = mb / 1024.0
            return when {
                gb >= 1.0 -> String.format(java.util.Locale.US, "%.1f GB", gb)
                mb >= 1.0 -> String.format(java.util.Locale.US, "%.1f MB", mb)
                else -> String.format(java.util.Locale.US, "%.0f KB", kb)
            }
        }
    }
}
