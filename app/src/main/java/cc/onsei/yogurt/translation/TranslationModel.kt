package cc.onsei.yogurt.translation

import cc.onsei.yogurt.YogurtApplication
import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

enum class SubtitleModelSpec(
    val modelName: String,
    val bytes: Long,
    val sha256: String,
    private val publishedModel: String,
    private val quantization: String,
) {
    CHINESE("ja-zh-v02-q4_0.bin", 888932908L,
        "e23021730b8573f3557d7f51ed70f8b15ef2c396f0d1b6401507d18af37a5e12", "whisper-large-v2-translate-zh-v0.2-st", "q4_0"),
    JA_760M("ja-760m-q4_0.bin", 474341812L,
        "f4338ee2845835f39d2507fc48348208ebc72b2034d29337373ebc53d1b59061", "whisper-ja-760M", "q4_0"),
    JA_51M("ja-51m-q4_0.bin", 47006962L,
        "0a39e8ca1ed4f62169ab99f47a158cca5cc91d88391f36e3ec4449cec5d855f5", "whisper-ja-51M", "q4_0"),
    JA_51M_Q6_K("ja-51m-q6_k.bin", 65207386L,
        "823e30d7f8ce84148039758cd4e0096fcd48e3581530026681811448997b73a2", "whisper-ja-51M", "q6_k");
    private val publishedFile get() = "$publishedModel-$quantization.bin"
    internal val huggingFaceUrl get() = "https://huggingface.co/yzk9/$publishedModel-ggml/resolve/main/$publishedFile"
    internal val modelScopeUrl get() = "https://modelscope.cn/models/ribeye/$publishedModel-ggml/resolve/master/$publishedFile"
}

enum class SubtitleTask(val cacheDirectory: String, val models: List<SubtitleModelSpec>) {
    CHINESE("subtitles-ja-zh-v1", listOf(SubtitleModelSpec.CHINESE)),
    JAPANESE("subtitles-ja-760m-q4-v1", listOf(SubtitleModelSpec.JA_51M_Q6_K, SubtitleModelSpec.JA_51M, SubtitleModelSpec.JA_760M));

    val defaultModel get() = models.first()
}

data class ModelStatus(val ready: Boolean, val percent: Int? = null, val error: Boolean = false)

internal fun HttpUrl.isModelDownloadLink(): Boolean {
    if (!isHttps || username.isNotEmpty() || password.isNotEmpty()) return false
    if (host == "huggingface.co") return "/resolve/" in encodedPath
    if (host != "modelscope.cn" && host != "www.modelscope.cn") return false
    val parts = pathSegments
    return when {
        parts.size >= 6 && parts.first() == "models" && parts[3] == "resolve" ->
            parts.none { it.isBlank() }
        parts.size == 6 && parts.take(3) == listOf("api", "v1", "models") && parts.last() == "repo" ->
            !queryParameter("FilePath").isNullOrBlank()
        else -> false
    }
}

class TranslationModel(private val context: Context, private val scope: CoroutineScope, val spec: SubtitleModelSpec) {
    internal val file = File(context.noBackupFilesDir, spec.modelName)
    private val status = MutableStateFlow(ModelStatus(file.length() == spec.bytes))
    val state = status.asStateFlow()

    fun import(uri: Uri) = install { copy ->
        requireNotNull(context.contentResolver.openInputStream(uri)).use { copy(it) }
    }

    fun download(address: String) = install(throttle = YogurtApplication.instance.downloadLimiter::consume) { copy ->
        val url = address.trim().toHttpUrl()
        require(url.isModelDownloadLink())
        val client = OkHttpClient.Builder().followSslRedirects(false).build()
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            check(response.isSuccessful)
            requireNotNull(response.body).byteStream().use { copy(it) }
        }
    }

    private fun install(throttle: suspend (Int) -> Unit = {}, read: suspend (suspend (InputStream) -> Unit) -> Unit) {
        val current = status.value
        if (current.ready || current.percent != null || !status.compareAndSet(current, ModelStatus(false, 0))) return
        scope.launch(Dispatchers.IO) {
            val partial = File(file.parentFile, "${file.name}.part")
            val result = try {
                val digest = MessageDigest.getInstance("SHA-256")
                var bytes = 0L
                partial.outputStream().buffered().use { output ->
                    read { input ->
                        val buffer = ByteArray(128 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            bytes += n
                            require(bytes <= spec.bytes)
                            throttle(n)
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            status.value = ModelStatus(false, (bytes * 100 / spec.bytes).toInt())
                        }
                    }
                }
                check(bytes == spec.bytes && digest.digest().toHex() == spec.sha256)
                check(partial.renameTo(file))
                ModelStatus(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ModelStatus(false, error = true)
            } finally {
                partial.delete()
            }
            status.value = result
        }
    }
}

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toHex(): String = toHexString()
