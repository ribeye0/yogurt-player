package cc.onsei.yogurt.subtitle

import java.io.BufferedReader
import java.io.IOException

internal object LrcParser {
    private const val clock = """(\d{1,7}):([0-5]\d)(?:\.(\d{1,3}))?"""
    private val timestamp = Regex("""\[$clock\]""")
    private val wordTimestamp = Regex("""<$clock>""")
    private val offset = Regex("""\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)

    fun recognizes(line: String): Boolean =
        timestamp.matchesAt(line, 0) || offset.matches(line)

    fun parse(first: String, reader: BufferedReader): List<Cue> {
        val lines = sortedMapOf<Long, MutableList<String>>()
        var offsetMs = 0
        var timestamps = 0
        var expandedCharacters = 0L
        var raw: String? = first
        while (raw != null) {
            val line = raw.trim()
            val adjustment = offset.matchEntire(line)
            if (adjustment != null) {
                adjustment.groupValues[1].toIntOrNull()?.let { offsetMs = it }
            } else {
                var index = 0
                val times = mutableListOf<Long>()
                while (true) {
                    val stamp = timestamp.matchAt(line, index) ?: break
                    if (++timestamps > 100_000) throw IOException("Too many lyric timestamps")
                    val (minutes, seconds, fraction) = stamp.destructured
                    times.add(minutes.toLong() * 60_000 + seconds.toInt() * 1000 + fraction.padEnd(3, '0').toInt())
                    index = stamp.range.last + 1
                    while (index < line.length && line[index].isWhitespace()) index++
                }
                if (times.isNotEmpty()) {
                    val text = wordTimestamp.replace(line.substring(index), "").trim()
                    expandedCharacters += times.size.toLong() * text.length
                    if (expandedCharacters > 16 * 1024 * 1024) throw IOException("Expanded lyrics exceed size limit")
                    for (time in times) {
                        val captions = lines.getOrPut(time) { mutableListOf() }
                        if (text.isNotEmpty()) captions.add(text)
                    }
                }
            }
            raw = reader.readLine()
        }

        // Empty timed lines clear the caption. Equal timestamps often hold bilingual lyrics.
        val entries = lines.entries.toList()
        val cues = buildList {
            for ((i, entry) in entries.withIndex()) {
                val start = (entry.key - offsetMs).coerceAtLeast(0) / 1000.0
                val end = entries.getOrNull(i + 1)?.let { (it.key - offsetMs) / 1000.0 } ?: Double.POSITIVE_INFINITY
                if (entry.value.isNotEmpty() && end > start) {
                    add(Cue(start, end, entry.value.distinct().joinToString("\n")))
                }
            }
        }
        return CueTimeline(cues)
    }
}
