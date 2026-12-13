package cc.onsei.yogurt.data.repository

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Work
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.LinkOption

internal class WorkDeletionIssue(val messageId: Int) : Exception()

private fun unsafe(): Nothing = throw WorkDeletionIssue(R.string.delete_local_unsafe)

private fun localPath(context: Context, location: String): File? =
    File(workPathForCopy(context, location)).takeIf { it.isAbsolute }?.canonicalFile

/** Downloads may return a raw URI on creation but expose the very same directory as msd: on
 * the next scan. Resolve opaque IDs through directory listings under the actual SAF grant. */
internal fun deletionPaths(context: Context, locations: Collection<String>): Map<String, String> {
    val paths = mutableMapOf<String, String>()
    val unresolved = mutableMapOf<String, MutableList<String>>()
    for (location in locations.distinct()) {
        val path = localPath(context, location)
        if (path != null) paths[location] = path.path else {
            val uri = Uri.parse(location)
            if (uri.authority == downloadsAuthority && Docs.isTreeUri(uri))
                unresolved.getOrPut(documentId(uri)) { mutableListOf() }.add(location)
        }
    }
    if (unresolved.isEmpty()) return paths
    val resolver = context.contentResolver
    for (grant in resolver.persistedUriPermissions.filter { it.isReadPermission && it.uri.authority == downloadsAuthority }) {
        val rootPath = localPath(context, grant.uri.toString()) ?: continue
        val queue = ArrayDeque<Pair<Uri, File>>()
        val visited = mutableSetOf<String>()
        queue.add(treeDocument(grant.uri) to rootPath)
        while (queue.isNotEmpty() && unresolved.isNotEmpty()) {
            val (directory, path) = queue.removeFirst()
            val id = documentId(directory)
            if (!visited.add(id)) continue
            unresolved.remove(id)?.forEach { paths[it] = path.path }
            if (unresolved.isEmpty()) break
            for (child in folderChildren(resolver, directory)) if (child.directory) {
                if (child.name.isEmpty() || child.name == "." || child.name == ".." || '/' in child.name) unsafe()
                queue.add(child.uri to File(path, child.name))
            }
        }
        if (unresolved.isEmpty()) break
    }
    return paths
}

internal fun deletionPath(context: Context, location: String): String? = deletionPaths(context, listOf(location))[location]

/** Only these local providers define path-based IDs. Other providers may represent remote files. */
internal fun coversDeletionParent(context: Context, tree: Uri, source: Uri): Boolean {
    if (tree.authority != source.authority || !Docs.isTreeUri(tree) || !Docs.isTreeUri(source)) return false
    val parent = documentId(tree)
    val child = documentId(source)
    return when (source.authority) {
        defaultMusicFolder.authority -> {
            val prefix = if (parent.endsWith(':')) parent else parent.trimEnd('/') + "/"
            parent != child && child.startsWith(prefix) && child.substringAfter(':').split('/').none { it == ".." || it == "." }
        }
        downloadsAuthority -> {
            val from = localPath(context, tree.toString()) ?: return false
            val to = localPath(context, source.toString()) ?: return false
            from != to && to.toPath().startsWith(from.toPath())
        }
        else -> false
    }
}

