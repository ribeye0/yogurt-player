package cc.onsei.yogurt.dlsite

import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/** Publish a file URI only after the complete product image can be decoded. */
internal object DlsiteCovers {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private val client = OkHttpClient.Builder().followRedirects(false).callTimeout(12, TimeUnit.SECONDS).build()

    suspend fun cache(filesDir: File, url: String): String = withContext(Dispatchers.IO) {
        val directory = File(filesDir, "dlsite-covers")
        val target = File(directory, url.encodeUtf8().sha256().hex())
        if (!target.isFile) {
            directory.mkdirs()
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Cover request failed")
                val source = response.body?.source() ?: throw IOException("Missing product image")
                if (source.request(MAX_BYTES + 1)) throw IOException("Product image too large")
                val bytes = source.readByteArray()
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                if (options.outWidth !in 1..8192 || options.outHeight !in 1..8192) throw IOException("Invalid cover size")
                options.inJustDecodeBounds = false
                options.inSampleSize = maxOf(1, maxOf(options.outWidth, options.outHeight) / 128)
                val preview = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: throw IOException("Invalid product image")
                preview.recycle()
                val temp = File.createTempFile("cover-", ".tmp", directory)
                try {
                    temp.writeBytes(bytes)
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                } finally {
                    temp.delete()
                }
            }
        }
        Uri.fromFile(target).toString()
    }
}
