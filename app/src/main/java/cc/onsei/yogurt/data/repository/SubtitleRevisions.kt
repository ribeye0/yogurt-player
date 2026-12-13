package cc.onsei.yogurt.data.repository

import android.content.Context
import android.util.AtomicFile
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.MAX_EDIT_CHARS
import cc.onsei.yogurt.subtitle.revised
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Sparse private copies for read-only scripts. Index the unshifted, unedited source. */
internal class SubtitleRevisions(context: Context) {
    private val root = File(context.noBackupFilesDir, "script-revisions")

    private fun file(key: String, source: String, cues: List<Cue>): AtomicFile {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(source.encodeToByteArray())
        for (cue in cues) {
            val text = cue.originalText ?: cue.text
            digest.update("|${cue.startSeconds}:${cue.endSeconds}:${text.length}:".encodeToByteArray())
            digest.update(text.encodeToByteArray())
        }
        val name = digest.digest().joinToString("") { "%02x".format(it) }
        return AtomicFile(File(File(root, key), name))
    }

    fun load(key: String, source: String, cues: List<Cue>): List<Cue> {
        if (!File(root, key).exists()) return cues
        val copy = file(key, source, cues)
        return try {
            val bytes = copy.openRead().use { stream ->
                require(stream.channel.size() <= 16 * 1024 * 1024)
                stream.readBytes()
            }
            val rows = JSONArray(bytes.decodeToString())
            require(rows.length() <= cues.size)
            cues.revised(buildMap {
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONArray(i)
                    put(row.getInt(0), row.getString(1))
                }
            })
        } catch (_: Exception) {
            // Missing or damaged revisions must never hide the source script.
            cues
        }
    }

    fun save(key: String, source: String, cues: List<Cue>) {
        val copy = file(key, source, cues)
        val rows = JSONArray()
        var chars = 0L
        cues.forEachIndexed { index, cue ->
            if (cue.originalText != null) {
                chars += cue.text.length
                require(chars <= MAX_EDIT_CHARS)
                rows.put(JSONArray().put(index).put(cue.text))
            }
        }
        if (rows.length() == 0) {
            copy.delete()
            if (copy.baseFile.exists()) throw IOException("Could not remove revisions")
            return
        }
        val bytes = rows.toString().encodeToByteArray()
        require(bytes.size <= 16 * 1024 * 1024)
        val stream = copy.startWrite()
        try {
            stream.write(bytes)
            copy.finishWrite(stream)
        } catch (e: IOException) {
            copy.failWrite(stream)
            throw e
        }
    }

    fun delete(key: String) {
        if (!File(root, key).deleteRecursively()) throw IOException("Could not remove revisions")
    }
}
