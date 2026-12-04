package cc.onsei.yogurt.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as Docs
import cc.onsei.yogurt.data.model.Work
import java.io.File

internal data class LibraryFolder(val key: String, val name: String)

internal fun Work.libraryFolder(): LibraryFolder =
    if (folderKey == "") LibraryFolder("", "")
    else if (folderKey != null && folderName != null) LibraryFolder(folderKey, folderName)
    else sourceFolder(localPath, title)

internal fun sourceFolder(location: String?, sourceName: String, resolver: ContentResolver? = null): LibraryFolder {
    if (location.isNullOrBlank()) return LibraryFolder("", "")
    if (!location.startsWith("content://")) {
        val parent = File(location).parentFile ?: File(location)
        return LibraryFolder(parent.path, parent.name.ifEmpty { parent.path })
    }
    val uri = Uri.parse(location)
    val authority = uri.authority ?: return LibraryFolder(location, sourceName)
    if (!Docs.isTreeUri(uri)) return LibraryFolder(location, sourceName)
    val id = if (uri.pathSegments.getOrNull(2) == "document") Docs.getDocumentId(uri) else Docs.getTreeDocumentId(uri)
    fun key(document: String) = Docs.buildDocumentUri(authority, document).toString()

    // ExternalStorageProvider defines its own volume:relative/path IDs. Other providers' IDs are opaque.
    if (authority == "com.android.externalstorage.documents" && ':' in id) {
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':').trimEnd('/')
        val parent = path.substringBeforeLast('/', "")
        return LibraryFolder(key("$volume:$parent"), parent.substringAfterLast('/').ifEmpty { volume })
    }
    val root = Docs.buildDocumentUriUsingTree(uri, id)
    if (resolver != null) {
        try {
            val path = Docs.findDocumentPath(resolver, root)?.path.orEmpty()
            if (path.size >= 2 && path.last() == id) {
                val parent = path[path.lastIndex - 1]
                documentName(resolver, Docs.buildDocumentUriUsingTree(uri, parent))?.let { return LibraryFolder(key(parent), it) }
            }
        } catch (_: Exception) {
            // A tree grant may not expose the parent. Keep this root separate using its own ID.
        }
    }
    return LibraryFolder(key(id), sourceName)
}

internal fun documentName(resolver: ContentResolver, uri: Uri): String? =
    resolver.query(uri, arrayOf(Docs.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
