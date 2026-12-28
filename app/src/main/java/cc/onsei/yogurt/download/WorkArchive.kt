package cc.onsei.yogurt.download

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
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

/** DLsite downloads use the same staging filename regardless of the remote archive type. */
internal suspend fun unpackArchive(source: File, directory: File, progress: () -> Unit = {}) {
    val rar = rarParts(source.archiveParts())
    val output = ArchiveOutput(directory, currentCoroutineContext(), progress)
    rar?.let { parts ->
        RarReader.extract(parts, output)
        return
    }
    val zip = try {
        openArchive(source, Charsets.UTF_8)
    } catch (e: Exception) {
        if (e !is ZipException && e !is IllegalArgumentException) throw e
        try { openArchive(source, Charset.forName("MS932")) }
        catch (_: IllegalArgumentException) { throw TransferFailure(DownloadIssue.Archive) }
    }
    zip.use {
        for (entry in it.entries()) {
            if (entry.isDirectory) output.directory(entry.name)
            else it.getInputStream(entry).use { input ->
                output.file(entry.name, entry.size, entry.crc) { buffer -> input.read(buffer) }
            }
        }
    }
}

/** Both readers write only regular files to a fresh staging directory. */
internal class ArchiveOutput(directory: File, private val owner: CoroutineContext, private val progress: () -> Unit) {
    private val root = directory.canonicalFile
    private val buffer = ByteArray(64 * 1024)

    init {
        if (!root.mkdirs()) throw IOException("Cannot create staging directory")
    }

    private fun target(raw: String): File {
        owner.ensureActive()
        val name = raw.replace('\\', '/')
        if (name.startsWith('/') || name.getOrNull(1) == ':' || '\u0000' in name ||
            name.split('/').any { it == ".." }) throw TransferFailure(DownloadIssue.Archive)
        val file = File(root, name).canonicalFile
        if (!file.toPath().startsWith(root.toPath()) || file == root) throw TransferFailure(DownloadIssue.Archive)
        return file
    }

    private fun createFolder(folder: File) {
        if (folder.isDirectory) return
        if (folder.exists()) throw TransferFailure(DownloadIssue.Archive)
        if (!folder.mkdirs()) throw IOException("Cannot create archive directory")
    }

    fun directory(name: String) = createFolder(target(name))

    fun file(name: String, size: Long, expectedCrc: Long? = null, read: (ByteArray) -> Int) {
        val file = target(name)
        if (size < 0) throw TransferFailure(DownloadIssue.Archive)
        createFolder(requireNotNull(file.parentFile))
        if (size > root.usableSpace) throw TransferFailure(DownloadIssue.Storage)
        if (!file.createNewFile()) throw TransferFailure(DownloadIssue.Archive)
        // libarchive verifies RAR checksums internally. Java ZipFile needs an explicit check.
        val crc = expectedCrc?.let { CRC32() }
        var count = 0L
        file.outputStream().buffered().use { output ->
            while (true) {
                owner.ensureActive()
                val n = read(buffer)
                if (n <= 0) break
                count += n
                if (count > size) throw TransferFailure(DownloadIssue.Archive)
                output.write(buffer, 0, n)
                progress()
                crc?.update(buffer, 0, n)
            }
        }
        if (count != size || crc?.value != expectedCrc) throw TransferFailure(DownloadIssue.Archive)
    }
}
