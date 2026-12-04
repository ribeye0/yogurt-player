package cc.onsei.yogurt.download

import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.dlsite.ArchivePartial
import cc.onsei.yogurt.dlsite.DlsiteDownloads
import cc.onsei.yogurt.dlsite.StoreCookies
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class ResumeDownloadTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private class Pause : IOException()

    @Test fun rangesAndSafeFallbacks() = runBlocking {
        val root = Files.createTempDirectory(inst.targetContext.cacheDir.toPath(), "range").toFile()
        val bytes = ByteArray(270000) { (it % 127).toByte() }
        val cookies = object : StoreCookies {
            override fun read(url: String) = "eridjp=test"
            override fun save(url: String, headers: List<String>) {}
        }
        try {
            for (mode in listOf("resume", "ignored", "stale", "badRange", "unsatisfiable", "noValidator", "weak", "autoResume")) {
                val file = root.resolve("$mode.zip")
                val offsets = mutableListOf<Long>()
                var version = 0
                val http = OkHttpClient.Builder().addInterceptor { chain ->
                    val req = chain.request()
                    val offset = req.header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLong() ?: 0L
                    offsets.add(offset)
                    val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("fixture")
                    val etag = if (mode == "weak") "W/\"v0\"" else "\"v$version\""
                    if (mode != "noValidator") response.header("ETag", etag)
                    val payload = if (version == 0) bytes else bytes.reversedArray()
                    if (offset > 0 && mode == "unsatisfiable") response.code(416).body(ByteArray(0).toResponseBody()).build()
                    else if (offset > 0 && mode != "ignored") {
                        assertEquals("\"v0\"", req.header("If-Range"))
                        val from = if (mode == "badRange") offset - 1 else offset
                        response.code(206).header("Content-Range", "bytes $from-${bytes.lastIndex}/${bytes.size}")
                            .body(payload.copyOfRange(from.toInt(), bytes.size).toResponseBody()).build()
                    } else response.code(200).body(payload.toResponseBody()).build()
                }.build()
                val source = DlsiteDownloads(http, cookies)
                var saved = 0L
                if (mode == "autoResume") {
                    source.download("RJ123456", null, file) { count, _ ->
                        if (saved == 0L && count >= 65536) {
                            saved = count
                            throw java.net.SocketTimeoutException()
                        }
                    }
                } else {
                    try {
                        source.download("RJ123456", null, file) { count, _ -> if (count >= 65536) throw Pause() }
                        fail("Expected interruption")
                    } catch (_: Pause) {}
                    saved = file.length()
                    if (mode in listOf("stale", "ignored")) version++
                    source.download("RJ123456", null, file) { _, _ -> }
                }
                val expected = when (mode) {
                    "noValidator", "weak" -> listOf(0L, 0L)
                    "badRange", "stale", "unsatisfiable" -> listOf(0L, saved, 0L)
                    else -> listOf(0L, saved)
                }
                assertEquals(mode, expected, offsets)
                assertArrayEquals(mode, if (version == 0) bytes else bytes.reversedArray(), file.readBytes())
            }
        } finally { root.deleteRecursively() }
        Unit
    }

    /** Two independently authorized transfers. Stop as soon as the resumed body has yielded data. */
    @Test fun purchasedArchiveRange() = runBlocking {
        val id = InstrumentationRegistry.getArguments().getString("rangeWork")
        assumeNotNull(id)
        val dir = Files.createTempDirectory(inst.targetContext.cacheDir.toPath(), "live-range").toFile()
        var ranged = false
        val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .addInterceptor { chain -> chain.proceed(chain.request()).also { if (it.code == 206) ranged = true } }.build()
        val source = DlsiteDownloads(client)
        val file = dir.resolve("work.zip")
        suspend fun sample(stopAt: Long) {
            try {
                source.download(requireNotNull(id), null, file) { n, _ -> if (n >= stopAt) throw Pause() }
                fail("Expected a larger archive")
            } catch (_: Pause) {}
        }
        try {
            sample(65536)
            val size = file.length()
            val canResume = ArchivePartial.read(file) != null
            val prefix = file.readBytes()
            var firstOffset = -1L
            try {
                source.download(requireNotNull(id), null, file) { n, _ ->
                    if (firstOffset < 0) firstOffset = n
                    if (n >= size + 65536) throw Pause()
                }
            } catch (_: Pause) {}
            assertArrayEquals(prefix, java.io.DataInputStream(file.inputStream()).use { input -> ByteArray(prefix.size).also(input::readFully) })
            assertTrue(file.length() > size)
            inst.sendStatus(0, android.os.Bundle().apply {
                putString("rangeCheck", "hasValidator=$canResume partialResponse=$ranged saved=$size resumedAt=$firstOffset")
            })
        } finally { dir.deleteRecursively() }
        Unit
    }
}
