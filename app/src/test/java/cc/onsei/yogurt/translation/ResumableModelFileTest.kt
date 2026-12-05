package cc.onsei.yogurt.translation

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ResumableModelFileTest {
    @get:Rule val directory = TemporaryFolder()
    private val url = "https://mirror.test/model".toHttpUrl()
    private val partial get() = File(directory.root, "model.download")
    private val installed get() = File(directory.root, "model.bin")
    private val content = "0123456789"
    private val size = content.length.toLong()
    private val hash = MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).toHex()

    private fun client(response: (Request) -> Response) =
        OkHttpClient.Builder().addInterceptor { chain -> response(chain.request()) }.build()

    private fun Request.reply(code: Int, text: String, range: String? = null): Response = Response.Builder()
        .request(this).protocol(Protocol.HTTP_1_1).code(code).message("Test").body(text.toResponseBody())
        .apply { if (range != null) header("Content-Range", range) }.build()

    @Test fun shortResponseSurvivesAndResumesExactlyAtSavedLength() = runBlocking {
        // A bounded partial response also covers servers that deliver a subset per request.
        var calls = 0
        val first = client {
            if (++calls == 1) it.reply(206, "0123", "bytes 0-3/10")
            else throw IOException("disconnected")
        }
        assertThrows(IOException::class.java) { runBlocking { receiveModel(first, url, partial, size, {}, {}) } }
        assertEquals("0123", partial.readText())
        assertFalse(installed.exists())
        val resumed = client {
            assertEquals("bytes=4-", it.header("Range"))
            assertEquals("identity", it.header("Accept-Encoding"))
            it.reply(206, "456789", "bytes 4-9/10")
        }
        receiveModel(resumed, url, partial, size, {}, {})
        publishVerifiedModel(partial, installed, size, hash)
        assertEquals(content, installed.readText())
        assertFalse(partial.exists())
    }

    @Test fun ignoredRangeReplacesPrefix() = runBlocking {
        partial.writeText("bad!")
        receiveModel(client { it.reply(200, content) }, url, partial, size, {}, {})
        assertEquals(content, partial.readText())
    }

    @Test fun invalidRangePreservesPrefix() {
        for (range in listOf("bytes 2-9/10", "bytes 4-9/11", "bytes 4-12/10")) {
            partial.writeText("0123")
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { receiveModel(client { it.reply(206, "456789", range) }, url, partial, size, {}, {}) }
            }
            assertEquals("0123", partial.readText())
        }
    }

    @Test fun staleRangeCanRestartAndCorruptFileCannotInstall() = runBlocking {
        partial.writeText("0123")
        receiveModel(client {
            if (it.header("Range") != null) it.reply(416, "") else it.reply(200, "xxxxxxxxxx")
        }, url, partial, size, {}, {})
        assertThrows(IOException::class.java) { runBlocking { publishVerifiedModel(partial, installed, size, hash) } }
        assertFalse(installed.exists())
        assertFalse(partial.exists())
    }

    @Test fun completePrefixIsVerifiedWithoutNetwork() = runBlocking {
        partial.writeText(content)
        receiveModel(client { error("Unexpected request") }, url, partial, size, {}, {})
        publishVerifiedModel(partial, installed, size, hash)
        assertEquals(content, installed.readText())
    }
}
