package cc.onsei.yogurt.subtitle

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/** Bound the bytes consumed even for providers which report no size or filename. */
internal fun readSuppliedSubtitles(input: InputStream): List<Cue> {
    val bounded = object : FilterInputStream(input) {
        var remaining = 16 * 1024 * 1024

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val count = super.read(buffer, offset, minOf(length, remaining + 1))
            if (count > remaining) throw IOException("Subtitle exceeds size limit")
            if (count > 0) remaining -= count
            return count
        }
    }
    return SubtitleParser.parse(bounded.bufferedReader(Charsets.UTF_8))
}
