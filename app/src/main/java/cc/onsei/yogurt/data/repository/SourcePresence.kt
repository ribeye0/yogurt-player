package cc.onsei.yogurt.data.repository

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as Docs
import cc.onsei.yogurt.data.db.DocumentWork
import kotlinx.coroutines.CancellationException

/** A failed query for a work cannot distinguish deletion from lost access.
 * Instead, require a complete listing of its parent, shared by all siblings in this pass. */
internal class SourcePresence(private val resolver: ContentResolver) {
    private val listings = mutableMapOf<Uri, Set<String>?>()

    private fun children(parent: Uri): Set<String>? {
        if (parent !in listings) {
            listings[parent] = try {
                // Some providers return an empty child cursor for a nonexistent directory.
                if (documentName(resolver, parent) == null) null
                else folderChildren(resolver, parent).filter { it.directory }.mapTo(HashSet()) { documentId(it.uri) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
        return listings[parent]
    }

    // null means the provider did not give us enough information to change the index.
    fun present(row: DocumentWork, roots: Set<String>): Boolean? {
        val source = Uri.parse(row.path)
        if (!Docs.isTreeUri(source)) return null
        val child = documentId(source)
        val grant = Docs.getTreeDocumentId(source)
        val tree = Docs.buildTreeDocumentUri(source.authority, grant)
        val selected = row.publishedImport || tree.toString() in roots
        if (source.authority == defaultMusicFolder.authority) {
            if (selected && child != grant) {
                externalFolder(tree, child)?.let { return it }
            }
            // A work can have been indexed through a narrower grant that has since
            // been removed. A selected ancestor can still prove the folder is gone.
            for (root in roots) {
                val other = Uri.parse(root)
                if (other != tree && other.authority == source.authority) {
                    externalFolder(other, child)?.let { return it }
                }
            }
            return null
        }
        if (!selected || child == grant) return null
        // Providers with opaque IDs can only be checked using their recorded parent.
        // Downloads can report the same child with either raw: or msd: IDs.
        val key = row.folderKey?.let(Uri::parse) ?: return null
        if (key.authority != source.authority || key.pathSegments.firstOrNull() != "document") return null
        val parent = Docs.getDocumentId(key)
        if (parent == child) return null
        val ids = children(Docs.buildDocumentUriUsingTree(tree, parent)) ?: return null
        if (child in ids) return true
        if (source.authority == downloadsAuthority) {
            return try { documentName(resolver, source) != null }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
        return false
    }

    private fun externalFolder(tree: Uri, id: String): Boolean? {
        val grant = documentId(tree)
        val prefix = if (grant.endsWith(':')) grant else grant.trimEnd('/') + "/"
        var child = id
        // If an entire grouping folder disappeared, walk up to a readable ancestor.
        while (child != grant && child.startsWith(prefix)) {
            val parent = if ('/' in child.removePrefix(prefix)) child.substringBeforeLast('/') else grant
            val ids = children(Docs.buildDocumentUriUsingTree(tree, parent))
            if (ids != null) {
                if (child !in ids) return false
                return if (child == id) true else null
            }
            child = parent
        }
        return null
    }
}
