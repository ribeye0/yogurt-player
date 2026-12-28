package cc.onsei.yogurt.download

import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipException

private const val MAX_SFX_PREFIX = 2 * 1024 * 1024
private val signature = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1a, 0x07)

internal data class RarPart(val file: File, val offset: Long, val length: Long, val rar5: Boolean)

/** Check volume order and the final ENDARC before extraction. An incomplete set can
 * otherwise look like a valid archive if the last available file ends at a boundary. */
internal fun rarParts(files: List<File>): List<RarPart>? {
    val parts = files.mapIndexed { index, file ->
        val part = RandomAccessFile(file, "r").use { input ->
            input.header(file, index, files.size)
        }
        if (part == null) {
            if (files.size > 1) invalidVolumes()
            return null
        }
        part
    }
    if (parts.any { it.rar5 != parts.first().rar5 }) invalidVolumes()
    return parts
}

private fun RandomAccessFile.header(file: File, index: Int, count: Int): RarPart? {
    val limit = when (read() to read()) {
        ('M'.code to 'Z'.code) -> MAX_SFX_PREFIX
        ('R'.code to 'a'.code) -> 0
        else -> return null
    }
    val bytes = ByteArray(minOf(length(), limit + 8L).toInt())
    seek(0)
    readFully(bytes)
    for (i in 0..(bytes.size - 8)) {
        if (bytes[i] != signature[0] || !signature.indices.all { bytes[i + it] == signature[it] }) continue
        val rar5 = bytes[i + 6].toInt() == 1
        val split = when (bytes[i + 6].toInt()) {
            0 -> {
                seek(i + 9L)
                if (read() != 0x73) continue
                val flags = read()
                if (flags < 0) continue
                flags and 1 != 0
            }
            1 -> {
                if (bytes[i + 7].toInt() != 0) continue
                seek(i + 12L)
                readHeaderInt()
                if (readHeaderInt() != 1) continue
                val flags = readHeaderInt()
                if (flags and 1 != 0) readHeaderInt()
                if (flags and 2 != 0) readHeaderInt()
                val main = readHeaderInt()
                val volume = if (main and 2 != 0) readHeaderInt() else 0
                if (volume != index) invalidVolumes()
                main and 1 != 0
            }
            else -> continue
        }
        if (split != (count > 1)) invalidVolumes()
        val end = if (split) volumeEnd(rar5, index, index < count - 1) else length()
        if (end <= i) invalidVolumes()
        return RarPart(file, i.toLong(), end - i, rar5)
    }
    if (count > 1) invalidVolumes()
    throw ZipException("Missing RAR archive header")
}

// WinRAR optionally pads a volume after ENDARC. Validate its CRC, next-volume flag
// and (when present) RAR4 index. RAR4 treats ENDARC as EOF between complete files,
// so omit intermediate terminators. RAR5 needs the marker to switch dictionaries.
private fun RandomAccessFile.volumeEnd(rar5: Boolean, index: Int, more: Boolean): Long {
    val tail = ByteArray(minOf(length(), 65536L).toInt())
    val base = length() - tail.size
    seek(base)
    readFully(tail)
    fun u(i: Int) = tail[i].toInt() and 255
    fun word(i: Int) = u(i) or (u(i + 1) shl 8)
    val crc = CRC32()
    val lastByte = tail.indexOfLast { it.toInt() != 0 }
    for (i in tail.size - 7 downTo 0) {
        if (rar5) {
            if (i + 8 <= lastByte || i + 8 > tail.size || u(i + 4) != 3 || u(i + 5) != 5) continue
            crc.reset()
            crc.update(tail, i + 4, 4)
            if (crc.value.toInt() != (word(i) or (word(i + 2) shl 16))) continue
            if ((u(i + 7) and 1 != 0) != more) invalidVolumes()
            return base + i + 8
        }
        if (u(i + 2) != 0x7b) continue
        val size = word(i + 5)
        if (size !in 7..64 || i + size <= lastByte || i + size > tail.size) continue
        crc.reset()
        crc.update(tail, i + 2, size - 2)
        if ((crc.value.toInt() and 65535) != word(i)) continue
        val flags = word(i + 3)
        if ((flags and 1 != 0) != more) invalidVolumes()
        if (flags and 8 != 0) {
            val pos = i + if (flags and 2 != 0) 11 else 7
            if (pos + 2 > i + size || word(pos) != index) invalidVolumes()
        }
        return base + i + if (more) 0 else size
    }
    invalidVolumes()
}

private fun RandomAccessFile.readHeaderInt(): Int {
    var value = 0
    for (shift in 0..28 step 7) {
        val byte = read()
        if (byte < 0 || (shift == 28 && byte > 7)) break
        value = value or ((byte and 0x7f) shl shift)
        if (byte < 0x80) return value
    }
    throw ZipException("Invalid RAR header")
}
