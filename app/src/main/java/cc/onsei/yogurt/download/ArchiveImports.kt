package cc.onsei.yogurt.download

import android.content.Intent
import android.net.Uri
import android.util.AtomicFile
import android.widget.Toast
import androidx.core.net.toUri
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
import org.json.JSONArray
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

    fun start(sources: List<Uri>, destination: Uri) = launchImport(sources, destination)

    // Both entry points run on the main thread.
    private fun launchImport(sources: List<Uri>?, destination: Uri?) {
        if (progress.value != null) return
        progress.value = ArchivePhase.Reading
        scope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val job = readJob() ?: if (sources != null && destination != null) {
                        if (sources.size !in 1..MAX_VOLUMES) invalidVolumes()
                        val held = app.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
                        PendingArchive(sources, destination, UUID.randomUUID(), sources - held).also(::saveJob)
                    } else return@withContext null
                    runJob(job)
                }
                if (name != null) Toast.makeText(app, app.getString(R.string.work_zip_imported, name), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = when {
                    e is TransferFailure && e.issue == DownloadIssue.Conflict -> R.string.dl_conflict
                    e is TransferFailure && e.issue == DownloadIssue.Split -> R.string.work_split_select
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

    private data class PendingArchive(val sources: List<Uri>, val destination: Uri, val id: UUID, val release: List<Uri>)

    private fun readJob(): PendingArchive? {
        val text = try {
            journal.openRead().bufferedReader().use { it.readText() }
        } catch (_: FileNotFoundException) { return null }
        return try {
            val data = JSONObject(text)
            fun uris(key: String) = data.getJSONArray(key).let { array ->
                List(array.length()) { array.getString(it).toUri() }
            }
            val sources = if (data.has("sources")) uris("sources") else listOf(data.getString("uri").toUri())
            val release = if (data.has("release")) uris("release") else if (data.getBoolean("releaseGrant")) sources else emptyList()
            PendingArchive(sources, data.getString("destination").toUri(), UUID.fromString(data.getString("id")), release)
        } catch (e: Exception) {
            journal.delete()
            throw e
        }
    }

    private fun saveJob(job: PendingArchive) {
        val data = JSONObject().put("sources", JSONArray(job.sources.map(Uri::toString))).put("destination", job.destination.toString())
            .put("id", job.id.toString()).put("release", JSONArray(job.release.map(Uri::toString)))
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
            val held = resolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
            for (uri in job.sources - held) {
                resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return LocalWorkArchive.import(app, app.libraryRepository, job.sources, job.destination, job.id) {
                progress.value = it
            }
        } finally {
            LocalWorkArchive.staging(app, job.id).deleteRecursively()
            for (uri in job.release) {
                try { resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                catch (_: SecurityException) { /* The provider already revoked access. */ }
            }
            journal.delete()
        }
    }
}
