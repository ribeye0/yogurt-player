package cc.onsei.yogurt.subtitle

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

private const val MAX_SUBTITLE_BYTES = 16 * 1024 * 1024

/** Bound the bytes consumed even for providers which report no size or filename. */
internal class BoundedSubtitleInputStream(input: InputStream) : FilterInputStream(input) {
    private var remaining = MAX_SUBTITLE_BYTES

    override fun read(): Int {
        val byte = super.read()
        if (byte >= 0 && --remaining < 0) throw IOException("Subtitle exceeds size limit")
        return byte
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = super.read(buffer, offset, minOf(length, remaining + 1))
        if (count > remaining) throw IOException("Subtitle exceeds size limit")
        if (count > 0) remaining -= count
        return count
    }
}

internal fun readSuppliedSubtitles(input: InputStream): List<Cue> =
    SubtitleParser.parse(BoundedSubtitleInputStream(input).bufferedReader(Charsets.UTF_8))
