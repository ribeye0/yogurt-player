package cc.onsei.yogurt.translation

import cc.onsei.yogurt.subtitle.SubtitleParser
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import kotlin.math.roundToLong

internal class SubtitleFileConflict : IOException("The subtitle destination contains a different or edited file")

internal val SubtitleTask.language get() = when (this) {
    SubtitleTask.CHINESE -> "zh"
    SubtitleTask.JAPANESE -> "ja"
}

/** The NOTE carries window boundaries, including silence, so copied partial tracks can resume. */
internal object GeneratedVtt {
    private fun timestamp(seconds: Double): String {
        val ms = (seconds * 1000).roundToLong()
        val hours = (ms / 3600000).toString().padStart(2, '0')
        val minutes = (ms / 60000 % 60).toString().padStart(2, '0')
        val wholeSeconds = (ms / 1000 % 60).toString().padStart(2, '0')
        val millis = (ms % 1000).toString().padStart(3, '0')
        return "$hours:$minutes:$wholeSeconds.$millis"
    }

    private fun checksum(body: String) = MessageDigest.getInstance("SHA-256").digest(body.encodeToByteArray()).toHex()
    private fun header(task: SubtitleTask) = "WEBVTT\n\nNOTE Yogurt/1 ${task.language} "

    /** Language suffixes are also used by supplied subtitles. Only exclude intact Yogurt exports. */
    fun isExport(name: String, open: () -> InputStream?): Boolean {
        val task = SubtitleTask.entries.firstOrNull { name.endsWith(".${it.language}.vtt", ignoreCase = true) }
            ?: return false
        return try {
            open()?.buffered()?.use { input ->
                val prefix = header(task)
                input.mark(prefix.length)
                if (!prefix.all { input.read() == it.code }) return false
                input.reset()
                verifiedBody(task, input.subtitleText())
                true
            } ?: false
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun encode(task: SubtitleTask, saved: Checkpoint): String {
        val windows = saved.windows.keys.sortedBy { it.start }
        fun ranges(items: List<Window>) = items.joinToString(",") { "${it.start}-${it.end}" }.ifEmpty { "-" }
        val body = buildString {
            appendLine("${saved.complete} ${saved.durationMs}")
            appendLine(ranges(windows))
            appendLine(saved.plan?.let(::ranges) ?: "?")
            // Stay inside the existing NOTE so ordinary players only show the revised text.
            if (saved.revision > 0) {
                appendLine("revision ${saved.revision}")
                var index = 0
                for (window in windows) for (cue in saved.windows.getValue(window)) {
                    cue.originalText?.let {
                        appendLine("original $index ${Base64.getEncoder().encodeToString(it.encodeToByteArray())}")
                    }
                    index++
                }
            }
            for (window in windows) {
                for (cue in saved.windows.getValue(window)) {
                    appendLine()
                    appendLine("${timestamp(cue.startSeconds)} --> ${timestamp(cue.endSeconds)}")
                    appendLine(cue.text.lineSequence().filter { it.isNotBlank() }.joinToString("\n")
                        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                }
            }
        }
        return "${header(task)}${checksum(body)}\n$body"
    }

    fun verifiedBody(task: SubtitleTask, text: String): String {
        val prefix = header(task)
        if (!text.startsWith(prefix)) throw SubtitleFileConflict()
        val end = text.indexOf('\n', prefix.length)
        if (end != prefix.length + 64) throw SubtitleFileConflict()
        val body = text.substring(end + 1)
        if (checksum(body) != text.substring(prefix.length, end)) throw SubtitleFileConflict()
        return body
    }

    fun decode(task: SubtitleTask, text: String): Checkpoint {
        val body = verifiedBody(task, text)
        try {
            val lines = body.lineSequence().iterator()
            val status = lines.next().split(' ')
            fun ranges(value: String) = if (value == "-") emptyList() else value.split(',').map {
                val w = Window(it.substringBefore('-').toInt(), it.substringAfter('-').toInt())
                require(w.start >= 0 && w.end > w.start)
                w
            }.also { items -> require(items.zipWithNext().all { (a, b) -> a.end <= b.start }) }
            val done = ranges(lines.next())
            val plan = lines.next().takeUnless { it == "?" }?.let(::ranges)
            val cues = SubtitleParser.parseVtt(text).toMutableList()
            var revision = 0L
            while (lines.hasNext()) {
                val line = lines.next()
                if (line.isBlank()) break
                if (line.startsWith("revision ")) {
                    revision = line.substringAfter(' ').toLong()
                    require(revision > 0)
                } else if (line.startsWith("original ")) {
                    val fields = line.split(' ', limit = 3)
                    val row = fields[1].toInt()
                    val original = Base64.getDecoder().decode(fields[2]).decodeToString()
                    require(revision > 0 && original.isNotBlank())
                    cues[row] = cues[row].copy(originalText = original)
                }
            }
            var index = 0
            val saved = Checkpoint(complete = status.first().toBooleanStrict(), plan = plan, durationMs = status.last().toLong(), revision = revision)
            for (window in done) {
                val start = index
                while (index < cues.size && cues[index].startSeconds < window.end / 100.0) {
                    require(cues[index].startSeconds >= window.start / 100.0 && cues[index].endSeconds <= window.end / 100.0)
                    index++
                }
                saved.windows[window] = cues.subList(start, index)
            }
            require(index == cues.size)
            return saved
        } catch (_: RuntimeException) {
            throw SubtitleFileConflict()
        }
    }
}
