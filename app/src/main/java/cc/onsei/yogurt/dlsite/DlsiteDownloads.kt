package cc.onsei.yogurt.dlsite

import android.webkit.CookieManager
import cc.onsei.yogurt.download.ArchiveSource
import cc.onsei.yogurt.download.DownloadIssue
import cc.onsei.yogurt.download.TransferFailure
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

internal interface StoreCookies {
    fun read(url: String): String?
    fun save(url: String, headers: List<String>)
}

private object WebViewCookies : StoreCookies {
    override fun read(url: String) = CookieManager.getInstance().getCookie(url)
    override fun save(url: String, headers: List<String>) {
        if (headers.isEmpty()) return
        val store = CookieManager.getInstance()
        headers.forEach { store.setCookie(url, it) }
        store.flush()
    }
}

internal class DlsiteDownloads(
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS).followRedirects(false).followSslRedirects(false).build(),
    private val cookies: StoreCookies = WebViewCookies,
    private val throttle: suspend (Int) -> Unit = {},
) : ArchiveSource {
    private val store = "https://www.dlsite.com".toHttpUrl()
    private val hosts = setOf("www.dlsite.com", "login.dlsite.com", "play.dlsite.com", "download.dlsite.com")

    private fun archiveUrl(id: String): HttpUrl {
        val work = requireNotNull(WorkIdParser.parse(id))
        return requireNotNull(store.resolve("/home/download/=/product_id/$work.html"))
    }

    private fun trusted(url: HttpUrl) = url.isHttps && url.port == 443 && url.username.isEmpty() &&
        url.password.isEmpty() && (url.host in hosts || url.host.endsWith(".download.dlsite.com"))

    private suspend fun <T> request(http: OkHttpClient, start: HttpUrl, login: Boolean = false,
        probe: Boolean = false, listing: Boolean = false, partial: ArchivePartial? = null, consume: suspend (Response) -> T): T = withContext(Dispatchers.IO) {
        var url = start
        repeat(10) {
            ensureActive()
            if (!trusted(url)) throw TransferFailure(DownloadIssue.Redirect)
            if (!login && (url.host == "login.dlsite.com" || url.encodedPath.startsWith("/home/login"))) {
                throw TransferFailure(DownloadIssue.Login)
            }
            val split = url.host == store.host && (url.encodedPath.startsWith("/home/download/split/") ||
                url.encodedPath.startsWith("/home/split/"))
            if (split && !listing) throw SplitPage(url)
            if (listing && !split) throw TransferFailure(DownloadIssue.Login)
            val request = Request.Builder().url(url).header("Referer", "https://play.dlsite.com/")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36")
                .apply {
                    cookies.read(url.toString())?.let { header("Cookie", it) }
                    header("Accept-Encoding", "identity")
                    if (probe) header("Range", "bytes=0-0")
                    if (partial != null) {
                        header("Range", "bytes=${partial.size}-")
                        header("If-Range", partial.validator)
                    }
                }.build()
            val call = http.newCall(request)
            // Interrupt a blocked socket read immediately, then wait for its file writer to close.
            val guard = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { response ->
                    cookies.save(url.toString(), response.headers.values("Set-Cookie"))
                    when {
                        response.isRedirect -> url = response.header("Location")?.let(url::resolve)
                            ?: throw TransferFailure(DownloadIssue.Redirect)
                        response.code == 401 || response.code == 403 -> throw TransferFailure(DownloadIssue.Login)
                        partial != null && response.code == 416 -> throw RangeMismatch()
                        !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                        login && url.host == "login.dlsite.com" -> throw TransferFailure(DownloadIssue.Login)
                        !login && !listing && response.body?.contentType()?.subtype == "html" -> throw TransferFailure(DownloadIssue.Login)
                        else -> return@withContext consume(response)
                    }
                }
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                throw e
            } finally { guard.cancel() }
        }
        throw TransferFailure(DownloadIssue.Redirect)
    }

    private fun Response.size(): Long? {
        val size = if (code == 206) header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
            else body?.contentLength()
        return size?.takeIf { it > 0 }
    }

    private suspend fun volumes(http: OkHttpClient, page: HttpUrl, id: String): List<RemoteVolume> {
        val links = request(http, page, listing = true) { response ->
            val source = response.body?.source() ?: throw TransferFailure(DownloadIssue.Split)
            if (source.request(1024L * 1024 + 1)) throw TransferFailure(DownloadIssue.Split)
            splitLinks(response.request.url, source.readUtf8(), id)
        }
        return links.map { url ->
            request(http, url, probe = true) { response ->
                RemoteVolume(url, response.size() ?: throw TransferFailure(DownloadIssue.Transfer),
                    ArchivePartial.validator(response))
            }
        }
    }

    override suspend fun probe(id: String, network: android.net.Network?): Long? {
        val http = boundClient(network)
        return try { request(http, archiveUrl(id), probe = true) { it.size() } }
        catch (page: SplitPage) { volumes(http, page.url, id).totalSize() }
    }

    private fun boundClient(network: android.net.Network?): OkHttpClient = if (network == null) client
        else client.newBuilder().socketFactory(network.socketFactory).dns(object : Dns { override fun lookup(hostname: String) = network.getAllByName(hostname).toList() }).build()

    private class InterruptedBody(cause: IOException? = null) : IOException("Archive response interrupted", cause)

    override suspend fun download(id: String, network: android.net.Network?, file: File, progress: (Long, Long) -> Unit) {
        val http = boundClient(network)
        suspend fun login() = request(http, requireNotNull(store.resolve("/home/login/=/skip_register/1")), login = true) { }
        if (!cookies.read(store.toString()).orEmpty().contains("eridjp")) login()
        var renewedLogin = false
        while (true) {
            try {
                try { downloadFile(http, archiveUrl(id), file, progress) }
                catch (page: SplitPage) {
                    val parts = volumes(http, page.url, id)
                    withContext(Dispatchers.IO) {
                        downloadVolumes(file, parts, progress) { url, target, report ->
                            downloadFile(http, url, target, report)
                        }
                    }
                }
                return
            } catch (e: TransferFailure) {
                if (e.issue != DownloadIssue.Login || renewedLogin) throw e
                renewedLogin = true
                login()
            } catch (_: SplitPage) {
                throw TransferFailure(DownloadIssue.Split)
            }
        }
    }

    private suspend fun downloadFile(http: OkHttpClient, url: HttpUrl, file: File, progress: (Long, Long) -> Unit) {
        val metadata = ArchivePartial.metadata(file)
        suspend fun transfer(partial: ArchivePartial?) = request(http, url, partial = partial) { response ->
            if (file.isDirectory) throw TransferFailure(DownloadIssue.Split)
            val body = response.body ?: throw IOException("Empty response")
            val append = response.code == 206
            val validator = ArchivePartial.validator(response)
            if (append && (partial == null || !partial.matches(response, validator))) throw RangeMismatch()
            if (!append && response.code != 200) throw IOException("Unexpected archive response")
            val total = if (append) requireNotNull(partial).total else body.contentLength()
            var count = if (append) requireNotNull(partial).size else 0L
            // Truncate before publishing a new validator, so a crash cannot associate old bytes with it.
            java.io.FileOutputStream(file, append).buffered().use { output ->
                if (!append) ArchivePartial.reset(metadata, validator, total)
                progress(count, total)
                val input = body.byteStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = try { input.read(buffer) } catch (e: IOException) { throw InterruptedBody(e) }
                    if (n < 0) break
                    if (total >= 0 && n > total - count) throw RangeMismatch()
                    throttle(n)
                    output.write(buffer, 0, n)
                    count += n
                    progress(count, total)
                }
            }
            if (count == 0L || (total >= 0 && count != total)) throw InterruptedBody()
        }
        suspend fun fetch() {
            val partial = ArchivePartial.read(file)
            try { transfer(partial) } catch (e: RangeMismatch) {
                metadata.delete()
                if (partial == null) throw e
                transfer(null)
            }
        }
        var retries = 0
        while (true) {
            try {
                fetch()
                return
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                val interrupted = e is InterruptedBody || e is SocketTimeoutException || e is SocketException
                if (!interrupted || retries >= 2) throw e
                // Retry large partials only with a validator. fetch() rechecks it against the new response.
                if (file.length() > 0 && ArchivePartial.read(file) == null) throw e
                delay(1_000L shl retries)
                retries++
            }
        }
    }
}
