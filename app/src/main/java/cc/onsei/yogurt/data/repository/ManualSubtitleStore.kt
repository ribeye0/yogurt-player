package cc.onsei.yogurt.data.repository

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import cc.onsei.yogurt.subtitle.subtitleExtensions
import cc.onsei.yogurt.subtitle.BoundedSubtitleInputStream
import cc.onsei.yogurt.subtitle.withTimingOffset
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.revised
import cc.onsei.yogurt.subtitle.readSuppliedSubtitles
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class ManualSubtitle(val name: String, val cues: List<Cue>, val fingerprint: String, val offsetMs: Int = 0) {
    val displayCues: List<Cue> by lazy { cues.withTimingOffset(offsetMs) }

    // Negative offsets may trim entire rows. Keep those rows when editing visible text.
    internal fun reviseDisplayed(changes: Map<Int, String>): ManualSubtitle {
        var visible = 0
        val raw = buildMap {
            cues.forEachIndexed { index, cue ->
                if (cue.endSeconds + offsetMs / 1000.0 > 0) {
                    changes[visible++]?.let { put(index, it) }
                }
            }
        }
        require(raw.size == changes.size)
        return copy(cues = cues.revised(raw))
    }
}

/** One validated private copy per audio track. The picker only needs a temporary read grant. */
internal class ManualSubtitleStore(private val context: Context) {
    private val directory get() = File(context.noBackupFilesDir, "manual-subtitles")

    fun deleteCopy(key: String) { Files.deleteIfExists(File(directory, key).toPath()) }

    fun read(key: String, name: String): ManualSubtitle = parse(File(directory, key), name)

    private fun parse(file: File, name: String): ManualSubtitle {
        val digest = MessageDigest.getInstance("SHA-256")
        val cues = DigestInputStream(file.inputStream(), digest).use(::readSuppliedSubtitles)
        if (cues.isEmpty()) throw IOException("No timed captions")
        return ManualSubtitle(name, cues, digest.digest().joinToString("") { "%02x".format(it) })
    }

    fun import(key: String, uri: Uri): ManualSubtitle {
        require(uri.scheme == "content")
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }.orEmpty()
        if (name.contains('.') && name.substringAfterLast('.').lowercase() !in subtitleExtensions)
            throw IOException("Unsupported subtitle format")

        val dir = directory
        dir.mkdirs()
        val temp = File.createTempFile("import-", ".tmp", dir)
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("Cannot open subtitle")
            BoundedSubtitleInputStream(input).use { source ->
                temp.outputStream().use { destination -> source.copyTo(destination) }
            }
            val subtitle = parse(temp, name)
            Files.move(temp.toPath(), File(dir, key).toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            return subtitle
        } finally {
            temp.delete()
        }
    }
}
