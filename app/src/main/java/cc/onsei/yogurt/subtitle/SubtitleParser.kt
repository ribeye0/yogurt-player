package cc.onsei.yogurt.subtitle

/**
 * A single subtitle cue with timing information.
 *
 * Shared by WebVTT, SRT and LRC subtitles.
 * Uses seconds (floating point) for timing, matching DLDR's VTT cue format.
 */
data class Cue(
    val startSeconds: Double,
    val endSeconds: Double,
    val text: String,
    // A null original means this line still has its initial wording.
    val originalText: String? = null,
)

/**
 * WebVTT and SRT subtitle parser with content-based dispatch for LRC.
 *
 * Based on DLDR's vtt.rs parser, adapted for Kotlin.
 * Handles BOM, line ending normalization, HTML tag stripping, and entity decoding.
 */
object SubtitleParser {

    private val TIMESTAMP_PATTERN = Regex("""(\d+:)?(\d{1,2}):(\d{2}[.,]\d{1,3})""")

    fun parseVtt(input: String) = parse(input.reader().buffered(), requireVtt = true)
    fun parseSrt(input: String) = parse(input.reader().buffered(), requireVtt = false)

    internal fun parse(reader: java.io.BufferedReader, requireVtt: Boolean? = null): List<Cue> {
        var first = reader.readLine()?.removePrefix("\uFEFF").orEmpty()
        if (requireVtt == null) {
            // SAF providers may expose only an opaque ID. Identify the first timing line
            // even if an LRC file starts with metadata or an SRT file starts with a cue ID.
            while (!first.startsWith("WEBVTT")) {
                val line = first.trim()
                if (LrcParser.recognizes(line)) return LrcParser.parse(line, reader)
                if ("-->" in first) break
                first = reader.readLine() ?: return emptyList()
            }
        }
        val header = first == "WEBVTT" || first.startsWith("WEBVTT ") || first.startsWith("WEBVTT\t")
        if (requireVtt == true) require(header) { "Not a valid WebVTT file" }
        val cues = mutableListOf<Cue>()
        var line: String? = first
        var skipBlock = requireVtt != false && header
        while (line != null) {
            if (line.isBlank() || skipBlock) {
                if (line.isBlank()) skipBlock = false
                line = reader.readLine()
                continue
            }
            val startOfBlock = line.trim()
            if (startOfBlock.startsWith("NOTE") || startOfBlock == "STYLE" || startOfBlock == "REGION") {
                skipBlock = true
                continue
            }
            // Both formats allow a cue identifier on the line before its timestamps.
            val timing = if (line.contains("-->")) line else reader.readLine()
            if (timing.isNullOrBlank()) {
                line = timing
                continue
            }
            val times = timing.split("-->", limit = 2)
            val start = parseTimestamp(times[0].trim())
            val end = times.getOrNull(1)?.trim()?.substringBefore(' ')?.substringBefore('\t')?.let(::parseTimestamp)
            if (start == null || end == null || !start.isFinite() || !end.isFinite() || end <= start) {
                skipBlock = true
                line = reader.readLine()
                continue
            }
            val text = StringBuilder()
            line = reader.readLine()
            while (!line.isNullOrBlank()) {
                if (text.isNotEmpty()) text.append('\n')
                text.append(line)
                line = reader.readLine()
            }
            val caption = stripHtmlTags(text.toString()).decodeHtmlEntities().trim()
            if (caption.isNotBlank()) cues.add(Cue(start, end, caption))
            if (cues.size >= 100_000) break
        }
        return CueTimeline(cues.sortedBy { it.startSeconds })
    }

    private fun parseTimestamp(value: String): Double? {
        val parts = value.split(":")
        return when (parts.size) {
            2 -> {
                val minutes = parts[0].toDoubleOrNull() ?: return null
                val seconds = parts[1].replace(',', '.').toDoubleOrNull() ?: return null
                if (minutes < 0 || seconds < 0 || seconds >= 60) return null
                minutes * 60.0 + seconds
            }
            3 -> {
                val hours = parts[0].toDoubleOrNull() ?: return null
                val minutes = parts[1].toDoubleOrNull() ?: return null
                val seconds = parts[2].replace(',', '.').toDoubleOrNull() ?: return null
                if (hours < 0 || minutes < 0 || minutes >= 60 || seconds < 0 || seconds >= 60) return null
                hours * 3600.0 + minutes * 60.0 + seconds
            }
            else -> null
        }
    }

    private fun stripHtmlTags(text: String): String {
        val sb = StringBuilder()
        var inTag = false
        for (ch in text) {
            when {
                ch == '<' -> inTag = true
                ch == '>' && inTag -> inTag = false
                !inTag -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun String.decodeHtmlEntities(): String = this
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&nbsp;", " ")
        .replace("&lrm;", "\u200E")
        .replace("&rlm;", "\u200F")
        .replace("&amp;", "&")

    /**
     * Find the subtitle cue active at the given playback position.
     */
    fun findActiveCue(cues: List<Cue>, positionSeconds: Double): Int {
        return (cues as? CueTimeline ?: CueTimeline(cues)).activeAt(positionSeconds)
    }
}
