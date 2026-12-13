package cc.onsei.yogurt.download

import android.content.Context
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.WorkDeletionIssue
import cc.onsei.yogurt.data.repository.isUnderRoot
import cc.onsei.yogurt.data.repository.workPathForCopy
import kotlinx.coroutines.NonCancellable
import android.net.Uri
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.documentName
import cc.onsei.yogurt.data.repository.folderProductId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

internal enum class ArchivePhase { Reading, Extracting, Importing }

internal object LocalWorkArchive {
    private val lock = Mutex()

    private data class Active(val source: Uri, val destination: Uri, val product: String?)
    private var active: Active? = null
    private val admission = Mutex()

    internal suspend fun whileDeleting(context: Context, work: Work, action: suspend () -> Unit) = admission.withLock {
        active?.let { archive ->
            val location = work.localPath.orEmpty()
            val folder = File(workPathForCopy(context, location))
            val source = File(workPathForCopy(context, archive.source.toString()))
            val readsThisFolder = folder.isAbsolute && source.isAbsolute && source.toPath().startsWith(folder.toPath())
            if (readsThisFolder || (work.isUnderRoot(context, archive.destination, keepIfUnknown = true) &&
                    (archive.product == null || archive.product == work.id || archive.product == work.dlsiteWorkId)))
                throw WorkDeletionIssue(R.string.delete_local_archive_busy)
        }
        action()
    }

    fun staging(context: Context, jobId: UUID) =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "work-zip-import/$jobId")

    suspend fun import(context: Context, repository: LibraryRepository, uri: Uri, destination: Uri,
        jobId: UUID = UUID.randomUUID(), onPhase: (ArchivePhase) -> Unit = {}): String =
        withContext(Dispatchers.IO) {
            require(uri.scheme == "content")
            val resolver = context.contentResolver
            val name = documentName(resolver, uri).orEmpty()
            val stem = name.substringBeforeLast('.')
            if (!name.endsWith(".zip", ignoreCase = true) || stem.isBlank() || stem.startsWith('.') ||
                stem.any { it == '/' || it == '\\' || it.isISOControl() }) throw TransferFailure(DownloadIssue.Archive)

            lock.withLock {
                val scratch = staging(context, jobId)
                if (!scratch.isDirectory && !scratch.mkdirs()) throw TransferFailure(DownloadIssue.Storage)
                admission.withLock { active = Active(uri, destination, folderProductId(stem)) }
                try {
                    val zip = File(scratch, "source.zip")
                    val album = File(scratch, "album")
                    if (!album.isDirectory) {
                        if (!zip.isFile) {
                            onPhase(ArchivePhase.Reading)
                            val partial = File(scratch, "source.partial")
                            val owner = currentCoroutineContext()
                            resolver.openInputStream(uri)?.use { input ->
                                partial.outputStream().use { out ->
                                    val buffer = ByteArray(64 * 1024)
                                    while (true) {
                                        owner.ensureActive()
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        out.write(buffer, 0, count)
                                    }
                                }
                            } ?: throw IOException("Cannot read archive")
                            if (!partial.renameTo(zip)) throw TransferFailure(DownloadIssue.Storage)
                        }
                        onPhase(ArchivePhase.Extracting)
                        val partial = File(scratch, "album.partial")
                        if (partial.exists() && !partial.deleteRecursively()) throw TransferFailure(DownloadIssue.Storage)
                        unpackArchive(zip, partial)
                        if (!partial.renameTo(album)) throw TransferFailure(DownloadIssue.Storage)
                    }
                    zip.delete()
                    onPhase(ArchivePhase.Importing)
                    val wrapper = album.listFiles()?.singleOrNull()?.takeIf { it.isDirectory }
                    val folder = folderProductId(stem) ?: wrapper?.let { folderProductId(it.name) } ?: stem
                    // Stable across retries so the provider can recover an interrupted publication.
                    val attempt = UUID.nameUUIDFromBytes("$destination\u0000$folder".toByteArray()).toString()
                    val marker = context.noBackupFilesDir.resolve("zip-publication-$attempt")
                    publishTreeWork(context, repository, album, destination, folder, folder, attempt, marker)
                    marker.delete()
                    folder
                } finally {
                    withContext(NonCancellable) { admission.withLock { active = null } }
                    scratch.deleteRecursively()
                }
            }
        }
}
