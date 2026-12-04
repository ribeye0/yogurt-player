package cc.onsei.yogurt.download

import android.content.Context
import cc.onsei.yogurt.data.repository.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** A complete directory becomes visible in one rename, on the same filesystem as the library. */
internal suspend fun publishWork(context: Context, repo: LibraryRepository, root: File,
    staged: File, id: String, title: String, approvedSource: String? = null) = withContext(Dispatchers.IO) {
    val library = root.resolve("library")
    if (!library.isDirectory && !library.mkdirs()) throw TransferFailure(DownloadIssue.Storage)
    val target = library.resolve(id)
    repo.publishAndImport(context, target, title.takeUnless { it == id }, approvedSource) {
        val previousSource = repo.findByProduct(id)?.localPath
        if (previousSource != null && previousSource != target.absolutePath && previousSource != approvedSource) {
            throw TransferFailure(DownloadIssue.Conflict, previousSource)
        }
        if (Files.isSymbolicLink(target.toPath())) {
            throw TransferFailure(DownloadIssue.Conflict)
        }
        if (staged.isDirectory) {
            val source = readDirectory(staged)
            if (scanLibrary(source.files) { false }.tracks.isEmpty()) throw TransferFailure(DownloadIssue.Archive)
            if (target.exists()) {
                // A retry can reuse an identical album without touching user sidecars or custom files.
                for (entry in source.files) {
                    val old = target.resolve(entry.path)
                    val new = staged.resolve(entry.path)
                    if (!old.canonicalFile.toPath().startsWith(target.canonicalFile.toPath()) || !old.isFile || old.length() != new.length() || !digest(old).contentEquals(digest(new)))
                        throw TransferFailure(DownloadIssue.Conflict)
                }
            } else {
                Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            }
        }
        // Re-entering after process death between rename and Room commit is idempotent.
        if (!target.isDirectory) throw TransferFailure(DownloadIssue.Storage)
    }.getOrThrow()
    Unit
}

private suspend fun digest(file: File): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    file.inputStream().use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest()
}
