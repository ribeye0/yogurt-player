package cc.onsei.yogurt.translation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.provider.DocumentsContract.Document as Doc
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal fun subtitleTree(uri: Uri): Uri? = if (uri.scheme == "content" && Docs.isTreeUri(uri))
    Docs.buildTreeDocumentUri(uri.authority, Docs.getTreeDocumentId(uri)) else null

internal fun persistLibraryAccess(context: Context, tree: Uri) {
    val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    try {
        context.contentResolver.takePersistableUriPermission(tree, read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    } catch (_: SecurityException) {
        context.contentResolver.takePersistableUriPermission(tree, read)
    }
}

private const val MAX_BYTES = 16 * 1024 * 1024

private fun String.subtitleBytes() = encodeToByteArray().also {
    if (it.size > MAX_BYTES) throw IOException("Subtitle exceeds the supported size")
}

internal fun InputStream.subtitleText(): String = use { stream ->
    val buffer = ByteArray(8192)
    val bytes = java.io.ByteArrayOutputStream()
    while (true) {
        val n = stream.read(buffer)
        if (n < 0) break
        if (bytes.size() + n > MAX_BYTES) throw SubtitleFileConflict()
        bytes.write(buffer, 0, n)
    }
    bytes.toString("UTF-8")
}

internal interface SubtitleDirectory {
    fun read(): String?
    fun inspect(): String? = read()
    /** Verify ownership of any existing destination before replacing it. */
    fun write(text: String)
    fun delete()
}

internal fun subtitleDirectory(context: Context, audio: Uri, task: SubtitleTask, legacy: Boolean = false): SubtitleDirectory? {
    val suffix = if (legacy) ".yogurt.${task.language}.vtt" else ".${task.language}.vtt"
    if (audio.scheme == "file") {
        val file = File(requireNotNull(audio.path))
        return LocalSubtitles(File(file.parentFile, "sub"), file.name + suffix, task)
    }
    val tree = subtitleTree(audio) ?: return null
    return TreeSubtitles(context, audio, tree, suffix, task)
}

private class LocalSubtitles(private val dir: File, name: String, private val task: SubtitleTask) : SubtitleDirectory {
    private val file = File(dir, name)
    private fun checkPath() {
        if (Files.isSymbolicLink(dir.toPath()) || Files.isSymbolicLink(file.toPath())) throw SubtitleFileConflict()
    }
    override fun read(): String? {
        checkPath()
        return if (Files.notExists(file.toPath())) null else file.inputStream().subtitleText()
    }
    override fun write(text: String) {
        checkPath()
        Files.createDirectories(dir.toPath())
        val temp = File.createTempFile(".yogurt-", ".tmp", dir)
        try {
            temp.outputStream().use { out ->
                out.write(text.subtitleBytes())
                out.fd.sync()
            }
            read()?.let { GeneratedVtt.verifiedBody(task, it) }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
    override fun delete() {
        checkPath()
        Files.deleteIfExists(file.toPath())
    }
}

private data class Entry(val id: String, val name: String, val directory: Boolean)

/** Document IDs are opaque. Some providers omit findDocumentPath, so fall back to walking the grant. */
private class TreeSubtitles(
    context: Context, private val audio: Uri, private val tree: Uri, private val suffix: String,
    private val task: SubtitleTask,
) : SubtitleDirectory {
    private val resolver = context.contentResolver
    private fun uri(id: String) = Docs.buildDocumentUriUsingTree(tree, id)
    private val projection = arrayOf(Doc.COLUMN_DOCUMENT_ID, Doc.COLUMN_DISPLAY_NAME, Doc.COLUMN_MIME_TYPE)
    private fun entries(query: Uri): List<Entry> = resolver.query(query, projection, null, null, null)?.use { c ->
        buildList {
            while (c.moveToNext()) add(Entry(c.getString(0), c.getString(1), c.getString(2) == Doc.MIME_TYPE_DIR))
        }
    } ?: throw IOException("Document provider unavailable")
    private fun children(parent: String) = entries(Docs.buildChildDocumentsUriUsingTree(tree, parent))
    private val audioName by lazy { entries(audio).single().name }
    private val name get() = audioName + suffix
    private val parent by lazy {
        val audioId = Docs.getDocumentId(audio)
        val path = try {
            Docs.findDocumentPath(resolver, audio)?.path
        } catch (_: UnsupportedOperationException) {
            null
        } catch (_: java.io.FileNotFoundException) {
            null
        }
        if (path != null && path.size >= 2 && path.last() == audioId) path[path.lastIndex - 1] else {
            val queue = ArrayDeque<String>()
            val seen = mutableSetOf<String>()
            queue.add(Docs.getTreeDocumentId(tree))
            var found: String? = null
            while (queue.isNotEmpty() && found == null) {
                val id = queue.removeFirst()
                if (!seen.add(id)) continue
                val entries = children(id)
                if (entries.any { it.id == audioId }) found = id
                else entries.filter { it.directory }.forEach { queue.add(it.id) }
            }
            found ?: throw IOException("Audio is outside the folder grant")
        }
    }

    private var subId: String? = null
    private fun sub(create: Boolean): String? {
        subId?.let { return it }
        val existing = children(parent).firstOrNull { it.name == "sub" }
        if (existing != null && !existing.directory) throw SubtitleFileConflict()
        val id = existing?.id ?: if (create) Docs.getDocumentId(create(parent, Doc.MIME_TYPE_DIR, "sub")) else null
        subId = id
        return id
    }

    private fun create(dir: String, type: String, requested: String): Uri {
        val created = Docs.createDocument(resolver, uri(dir), type, requested) ?: throw IOException("Create failed")
        if (entries(created).single().name != requested) {
            Docs.deleteDocument(resolver, created)
            throw SubtitleFileConflict()
        }
        return created
    }

    private fun rename(doc: Uri, requested: String): Uri {
        val renamed = Docs.renameDocument(resolver, doc, requested) ?: throw IOException("Rename failed")
        if (entries(renamed).single().name != requested) throw IOException("Provider renamed subtitle unexpectedly")
        return renamed
    }
    private fun contents(entry: Entry): String {
        if (entry.directory) throw SubtitleFileConflict()
        return resolver.openInputStream(uri(entry.id))?.subtitleText() ?: throw IOException("Read failed")
    }
    private fun remove(doc: Uri) {
        if (!Docs.deleteDocument(resolver, doc)) throw IOException("Delete failed")
    }

    // Keep the last complete document until its replacement has been closed and renamed.
    private fun current(dir: String): Entry? {
        val files = children(dir)
        val target = files.firstOrNull { it.name == name }
        val previous = files.firstOrNull { it.name == "$name.previous" } ?: return target
        try {
            GeneratedVtt.verifiedBody(task, contents(previous))
        } catch (_: SubtitleFileConflict) {
            // A user file at the backup name does not hide the actual subtitle.
            return target
        }
        if (target != null) {
            GeneratedVtt.verifiedBody(task, contents(target))
            remove(uri(previous.id))
            return target
        }
        return entries(rename(uri(previous.id), name)).single()
    }

    override fun inspect(): String? {
        val dir = sub(false) ?: return null
        val files = children(dir)
        val entry = files.firstOrNull { it.name == name } ?: files.firstOrNull { it.name == "$name.previous" }
        return entry?.let(::contents)
    }

    override fun read(): String? = sub(false)?.let { current(it) }?.let(::contents)

    override fun write(text: String) {
        val dir = requireNotNull(sub(true))
        val old = current(dir)
        if (old != null) {
            GeneratedVtt.verifiedBody(task, contents(old))
            if (children(dir).any { it.name == "$name.previous" }) throw SubtitleFileConflict()
        }
        val staged = create(dir, "text/vtt", ".yogurt-${UUID.randomUUID()}.vtt")
        var committed = false
        try {
            val out = resolver.openOutputStream(staged, "wt") ?: throw IOException("Write failed")
            out.use { it.write(text.subtitleBytes()) }
            val previous = old?.let { rename(uri(it.id), "$name.previous") }
            try {
                rename(staged, name)
                committed = true
            } finally {
                if (!committed && previous != null) rename(previous, name)
            }
            previous?.let(::remove)
        } finally {
            if (!committed) Docs.deleteDocument(resolver, staged)
        }
    }

    override fun delete() {
        val dir = sub(false) ?: return
        current(dir)?.let { entry ->
            GeneratedVtt.verifiedBody(task, contents(entry))
            remove(uri(entry.id))
        }
    }
}
