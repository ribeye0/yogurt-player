package cc.onsei.yogurt.dlsite

import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal class RangeMismatch : IOException("Invalid archive range")

/** Only the representation validator and length are persisted beside the partial bytes. */
internal data class ArchivePartial(val size: Long, val total: Long, val validator: String) {
    fun matches(response: Response, current: String?): Boolean {
        val range = response.header("Content-Range")
        val length = response.body?.contentLength() ?: -1
        return current == validator && range == "bytes $size-${total - 1}/$total" &&
            (length == -1L || length == total - size)
    }

    companion object {
        fun metadata(file: File) = File(file.parentFile, file.name + ".resume")

        fun validator(response: Response): String? {
            val etag = response.header("ETag")
            if (etag != null) return etag.takeIf { it.length in 2..512 && it.startsWith('"') && it.endsWith('"') }
            val modified = response.headers.getDate("Last-Modified") ?: return null
            val date = response.headers.getDate("Date") ?: return null
            return response.header("Last-Modified")?.takeIf { date.time - modified.time >= 60000 }
        }

        fun read(file: File): ArchivePartial? {
            val meta = metadata(file)
            if (!file.isFile || meta.length() !in 1..1024) return null
            return try {
                val lines = meta.readLines()
                val total = lines.getOrNull(0)?.toLongOrNull() ?: return null
                val size = file.length()
                if (lines.size == 2 && size in 1 until total) ArchivePartial(size, total, lines[1]) else null
            } catch (_: IOException) { null }
        }

        fun reset(meta: File, validator: String?, total: Long) {
            Files.deleteIfExists(meta.toPath())
            if (validator == null || total <= 0) return
            val temp = File(meta.parentFile, meta.name + ".new")
            temp.writeText("$total\n$validator")
            Files.move(temp.toPath(), meta.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
