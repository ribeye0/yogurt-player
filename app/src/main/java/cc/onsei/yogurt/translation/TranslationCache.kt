package cc.onsei.yogurt.translation

import android.util.AtomicFile
import cc.onsei.yogurt.subtitle.Cue
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal data class Checkpoint(
    val windows: MutableMap<Window, List<Cue>> = mutableMapOf(),
    var complete: Boolean = false,
    var plan: List<Window>? = null,
    var durationMs: Long = 0,
    val revision: Long = 0,
) {
    fun cues() = windows.entries.sortedBy { it.key.start }.flatMap { it.value }
}

/** Each atomic snapshot includes the completed windows, including windows with no text. */
internal class TranslationCache(private val path: File) {
    private val file = AtomicFile(path)

    fun delete() {
        file.delete()
        // AtomicFile can recover a previous snapshot from a backup on the next read.
        if (listOf(path, File("${path.path}.bak"), File("${path.path}.new")).any { it.exists() }) {
            throw IOException("Could not remove subtitle checkpoint")
        }
    }

    fun read(): Checkpoint {
        val checkpoint = Checkpoint()
        val bytes = try { file.readFully() } catch (_: FileNotFoundException) { return checkpoint }
        return try {
            decode(JSONObject(bytes.decodeToString()), checkpoint)
        } catch (_: JSONException) {
            // The audio remains the source of truth if a generated cache is unreadable.
            Checkpoint()
        }
    }

    private fun decode(json: JSONObject, checkpoint: Checkpoint): Checkpoint {
        val rows = json.getJSONArray("windows")
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            val cues = row.getJSONArray(2)
            checkpoint.windows[Window(row.getInt(0), row.getInt(1))] = List(cues.length()) { n ->
                val cue = cues.getJSONArray(n)
                Cue(cue.getDouble(0), cue.getDouble(1), cue.getString(2), if (cue.length() > 3) cue.getString(3) else null)
            }
        }
        checkpoint.durationMs = json.optLong("durationMs")
        checkpoint.plan = json.optJSONArray("plan")?.let { plan ->
            List(plan.length()) { i ->
                val item = plan.getJSONArray(i)
                Window(item.getInt(0), item.getInt(1))
            }
        }
        checkpoint.complete = json.getBoolean("complete")
        return checkpoint.copy(revision = json.optLong("revision"))
    }

    fun save(checkpoint: Checkpoint) {
        val rows = JSONArray()
        for ((window, cues) in checkpoint.windows) {
            val texts = JSONArray()
            for (cue in cues) {
                val item = JSONArray().put(cue.startSeconds).put(cue.endSeconds).put(cue.text)
                cue.originalText?.let { item.put(it) }
                texts.put(item)
            }
            rows.put(JSONArray().put(window.start).put(window.end).put(texts))
        }
        val json = JSONObject().put("windows", rows).put("complete", checkpoint.complete)
        if (checkpoint.revision > 0) json.put("revision", checkpoint.revision)
        checkpoint.plan?.let { windows ->
            val plan = JSONArray()
            for (window in windows) plan.put(JSONArray().put(window.start).put(window.end))
            json.put("plan", plan).put("durationMs", checkpoint.durationMs)
        }
        val dir = requireNotNull(path.parentFile)
        check(dir.isDirectory || dir.mkdirs())
        val stream = file.startWrite()
        try {
            stream.write(json.toString().encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
    }
}
