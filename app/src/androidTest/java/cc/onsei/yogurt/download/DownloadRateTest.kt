package cc.onsei.yogurt.download

import android.os.Bundle
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.dlsite.DlsiteDownloads
import cc.onsei.yogurt.dlsite.StoreCookies
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DownloadRateTest {
    @Test fun twoArchiveTransfersShareOneLimit() = runBlocking {
        val payload = ByteArray(1024 * 1024) { it.toByte() }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).message("OK").code(200)
                .body(payload.toResponseBody()).build()
        }.build()
        val cookies = object : StoreCookies {
            override fun read(url: String) = "eridjp=fixture"
            override fun save(url: String, headers: List<String>) = Unit
        }
        val limiter = DownloadRateLimiter(MutableStateFlow(1.0))
        val source = DlsiteDownloads(client, cookies, limiter::consume)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val files = List(2) { File.createTempFile("rate", ".zip", instrumentation.targetContext.cacheDir) }
        try {
            val start = SystemClock.elapsedRealtime()
            withTimeout(15000) {
                files.mapIndexed { i, file -> async { source.download("RJ12345$i", null, file) { _, _ -> } } }.awaitAll()
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            assertTrue("Combined limit exceeded: $elapsed ms", elapsed >= 1950)
            files.forEach { assertArrayEquals(payload, it.readBytes()) }
            instrumentation.sendStatus(2, Bundle().apply { putString("rate_sample", "2 MiB in $elapsed ms") })
        } finally {
            files.forEach { it.delete() }
        }
    }

    @Test fun disablingLimitWakesAnActiveTransferAndCancelledWaitersReleaseTheLock() = runBlocking {
        val rate = MutableStateFlow<Double?>(0.01)
        val limiter = DownloadRateLimiter(rate)
        val stopped = launch(start = CoroutineStart.UNDISPATCHED) { limiter.consume(65536) }
        val active = launch(start = CoroutineStart.UNDISPATCHED) { limiter.consume(65536) }
        stopped.cancelAndJoin()
        assertTrue(active.isActive)
        rate.value = 0.0
        withTimeout(1000) { active.join() }
        assertFalse(active.isCancelled)
    }
}
