package cc.onsei.yogurt.download

import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.widget.Toast
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.FileNotFoundException
import java.util.UUID
import java.util.zip.ZipException

/** Owns the import across navigation and replays a journalled SAF selection after process death. */
internal class ArchiveImports(private val app: YogurtApplication) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val journal = AtomicFile(app.noBackupFilesDir.resolve("pending-work-archive"))
    private val progress = MutableStateFlow<ArchivePhase?>(null)
    val phase = progress.asStateFlow()

    fun resume() = launchImport(null, null)

    fun start(uri: Uri, destination: Uri) = launchImport(uri, destination)

    // Both entry points run on the main thread.
    private fun launchImport(uri: Uri?, destination: Uri?) {
        if (progress.value != null) return
        progress.value = ArchivePhase.Reading
        scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val job = readJob() ?: if (uri != null && destination != null) {
                        val existingRead = app.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
                        PendingArchive(uri, destination, UUID.randomUUID(), !existingRead).also(::saveJob)
                    } else return@withContext null
                    runJob(job)
                }
                if (name != null) Toast.makeText(app, app.getString(R.string.work_zip_imported, name), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = when {
                    e is TransferFailure && e.issue == DownloadIssue.Conflict -> R.string.dl_conflict
                    e is TransferFailure && e.issue == DownloadIssue.Storage -> R.string.dl_storage
                    e is ZipException || e is TransferFailure && e.issue == DownloadIssue.Archive -> R.string.work_zip_invalid
                    else -> R.string.work_zip_failed
                }
                Toast.makeText(app, message, Toast.LENGTH_LONG).show()
            } finally {
                progress.value = null
            }
        }
    }

    private data class PendingArchive(val source: Uri, val destination: Uri, val id: UUID, val releaseGrant: Boolean)

    private fun readJob(): PendingArchive? {
        val text = try {
            journal.openRead().bufferedReader().use { it.readText() }
        } catch (_: FileNotFoundException) { return null }
        return try {
            val data = JSONObject(text)
            PendingArchive(Uri.parse(data.getString("uri")), Uri.parse(data.getString("destination")),
                UUID.fromString(data.getString("id")), data.getBoolean("releaseGrant"))
        } catch (e: Exception) {
            journal.delete()
            throw e
        }
    }

    private fun saveJob(job: PendingArchive) {
        val data = JSONObject().put("uri", job.source.toString()).put("destination", job.destination.toString())
            .put("id", job.id.toString()).put("releaseGrant", job.releaseGrant)
        val out = journal.startWrite()
        try {
            out.write(data.toString().toByteArray())
            journal.finishWrite(out)
        } catch (e: Exception) {
            journal.failWrite(out)
            throw e
        }
    }

    private suspend fun runJob(job: PendingArchive): String {
        val resolver = app.contentResolver
        try {
            if (resolver.persistedUriPermissions.none { it.uri == job.source && it.isReadPermission }) {
                resolver.takePersistableUriPermission(job.source, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return LocalWorkArchive.import(app, app.libraryRepository, job.source, job.destination, job.id) {
                progress.value = it
            }
        } finally {
            LocalWorkArchive.staging(app, job.id).deleteRecursively()
            if (job.releaseGrant) {
                try { resolver.releasePersistableUriPermission(job.source, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: SecurityException) { /* The provider already revoked access. */ }
            }
            journal.delete()
        }
    }
}
