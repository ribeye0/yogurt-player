package cc.onsei.yogurt.download

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile

private fun openArchive(source: File, charset: Charset): ZipFile {
    val zip = ZipFile(source, charset)
    try {
        // Some Android versions decode names on iteration, after the constructor succeeds.
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (charset == Charsets.UTF_8 && '\uFFFD' in name) {
                // Android may replace malformed UTF-8. Compare the raw name before falling back:
                // an explicitly encoded U+FFFD is a valid character and should survive extraction.
                ZipFile(source, Charsets.ISO_8859_1).use { raw ->
                    val rawNames = raw.entries()
                    while (rawNames.hasMoreElements()) {
                        val rawName = rawNames.nextElement().name
                        if (rawName.any { it.code > 255 }) continue // UTF-8 flag was honored.
                        val bytes = rawName.toByteArray(Charsets.ISO_8859_1)
                        if (!bytes.contentEquals(bytes.toString(Charsets.UTF_8).toByteArray(Charsets.UTF_8))) {
                            throw ZipException("Invalid UTF-8 entry name")
                        }
                    }
                }
                break
            }
        }
        return zip
    } catch (e: Exception) {
        zip.close()
        throw e
    }
}

/** Read the central directory first and verify each fully written entry before publication. */
internal suspend fun unpackArchive(source: File, directory: File, progress: () -> Unit = {}) {
    val zip = try {
        openArchive(source, Charsets.UTF_8)
    } catch (e: Exception) {
        if (e !is ZipException && e !is IllegalArgumentException) throw e
        try { openArchive(source, Charset.forName("MS932")) }
        catch (_: IllegalArgumentException) { throw TransferFailure(DownloadIssue.Archive) }
    }
    zip.use {
        val root = directory.canonicalFile
        if (!root.mkdirs()) throw IOException("Cannot create staging directory")
        val buffer = ByteArray(64 * 1024)
        val owner = currentCoroutineContext()
        for (entry in it.entries()) {
            owner.ensureActive()
            val file = File(root, entry.name).canonicalFile
            if (!file.toPath().startsWith(root.toPath()) || file == root || File(entry.name).isAbsolute)
                throw TransferFailure(DownloadIssue.Archive)
            if (entry.isDirectory) {
                if (!file.isDirectory && !file.mkdirs()) throw IOException("Cannot create archive directory")
                continue
            }
            val parent = requireNotNull(file.parentFile)
            if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Cannot create archive directory")
            if (entry.size > root.usableSpace) throw TransferFailure(DownloadIssue.Storage)
            if (!file.createNewFile()) throw TransferFailure(DownloadIssue.Archive)
            val crc = CRC32()
            var count = 0L
            it.getInputStream(entry).use { input ->
                file.outputStream().buffered().use { output ->
                    while (true) {
                        owner.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        if (count > entry.size) throw TransferFailure(DownloadIssue.Archive)
                        output.write(buffer, 0, n)
                        progress()
                        crc.update(buffer, 0, n)
                    }
                }
            }
            if (count != entry.size || crc.value != entry.crc) throw TransferFailure(DownloadIssue.Archive)
        }
    }
}
