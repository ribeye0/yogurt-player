package cc.onsei.yogurt.translation

import cc.onsei.yogurt.YogurtApplication
import android.content.Context
import android.net.Uri
import cc.onsei.yogurt.download.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.net.InetAddress
import java.security.MessageDigest
import kotlinx.coroutines.flow.update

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

enum class ModelDownloadPhase { Queued, Downloading, Verifying, Paused, Failed, Installed }

data class ModelStatus(
    val ready: Boolean, val percent: Int? = null, val error: Boolean = false,
    val download: ModelDownloadPhase? = null, val wifiRequired: Boolean = false, val removing: Boolean = false,
)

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
    private val partial = File(file.parentFile, "${file.name}.download")
    private val prefs = context.getSharedPreferences("model-downloads", Context.MODE_PRIVATE)
    private val sourceKey = spec.name + ".source"
    private val installedKey = spec.name + ".installed"
    private val addedAtKey = spec.name + ".addedAt"
    internal val downloadAddedAt: Long get() = prefs.getLong(addedAtKey, 0L)
    private val status = MutableStateFlow(when {
        file.length() == spec.bytes -> ModelStatus(true, download = ModelDownloadPhase.Installed.takeIf { prefs.getBoolean(installedKey, false) })
        prefs.contains(sourceKey) -> stopped()
        else -> ModelStatus(false)
    })
    val state = status.asStateFlow()
    private var transfer: Job? = null

    private val fileUse = Mutex()

    internal suspend fun <T> withModelFile(action: suspend (File) -> T) = fileUse.withLock { action(file) }

    internal fun dismissCompletedDownload() {
        val current = status.value
        if (current.download != ModelDownloadPhase.Installed) return
        prefs.edit().remove(installedKey).remove(addedAtKey).apply()
        status.value = current.copy(download = null)
    }

    internal fun removeInstalled() {
        val installed = status.value
        if (!installed.ready) return
        status.value = ModelStatus(false, removing = true)
        scope.launch(Dispatchers.IO) {
            fileUse.withLock {
                try {
                    for (owned in listOf(partial, File(file.parentFile, "${file.name}.part"), file)) {
                        if (owned.exists()) check(owned.delete())
                    }
                    prefs.edit().remove(sourceKey).remove(installedKey).remove(addedAtKey).apply()
                    status.value = ModelStatus(false)
                } catch (_: Exception) {
                    status.value = installed.copy(error = true)
                }
            }
        }
    }

    private fun percent(bytes: Long) = (100 * bytes / spec.bytes).toInt().coerceIn(0, 100)
    private fun stopped(error: Boolean = false, wifi: Boolean = false) = ModelStatus(false, percent(partial.length()), error,
        if (error) ModelDownloadPhase.Failed else ModelDownloadPhase.Paused, wifi)

    // UI commands and service ownership changes are serialized on the main thread.
    fun download(address: String) {
        val current = status.value
        if (current.ready || current.removing || current.percent != null && current.download !in stoppedPhases) return
        val url = runCatching { address.trim().toHttpUrl().takeIf { it.isModelDownloadLink() } }.getOrNull()
        if (url == null) { status.value = current.copy(error = true); return }
        val edit = prefs.edit().putString(sourceKey, url.toString()).remove(installedKey)
        if (current.download == null) edit.putLong(addedAtKey, System.currentTimeMillis())
        edit.apply()
        status.value = ModelStatus(false, percent(partial.length()), download = ModelDownloadPhase.Queued)
        try { ModelDownloadService.start(context, spec) }
        catch (_: IllegalStateException) { status.value = stopped(error = true) }
    }

    fun resume() { prefs.getString(sourceKey, null)?.let(::download) }
    fun pause() {
        if (status.value.download == ModelDownloadPhase.Queued) status.value = stopped()
        else transfer?.cancel()
    }

    fun discard() {
        if (status.value.download !in stoppedPhases || transfer != null) return
        if (partial.exists() && !partial.delete()) { status.value = stopped(error = true); return }
        prefs.edit().remove(sourceKey).remove(addedAtKey).apply()
        status.value = ModelStatus(false)
    }

    internal fun startDenied() {
        if (status.value.download == ModelDownloadPhase.Queued) status.value = stopped(error = true)
    }

    internal suspend fun receive(progress: () -> Unit = {}) {
        if (status.value.download != ModelDownloadPhase.Queued || transfer != null) return
        transfer = currentCoroutineContext()[Job]
        val app = context.applicationContext as YogurtApplication
        status.value = status.value.copy(download = ModelDownloadPhase.Downloading)
        try {
            val url = requireNotNull(prefs.getString(sourceKey, null)).toHttpUrl()
            require(url.isModelDownloadLink())
            withContext(Dispatchers.IO) {
                if (partial.length() != spec.bytes) withDownloadNetwork(downloadNetwork(context, app.preferencesRepository)) { network ->
                    val client = if (network == null) http else http.newBuilder().socketFactory(network.socketFactory)
                        .dns(object : Dns { override fun lookup(hostname: String): List<InetAddress> = network.getAllByName(hostname).toList() })
                        .build()
                    receiveModel(client, url, partial, spec.bytes, app.downloadLimiter::consume) { bytes ->
                        progress()
                        val value = percent(bytes)
                        if (status.value.percent != value) status.update { it.copy(percent = value) }
                    }
                }
                status.value = ModelStatus(false, 100, download = ModelDownloadPhase.Verifying)
                publishVerifiedModel(partial, file, spec.bytes, spec.sha256, progress)
            }
        } catch (e: CancellationException) {
            status.value = stopped()
            throw e
        } catch (e: Exception) {
            status.value = stopped(error = currentCoroutineContext().isActive, wifi = (e as? TransferFailure)?.issue == DownloadIssue.Wifi)
        } finally {
            transfer = null
            if (file.length() == spec.bytes) {
                prefs.edit().remove(sourceKey).putBoolean(installedKey, true).apply()
                status.value = ModelStatus(true, download = ModelDownloadPhase.Installed)
            }
        }
    }

    fun import(uri: Uri) {
        val current = status.value
        if (current.ready || current.removing || current.percent != null || !status.compareAndSet(current, ModelStatus(false, 0))) return
        scope.launch(Dispatchers.IO) {
            val staging = File(file.parentFile, "${file.name}.part")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                    staging.outputStream().use { output ->
                        val buffer = ByteArray(128 * 1024)
                        var bytes = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            bytes += n
                            require(bytes <= spec.bytes)
                            output.write(buffer, 0, n)
                            digest.update(buffer, 0, n)
                            status.value = ModelStatus(false, percent(bytes))
                        }
                    }
                }
                commitModel(staging, file, spec.bytes, spec.sha256, digest)
                status.value = ModelStatus(true)
            } catch (e: CancellationException) { status.value = ModelStatus(false); throw e }
            catch (_: Exception) { status.value = ModelStatus(false, error = true) }
            finally { staging.delete() }
        }
    }

    companion object {
        private val http = OkHttpClient.Builder().followSslRedirects(false).build()
        private val stoppedPhases = setOf(ModelDownloadPhase.Paused, ModelDownloadPhase.Failed)
    }
}

@OptIn(ExperimentalStdlibApi::class)
internal fun ByteArray.toHex(): String = toHexString()
