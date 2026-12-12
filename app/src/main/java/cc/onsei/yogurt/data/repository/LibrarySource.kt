package cc.onsei.yogurt.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import cc.onsei.yogurt.data.model.Track
import java.io.File
import java.io.IOException
import java.nio.file.Files

internal data class LibrarySource(val location: String, val name: String, val files: List<LibraryFile>,
    val folder: LibraryFolder = sourceFolder(location, name), val newestAudioWriteMs: Long = 0)

internal fun readDirectory(directory: File): LibrarySource {
    val root = directory.absoluteFile.normalize()
    require(root.isDirectory) { "Cannot access library directory" }
    val files = root.walkTopDown()
        .onEnter { it == root || !Files.isSymbolicLink(it.toPath()) }
        .onFail { _, cause -> throw cause }
        .filter { it.isFile }
        .map { LibraryFile(it.relativeTo(root).invariantSeparatorsPath, Uri.fromFile(it).toString()) }
        .toList()
    return LibrarySource(root.path, root.name, files)
}

/** DocumentFile.listFiles() suppresses provider errors, which would look like deleted tracks. */
internal fun readTree(resolver: ContentResolver, tree: Uri, onNestedWork: ((FolderChild) -> Unit)? = null,
    includeFiles: Boolean = true, checkAudioWrites: Boolean = false, listedName: String? = null): LibrarySource {
    val grantedId = DocumentsContract.getTreeDocumentId(tree)
    val rootId = if (tree.pathSegments.size == 4 && tree.pathSegments[2] == "document") {
        DocumentsContract.getDocumentId(tree)
    } else grantedId
    val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
    // Android 10's Downloads provider can return a display name for a deleted raw document.
    val name = listedName ?: resolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE), null, null, null)?.use {
        if (it.moveToFirst() && it.getString(1) == Document.MIME_TYPE_DIR) it.getString(0) else null
    } ?: throw IOException("Cannot read library folder")
    val files = mutableListOf<LibraryFile>()
    val pending = ArrayDeque<Pair<String, String>>()
    val visited = mutableSetOf<String>()
    pending.add(rootId to "")
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
    val projection = if (checkAudioWrites && includeFiles) columns + arrayOf(Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE) else columns
    var newestAudioWriteMs = 0L
    while (pending.isNotEmpty()) {
        val (id, prefix) = pending.removeFirst()
        check(visited.add(id)) { "Repeated directory in document tree" }
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        val cursor = resolver.query(children, projection, null, null, null) ?: throw IOException("Cannot list library folder")
        cursor.use {
            if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING) ||
                it.extras.containsKey(DocumentsContract.EXTRA_ERROR)) throw IOException("Incomplete folder listing")
            val modified = if (checkAudioWrites) it.getColumnIndex(Document.COLUMN_LAST_MODIFIED) else -1
            val size = it.getColumnIndex(Document.COLUMN_SIZE)
            while (it.moveToNext()) {
                val childId = requireNotNull(it.getString(0))
                val childName = requireNotNull(it.getString(1))
                require('/' !in childName) { "Ambiguous document name" }
                val path = prefix + childName
                if (it.getString(2) != Document.MIME_TYPE_DIR) {
                    if (includeFiles) {
                        val file = LibraryFile(path, DocumentsContract.buildDocumentUriUsingTree(tree, childId).toString(),
                            if (size >= 0 && !it.isNull(size)) it.getLong(size) else null)
                        files.add(file)
                        if (modified >= 0 && file.extension in audioExtensions && !it.isNull(modified)) {
                            newestAudioWriteMs = maxOf(newestAudioWriteMs, it.getLong(modified))
                        }
                    }
                } else if (onNestedWork != null && childName.startsWith(".yogurt-")) {
                    continue
                } else if (onNestedWork != null && folderProductId(childName) != null) {
                    onNestedWork(FolderChild(DocumentsContract.buildDocumentUriUsingTree(tree, childId), childName, true))
                } else {
                    pending.add(childId to "$path/")
                }
            }
        }
    }
    val location = if (rootId == grantedId) DocumentsContract.buildTreeDocumentUri(tree.authority, rootId).toString()
        else root.toString()
    return LibrarySource(location, name, files, sourceFolder(location, name, resolver), newestAudioWriteMs)
}

/** The scanner encodes the complete relative path after the last #, including any # in a filename. */
internal fun Track.relativeAudioPath(root: String? = null): String {
    scanPath?.substringAfterLast('#', "")?.takeIf { it.isNotEmpty() }?.let { return Uri.decode(it) }
    val uri = Uri.parse(fileUri)
    if (uri.scheme == "file") {
        val path = uri.path.orEmpty()
        if (root != null) {
            val prefix = root.trimEnd('/') + "/"
            if (path.startsWith(prefix)) return path.removePrefix(prefix)
        }
        return uri.lastPathSegment ?: title
    }
    // A legacy document URI can contain an opaque ID instead of a display name.
    return title
}