/** Called under the import lock. Protected locations include the original selection even after a child was deleted. */
internal fun prepareFolderDeletion(context: Context, work: Work, protected: Collection<String>, livePath: String?, savedPath: String?): () -> Unit {
    val location = work.localPath ?: unsafe()
    val path = localPath(context, location) ?: (livePath ?: savedPath)?.let(::File)
    if (path != null) {
        val downloads = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).toPath()
        val nearby = path.toPath().startsWith(downloads) || downloads.startsWith(path.toPath())
        val protectedPaths = if (nearby) deletionPaths(context, protected).values.map(::File)
            else protected.mapNotNull { localPath(context, it) }
        if (protectedPaths.any { it.toPath().startsWith(path.toPath()) }) unsafe()
    }
    val uri = Uri.parse(location)
    if (uri.scheme == "content") {
        if (!Docs.isTreeUri(uri) || uri.authority !in setOf(defaultMusicFolder.authority, downloadsAuthority)) unsafe()
        val id = documentId(uri)
        if (uri.authority == downloadsAuthority && path == null) {
            if (context.contentResolver.persistedUriPermissions.none { it.uri.authority == downloadsAuthority && it.isReadPermission })
                throw WorkDeletionIssue(R.string.delete_local_access)
            unsafe()
        }
        val resolver = context.contentResolver
        val protectedDocuments = protected.map(Uri::parse).filter { it.authority == uri.authority && Docs.isTreeUri(it) }
        if (protectedDocuments.any { documentId(it) == id || coversDeletionParent(context, uri, it) }) unsafe()
        val grants = resolver.persistedUriPermissions.filter { it.isWritePermission && it.isReadPermission }
        val pathUri = if (uri.authority == downloadsAuthority && path != null)
            Docs.buildDocumentUriUsingTree(uri, "raw:${path.path}") else uri
        val tree = grants.firstOrNull { coversDeletionParent(context, it.uri, pathUri) }?.uri
            ?: throw WorkDeletionIssue(R.string.delete_local_access)
        val parentId = documentId(pathUri).substringBeforeLast('/', "").ifEmpty {
            if (uri.authority == defaultMusicFolder.authority) id.substringBefore(':') + ":" else unsafe()
        }
        val rawParent = Docs.buildDocumentUriUsingTree(tree, parentId)
        val parent = if (uri.authority == downloadsAuthority && documentId(tree) == "downloads" &&
            path?.parentFile == localPath(context, tree.toString())) treeDocument(tree) else rawParent
        // Only a successful, complete parent listing proves absence (including after a crash).
        val parentIsDirectory = resolver.query(parent, arrayOf(Doc.COLUMN_MIME_TYPE), null, null, null)?.use {
            it.moveToFirst() && it.getString(0) == Doc.MIME_TYPE_DIR
        } == true
        if (!parentIsDirectory) throw IOException()
        val children = folderChildren(resolver, parent)
        val root = if (uri.authority == downloadsAuthority) {
            val matches = children.filter { it.name == path?.name }
            if (matches.size > 1) unsafe()
            val match = matches.singleOrNull()
            if (match != null && !id.startsWith("raw:")) {
                val listedId = documentId(match.uri)
                // A raw parent can list a raw child even when the granted tree lists msd:.
                // Only accept that alias if this check located the opaque ID at that exact path.
                if (listedId != id && !(livePath != null && listedId == "raw:$livePath"))
                    throw WorkDeletionIssue(R.string.delete_local_changed)
            }
            match
        } else children.firstOrNull { documentId(it.uri) == id }
        if (root == null) return {}
        if (!root.directory) unsafe()
        val product = folderProductId(root.name)
        val protectedIds = protectedDocuments.mapTo(mutableSetOf(), ::documentId)
        val visited = mutableSetOf<String>()
        val pending = ArrayDeque<Uri>()
        pending.add(root.uri)
        while (pending.isNotEmpty()) {
            val directory = pending.removeLast()
            val directoryId = documentId(directory)
            if (directoryId in protectedIds || !visited.add(directoryId)) unsafe()
            for (child in folderChildren(resolver, directory)) if (child.directory) {
                if (folderProductId(child.name)?.let { it != product } == true) unsafe()
                pending.add(child.uri)
            }
        }
        val canDelete = resolver.query(root.uri, arrayOf(Doc.COLUMN_FLAGS), null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) and Doc.FLAG_SUPPORTS_DELETE != 0
        } == true
        if (!canDelete) throw WorkDeletionIssue(R.string.delete_local_access)
        return {
            if (!Docs.deleteDocument(resolver, root.uri) || folderChildren(resolver, parent).any { it.name == root.name || documentId(it.uri) == id })
                throw IOException()
        }
    } else {
        if (path == null) unsafe()
        val original = File(if (uri.scheme == "file") uri.path ?: unsafe() else location)
        val parents = listOfNotNull(context.getExternalFilesDir(null)?.resolve("library"), context.noBackupFilesDir.resolve("samples"))
        if (parents.none { it.canonicalFile == path.parentFile } || original.absoluteFile != path) unsafe()
        val files = path.parentFile?.list() ?: throw IOException()
        if (path.name !in files) return {}
        if (!Files.isDirectory(path.toPath(), LinkOption.NOFOLLOW_LINKS)) unsafe()
        val product = folderProductId(path.name)
        // Files.walk does not follow symbolic links. Validate before removing the first entry.
        Files.walk(path.toPath()).use { entries ->
            if (entries.anyMatch { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) &&
                    folderProductId(it.fileName.toString())?.let { nested -> nested != product } == true }) unsafe()
        }
        return {
            Files.walkFileTree(path.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    Files.delete(file)
                    return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    if (exc != null) throw exc
                    Files.delete(dir)
                    return FileVisitResult.CONTINUE
                }
            })
            Unit
        }
    }
}
