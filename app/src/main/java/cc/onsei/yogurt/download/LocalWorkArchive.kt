package cc.onsei.yogurt.download

import android.content.Context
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

internal object LocalWorkArchive {
    private val lock = Mutex()

    suspend fun import(context: Context, repository: LibraryRepository, uri: Uri, destination: Uri): String =
        withContext(Dispatchers.IO) {
            require(uri.scheme == "content")
            val resolver = context.contentResolver
            val name = documentName(resolver, uri).orEmpty()
            val stem = name.substringBeforeLast('.')
            if (!name.endsWith(".zip", ignoreCase = true) || stem.isBlank() || stem.startsWith('.') ||
                stem.any { it == '/' || it == '\\' || it.isISOControl() }) throw TransferFailure(DownloadIssue.Archive)

            lock.withLock {
                // A later import also reclaims staging space left behind if Android stopped the process.
                val scratch = File(context.externalCacheDir ?: context.cacheDir, "work-zip-import")
                if (scratch.exists() && !scratch.deleteRecursively() || !scratch.mkdirs()) throw TransferFailure(DownloadIssue.Storage)
                try {
                    val zip = File(scratch, "source.zip")
                    val owner = currentCoroutineContext()
                    resolver.openInputStream(uri)?.use { input ->
                        zip.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                owner.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                out.write(buffer, 0, count)
                            }
                        }
                    } ?: throw IOException("Cannot read archive")
                    val album = File(scratch, "album")
                    unpackArchive(zip, album)
                    zip.delete()
                    val wrapper = album.listFiles()?.singleOrNull()?.takeIf { it.isDirectory }
                    val folder = folderProductId(stem) ?: wrapper?.let { folderProductId(it.name) } ?: stem
                    // Stable across retries so the provider can recover an interrupted publication.
                    val attempt = UUID.nameUUIDFromBytes("$destination\u0000$folder".toByteArray()).toString()
                    val marker = context.noBackupFilesDir.resolve("zip-publication-$attempt")
                    publishTreeWork(context, repository, album, destination, folder, folder, attempt, marker)
                    marker.delete()
                    folder
                } finally {
                    scratch.deleteRecursively()
                }
            }
        }
}
