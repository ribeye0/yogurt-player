package cc.onsei.yogurt.translation

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.*
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.Request

/** A prefix is reusable across mirrors because every model has a pinned size and SHA-256. */
internal suspend fun receiveModel(
    calls: Call.Factory, url: HttpUrl, partial: File, size: Long,
    throttle: suspend (Int) -> Unit, progress: (Long) -> Unit,
) = coroutineScope {
    if (partial.length() > size) check(partial.delete())
    var offset = partial.length()
    var restarted = false
    while (offset < size) {
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
        if (offset > 0) request.header("Range", "bytes=$offset-")
        val call = calls.newCall(request.build())
        val guard = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                if (response.code == 416 && offset > 0 && !restarted) {
                    restarted = true
                    check(partial.delete())
                    offset = 0
                    progress(offset)
                    return@use
                }
                val end = when (response.code) {
                    200 -> { offset = 0; size }
                    206 -> {
                        val range = RANGE.matchEntire(response.header("Content-Range").orEmpty())
                            ?: throw IOException("Missing byte range")
                        val (start, last, total) = range.destructured
                        require(start.toLong() == offset && total.toLong() == size && last.toLong() in offset until size)
                        last.toLong() + 1
                    }
                    else -> throw IOException("HTTP ${response.code}")
                }
                val body = requireNotNull(response.body)
                require(body.contentLength() == -1L || body.contentLength() == end - offset)
                FileOutputStream(partial, offset > 0).use { out ->
                    val input = body.byteStream()
                    val buffer = ByteArray(128 * 1024)
                    progress(offset)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        require(offset + count <= end)
                        throttle(count)
                        out.write(buffer, 0, count)
                        offset += count
                        progress(offset)
                    }
                }
                if (offset != end) throw IOException("Incomplete model response")
            }
        } finally { guard.cancel() }
    }
}

private val RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""")

internal suspend fun publishVerifiedModel(partial: File, destination: File, size: Long, sha256: String,
    progress: () -> Unit = {}) {
    val digest = MessageDigest.getInstance("SHA-256")
    partial.inputStream().buffered().use { input ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
            progress()
        }
    }
    commitModel(partial, destination, size, sha256, digest)
}

internal suspend fun commitModel(partial: File, destination: File, size: Long, sha256: String, digest: MessageDigest) {
    if (partial.length() != size || digest.digest().toHex() != sha256) {
        check(partial.delete())
        throw IOException("Model checksum mismatch")
    }
    currentCoroutineContext().ensureActive()
    check(partial.renameTo(destination))
}
