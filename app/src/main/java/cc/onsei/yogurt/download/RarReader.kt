package cc.onsei.yogurt.download

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipException

/** Reads an ordered set of RAR volumes. Never passes an output path to native code. */
internal object RarReader {
    init { System.loadLibrary("yogurt_archive") }

    private external fun open(fds: IntArray, lengths: LongArray): Long
    private external fun next(handle: Long, size: LongArray): ByteArray?
    private external fun read(handle: Long, buffer: ByteArray): Int
    private external fun close(handle: Long)

    fun extract(parts: List<RarPart>, output: ArchiveOutput) {
        val descriptors = mutableListOf<ParcelFileDescriptor>()
        try {
            val fds = parts.map { part ->
                val descriptor = ParcelFileDescriptor.open(part.file, ParcelFileDescriptor.MODE_READ_ONLY)
                descriptors.add(descriptor)
                Os.lseek(descriptor.fileDescriptor, part.offset, OsConstants.SEEK_SET)
                descriptor.fd
            }
            val handle = open(fds.toIntArray(), LongArray(parts.size) { parts[it].length })
            try {
                val size = LongArray(1)
                while (true) {
                    val bytes = next(handle, size) ?: break
                    val name = try {
                        bytes.decodeToString(throwOnInvalidSequence = true)
                    } catch (_: CharacterCodingException) {
                        throw ZipException("Invalid archive entry name")
                    }
                    if (size[0] == -1L) output.directory(name)
                    else output.file(name, size[0]) { buffer -> read(handle, buffer) }
                }
            } finally {
                close(handle)
            }
        } finally {
            descriptors.forEach { it.close() }
        }
    }
}
