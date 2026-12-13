package cc.onsei.yogurt.data.repository

import android.content.ContentResolver
import cc.onsei.yogurt.R
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import cc.onsei.yogurt.translation.persistLibraryAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

internal fun documentId(uri: Uri): String =
    if (uri.pathSegments.getOrNull(2) == "document") Docs.getDocumentId(uri) else Docs.getTreeDocumentId(uri)

internal fun sameFolderDocument(first: String, second: String): Boolean {
    val a = Uri.parse(first)
    val b = Uri.parse(second)
    return Docs.isTreeUri(a) && Docs.isTreeUri(b) && a.authority == b.authority && documentId(a) == documentId(b)
}

internal fun treeDocument(uri: Uri): Uri = Docs.buildDocumentUriUsingTree(uri, documentId(uri))

internal data class FolderChild(val uri: Uri, val name: String, val directory: Boolean)

internal fun folderChildren(resolver: ContentResolver, parent: Uri): List<FolderChild> {
    val uri = Docs.buildChildDocumentsUriUsingTree(parent, documentId(parent))
    return resolver.query(uri, arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE),
        null, null, null)?.use { rows ->
        if (rows.extras.getBoolean(Docs.EXTRA_LOADING) || rows.extras.containsKey(Docs.EXTRA_ERROR))
            throw IOException("Incomplete folder listing")
        buildList {
            while (rows.moveToNext()) add(FolderChild(Docs.buildDocumentUriUsingTree(parent, rows.getString(0)),
                rows.getString(1), rows.getString(2) == Doc.MIME_TYPE_DIR))
        }
    } ?: throw IOException("Cannot list folder")
}

internal val defaultMusicFolder: Uri = Docs.buildDocumentUri("com.android.externalstorage.documents", "primary:Music")
internal val defaultDownloadTree: Uri = Docs.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Music/yogurt")

internal fun folderLabel(context: Context, uri: Uri): String {
    val id = documentId(uri)
    if (uri.authority != defaultMusicFolder.authority || ':' !in id) return id
    val volume = id.substringBefore(':')
    val label = if (volume == "primary") context.getString(R.string.internal_storage_label) else volume
    val path = id.substringAfter(':')
    return if (path.isEmpty()) label else "$label/$path"
}

internal class WorkDirectories(private val context: Context) {
    private val rootsKey = stringSetPreferencesKey("work_scan_roots")
    private val removedRootsKey = stringSetPreferencesKey("removed_work_scan_roots")
    private val downloadKey = stringPreferencesKey("dlsite_download_directory")
    private val rootsLock = Mutex()
    val roots = context.dataStore.data.map { it[rootsKey].orEmpty() }
    val downloadFolder = context.dataStore.data.map { it[downloadKey]?.let(Uri::parse) ?: defaultDownloadTree }

    suspend fun addRoot(uri: Uri) = withContext(Dispatchers.IO) {
        persistLibraryAccess(context, uri)
        folderChildren(context.contentResolver, uri)
        rootsLock.withLock {
            context.dataStore.edit {
                it[rootsKey] = it[rootsKey].orEmpty() + uri.toString()
                it[removedRootsKey] = it[removedRootsKey].orEmpty() - uri.toString()
            }
        }
        Unit
    }

    // Recheck under the same lock as removal so an in-flight scan cannot add a work back.
    suspend fun <T : Any> whileSelected(root: String, action: suspend () -> T): T? = rootsLock.withLock {
        if (root in roots.first()) action() else null
    }

    suspend fun removeRoot(uri: String, library: LibraryRepository) = rootsLock.withLock {
        val selected = roots.first()
        if (uri in selected) {
            val remaining = selected - uri
            // Persist the removal before touching the index so a later rescan can finish it.
            context.dataStore.edit {
                it[rootsKey] = remaining
                it[removedRootsKey] = it[removedRootsKey].orEmpty() + uri
            }
            library.removeWorksUnderRoot(context, Uri.parse(uri), remaining.map(Uri::parse))
        }
    }

    suspend fun reconcile(library: LibraryRepository, approved: Set<ScanReviewItem> = emptySet()): ScanCleanup = rootsLock.withLock {
        val prefs = context.dataStore.data.first()
        library.reconcileScanSources(context, prefs[rootsKey].orEmpty().map(Uri::parse),
            prefs[removedRootsKey].orEmpty().map(Uri::parse), prefs[downloadKey]?.let(Uri::parse) ?: defaultDownloadTree, approved)
    }

    internal suspend fun withProtectedRoots(action: suspend (Collection<String>) -> Unit) = rootsLock.withLock {
        action(roots.first() + downloadFolder.first().toString())
    }

    suspend fun resetDownloadFolder() {
        rootsLock.withLock { context.dataStore.edit { it.remove(downloadKey) } }
    }

    private val defaultLock = Mutex()

    /** Reuse an existing Music grant, including after restoring the default in Settings. */
    suspend fun destinationForNewTask(): Uri = withContext(Dispatchers.IO) {
        val selected = downloadFolder.first()
        if (selected != defaultDownloadTree || writable(selected)) return@withContext selected
        val music = Docs.buildTreeDocumentUri(defaultMusicFolder.authority, Docs.getDocumentId(defaultMusicFolder))
        if (!writable(music)) return@withContext selected
        try { ensureDefaultFolder(music) }
        catch (_: IOException) { selected }
        catch (_: SecurityException) { selected }
    }

    private suspend fun ensureDefaultFolder(music: Uri): Uri = defaultLock.withLock {
        val resolver = context.contentResolver
        val existing = folderChildren(resolver, music).singleOrNull { it.name == "yogurt" }
        if (existing != null) {
            if (!existing.directory) throw IOException("Expected a folder")
            return@withLock existing.uri
        }
        val created = Docs.createDocument(resolver, treeDocument(music), Doc.MIME_TYPE_DIR, "yogurt")
            ?: throw IOException("Cannot create folder")
        if (documentName(resolver, created) != "yogurt") throw IOException("Cannot use default name")
        created
    }

    suspend fun selectDownloadFolder(tree: Uri, useMusicDefault: Boolean): Uri = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val chosen = if (useMusicDefault && tree.authority == defaultMusicFolder.authority &&
            documentId(tree) == Docs.getDocumentId(defaultMusicFolder)) ensureDefaultFolder(tree) else tree
        if (!writable(chosen)) throw IOException("Directory is not writable")
        rootsLock.withLock { context.dataStore.edit { it[downloadKey] = chosen.toString() } }
        chosen
    }

    fun writable(uri: Uri): Boolean = try {
        val grant = Docs.buildTreeDocumentUri(uri.authority, Docs.getTreeDocumentId(uri))
        context.contentResolver.persistedUriPermissions.any { it.uri == grant && it.isReadPermission && it.isWritePermission } &&
            context.contentResolver.query(treeDocument(uri), arrayOf(Doc.COLUMN_FLAGS), null, null, null)?.use {
                it.moveToFirst() && it.getInt(0) and Doc.FLAG_DIR_SUPPORTS_CREATE != 0
            } == true
    } catch (_: Exception) { false }
}
