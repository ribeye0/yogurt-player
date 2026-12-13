package cc.onsei.yogurt.ui.library

import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.WorkDeletionRequest
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.WorkDeletionIssue
import cc.onsei.yogurt.data.repository.deletionPaths
import cc.onsei.yogurt.download.LocalWorkArchive
import cc.onsei.yogurt.playback.PlaybackManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A confirmed batch survives leaving the library. After process death, show the remaining
 * paths for confirmation before touching any more files. Commands run in order on Main. */
internal class WorkDeletionManager(
    private val app: YogurtApplication,
    private val library: LibraryRepository,
    private val playback: PlaybackManager,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val commands = Mutex()
    private val journal = library.deletionJournal
    private val status = MutableStateFlow<WorkDeletion?>(null)
    val state = status.asStateFlow()

    init { recover() }

    private fun command(action: suspend () -> Unit) = scope.launch {
        commands.withLock {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { status.value = WorkDeletion.StorageError }
        }
    }

    fun recover() = command { showSaved(journal.read()) }

    private suspend fun showSaved(rows: List<WorkDeletionRequest>) {
        val remaining = rows.filterNot { it.completed }.map { it.expectedWork() }
        status.value = when {
            rows.isEmpty() -> null
            remaining.isEmpty() -> WorkDeletion.Result(rows.mapTo(mutableSetOf()) { it.id }, emptyList())
            else -> WorkDeletion.Confirm(remaining, interrupted = true,
                paths = displayPaths(remaining) + rows.mapNotNull { row -> row.resolvedPath?.let { row.id to it } }.toMap())
        }
    }

    private suspend fun displayPaths(works: List<Work>) = withContext(Dispatchers.IO) {
        val paths = try { deletionPaths(app, works.mapNotNull { it.localPath }) } catch (_: java.io.IOException) { emptyMap() }
            catch (_: SecurityException) { emptyMap() } catch (_: WorkDeletionIssue) { emptyMap() }
        works.mapNotNull { w -> paths[w.localPath]?.let { w.id to it } }.toMap()
    }

    fun ask(works: List<Work>) = command {
        if (works.isNotEmpty() && status.value == null) {
            val saved = journal.read()
            if (saved.isEmpty()) status.value = WorkDeletion.Confirm(works.distinctBy { it.id }, paths = displayPaths(works)) else showSaved(saved)
        }
    }

    fun dismiss() = command {
        if (status.value != WorkDeletion.StorageError) journal.clear()
        status.value = null
    }

    fun confirm() = command {
        val request = status.value as? WorkDeletion.Confirm ?: return@command
        if (!request.interrupted) {
            journal.begin(request.works.mapIndexed { index, w -> WorkDeletionRequest(w.id, w.title, w.localPath, w.createdAt, index, resolvedPath = request.paths[w.id]) })
        }
        val rows = journal.read()
        val deleted = rows.filter { it.completed }.mapTo(mutableSetOf()) { it.id }
        val failures = mutableListOf<Pair<Work, Int>>()
        val reviewed = request.works.associateBy { it.id }
        for (row in rows.filterNot { it.completed }) {
            val work = reviewed[row.id] ?: row.expectedWork()
            status.value = WorkDeletion.Running(row.ordinal + 1, rows.size, row.title)
            try {
                val downloadId = library.downloadIdForDeletion(work)
                LocalWorkArchive.whileDeleting(app, work) {
                    app.downloadManager.whileDeletingLocalWork(downloadId) {
                        app.subtitles.batch.whileDeletingLocalWork(row.id) {
                            app.workDirectories.withProtectedRoots { roots ->
                                val otherPaths = rows.filterNot { it.id == row.id }.flatMap { listOfNotNull(it.location, it.resolvedPath) }
                                library.deleteLocalWork(app, row.expectedWork(), roots + otherPaths, downloadId,
                                    beforeRemoval = {
                                        withContext(Dispatchers.Main.immediate) {
                                            app.subtitles.detachDeletingWork(row.id)
                                            playback.detachDeletingWork(row.id)
                                        }
                                    },
                                    cleanSubtitles = app.subtitles::discardLocalCopies)
                            }
                        }
                    }
                }
                deleted += row.id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += work to when (e) {
                    is WorkDeletionIssue -> e.messageId
                    is SecurityException -> R.string.delete_local_access
                    else -> R.string.delete_local_failed
                }
            } finally { playback.finishWorkDeletion(row.id) }
        }
        status.value = WorkDeletion.Result(deleted, failures)
    }
}
