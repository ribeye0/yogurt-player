package cc.onsei.yogurt.download

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import android.webkit.MimeTypeMap
import cc.onsei.yogurt.data.db.DownloadRecord
import cc.onsei.yogurt.data.repository.*
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Copy privately staged files under a temporary name. Only a complete folder gets the work ID. */
internal suspend fun publishTreeWork(context: Context, repo: LibraryRepository, staged: File, row: DownloadRecord,
    progress: () -> Unit = {}) =
    publishTreeWork(context, repo, staged, Uri.parse(requireNotNull(row.destination)), row.workId, row.title,
        row.attempt, staged.parentFile!!.resolve("publication-uri"), row.approvedSource, progress)

internal suspend fun publishTreeWork(context: Context, repo: LibraryRepository, staged: File, destination: Uri,
    folderName: String, title: String, attempt: String, marker: File, approvedSource: String? = null,
    progress: () -> Unit = {}) =
    withContext(Dispatchers.IO) {
        val parent = treeDocument(destination)
        val resolver = context.contentResolver
        repo.publishTreeAndImport(context, title.takeUnless { it == folderName }, approvedSource) {
            val children = folderChildren(resolver, parent)
            val target = children.singleOrNull { it.name == folderName }
            val old = folderProductId(folderName)?.let { repo.findByProduct(it)?.localPath }
            if (old != null && old != target?.uri?.toString() && old != approvedSource)
                throw TransferFailure(DownloadIssue.Conflict, old)
            val files = readDirectory(staged).files
            if (scanLibrary(files) { false }.tracks.isEmpty()) throw TransferFailure(DownloadIssue.Archive)
            if (target != null) {
                if (!target.directory) throw TransferFailure(DownloadIssue.Conflict)
                val existing = readTree(resolver, target.uri).files.associateBy { it.path }
                for (file in files) {
                    val uri = existing[file.path]?.uri ?: throw TransferFailure(DownloadIssue.Conflict)
                    val content = resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("Cannot read target")
                    if (!content.digest(progress).contentEquals(staged.resolve(file.path).inputStream().digest(progress)))
                        throw TransferFailure(DownloadIssue.Conflict)
                }
                return@publishTreeAndImport target.uri
            }

            val tempName = ".yogurt-$attempt"
            // Remember the provider-issued URI before writing data. A retry only cleans our own staging folder.
            val previous = children.firstOrNull { it.name == tempName }
            if (previous != null) {
                if (!marker.isFile || marker.readText() != previous.uri.toString()) throw TransferFailure(DownloadIssue.Conflict)
                if (!Docs.deleteDocument(resolver, previous.uri)) throw IOException("Cannot clean partial copy")
            }
            fun create(folder: Uri, mime: String, name: String): Uri {
                val child = Docs.createDocument(resolver, folder, mime, name) ?: throw IOException("Cannot create document")
                if (documentName(resolver, child) != name) {
                    Docs.deleteDocument(resolver, child)
                    throw TransferFailure(DownloadIssue.Conflict)
                }
                return child
            }

            val temp = create(parent, Doc.MIME_TYPE_DIR, tempName)
            try {
                marker.writeText(temp.toString())
                val folders = mutableMapOf("" to temp)
                // walkTopDown always visits a directory before its children, including empty directories.
                for (entry in staged.walkTopDown().drop(1)) {
                    val path = entry.relativeTo(staged).invariantSeparatorsPath
                    val folder = folders.getValue(path.substringBeforeLast('/', ""))
                    if (entry.isDirectory) {
                        folders[path] = create(folder, Doc.MIME_TYPE_DIR, entry.name)
                    } else {
                        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.extension.lowercase())
                            ?: "application/octet-stream"
                        val child = create(folder, mime, entry.name)
                        val output = resolver.openOutputStream(child) ?: throw IOException("Cannot write document")
                        output.use { out ->
                            entry.inputStream().use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                    progress()
                                }
                            }
                        }
                    }
                }
                val published = Docs.renameDocument(resolver, temp, folderName) ?: throw IOException("Cannot publish folder")
                if (documentName(resolver, published) != folderName) {
                    Docs.deleteDocument(resolver, published)
                    throw TransferFailure(DownloadIssue.Conflict)
                }
                published
            } catch (e: Exception) {
                // A provider may keep the same URI after rename. Never delete a published work.
                runCatching { if (documentName(resolver, temp) == tempName) Docs.deleteDocument(resolver, temp) }
                throw e
            }
        }.onFailure {
            if (it is IOException && it !is TransferFailure || it is SecurityException)
                throw TransferFailure(DownloadIssue.Storage)
        }.getOrThrow()
        Unit
    }

private fun InputStream.digest(progress: () -> Unit): ByteArray = use { input ->
    val hash = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        hash.update(buffer, 0, n)
        progress()
    }
    hash.digest()
}
