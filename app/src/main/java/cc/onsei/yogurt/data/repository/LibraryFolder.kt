package cc.onsei.yogurt.data.repository

import android.content.Context
import android.content.ContentResolver
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.net.Uri
import android.provider.DocumentsContract as Docs
import cc.onsei.yogurt.data.model.Work
import java.io.File
import java.io.IOException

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

/** Return the real relative folder to display as the root of the work browser. */
internal fun workBrowserRoot(resolver: ContentResolver, location: String?): String {
    if (location.isNullOrBlank()) return ""
    return try {
        val uri = Uri.parse(location)
        if (uri.scheme == "content" && Docs.isTreeUri(uri)) {
            val name = documentName(resolver, treeDocument(uri)) ?: return ""
            if (folderProductId(name)?.startsWith("RJ") != true) return ""
            val child = folderChildren(resolver, uri).singleOrNull() ?: return ""
            if (child.directory && child.name == name) name else ""
        } else {
            val folder = File(if (uri.scheme == "file") uri.path ?: return "" else location)
            if (!folder.isAbsolute || folderProductId(folder.name)?.startsWith("RJ") != true) return ""
            val child = folder.listFiles()?.singleOrNull() ?: return ""
            if (child.isDirectory && child.name == folder.name) child.name else ""
        }
    } catch (_: IOException) {
        ""
    } catch (_: RuntimeException) {
        // A revoked grant or unavailable provider must not block browsing indexed tracks.
        ""
    }
}

private fun storageVolumeDirectory(context: Context, volume: String): File? {
    if (volume == "primary") return Environment.getExternalStorageDirectory()
    if (Build.VERSION.SDK_INT < 30) return null
    return context.getSystemService(StorageManager::class.java).storageVolumes
        .firstOrNull { it.uuid.equals(volume, ignoreCase = true) }?.directory
}

internal const val downloadsAuthority = "com.android.providers.downloads.documents"

/** These local providers define paths for specific ID forms. Preserve other document IDs verbatim. */
internal fun workPathForCopy(context: Context, location: String): String {
    if (File(location).isAbsolute) return location
    val uri = Uri.parse(location)
    if (uri.scheme == "file") return uri.path ?: location
    if (uri.scheme != "content" || uri.authority !in setOf(defaultMusicFolder.authority, downloadsAuthority)) return location
    val id = try {
        if (Docs.isTreeUri(uri)) documentId(uri) else Docs.getDocumentId(uri)
    } catch (_: IllegalArgumentException) {
        return location
    }
    if (uri.authority == downloadsAuthority) return when {
        id == "downloads" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path
        id.startsWith("raw:/") -> id.removePrefix("raw:")
        else -> location
    }
    if (':' !in id) return location
    val root = storageVolumeDirectory(context, id.substringBefore(':')) ?: return location
    return File(root, id.substringAfter(':')).path
}

/** Root membership uses the actual source document; a nested document can have a broader tree grant. */
internal fun Work.isUnderRoot(context: Context, root: Uri, keepIfUnknown: Boolean = false): Boolean =
    localPath?.let { locationUnderRoot(context, root, it, folderKey, keepIfUnknown) } == true

internal fun locationUnderRoot(context: Context, root: Uri, location: String, folderKey: String? = null,
    keepIfUnknown: Boolean = false): Boolean {
    val source = Uri.parse(location)
    val path = if (source.scheme == "file") source.path else location
    val rootId = documentId(root)
    if (path != null && File(path).isAbsolute) {
        if (root.authority != defaultMusicFolder.authority) return false
        val volume = rootId.substringBefore(':')
        val base = storageVolumeDirectory(context, volume)
        return base != null && File(path).toPath().normalize().startsWith(
            File(base, rootId.substringAfter(':', "")).toPath().normalize())
    }
    if (source.authority != root.authority || !Docs.isTreeUri(source)) return false
    val id = documentId(source)
    if (id == rootId || Docs.getTreeDocumentId(source) == rootId) return true
    if (source.authority == defaultMusicFolder.authority) {
        val prefix = if (rootId.endsWith(':')) rootId else rootId.trimEnd('/') + "/"
        return id.startsWith(prefix)
    }
    if (folderKey == Docs.buildDocumentUri(root.authority, rootId).toString()) return true
    // Other document providers can use opaque IDs. Ask for ancestry rather than guessing from the ID.
    return try {
        Docs.isChildDocument(context.contentResolver, treeDocument(root), Docs.buildDocumentUriUsingTree(root, id))
    } catch (_: SecurityException) { keepIfUnknown }
      catch (_: IllegalArgumentException) { keepIfUnknown }
      catch (_: java.io.FileNotFoundException) { keepIfUnknown }
}
