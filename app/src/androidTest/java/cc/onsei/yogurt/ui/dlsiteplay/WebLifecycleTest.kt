package cc.onsei.yogurt.ui.dlsiteplay

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.webkit.WebView
import androidx.media3.common.MediaItem
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class WebLifecycleTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val web get() = YogurtApplication.instance.dlsiteWeb
    private val show = mutableStateOf(true)

    @Before fun open() {
        rule.setContent { if (show.value) DLsitePlayScreen { show.value = false } }
        rule.waitForIdle()
    }

    private fun tab(open: Boolean) {
        rule.runOnIdle { show.value = open }
        rule.waitForIdle()
    }

    private fun current() = rule.runOnUiThread { web.webViewInstance }

    private fun terminate(view: WebView) {
        rule.waitUntil(10_000) {
            rule.runOnUiThread { view.webViewRenderProcess?.terminate() == true }
        }
        rule.waitUntil(10_000) { current() == null }
        rule.runOnIdle {
            assertNull(view.parent)
            assertNull(web.currentWorkId.value)
            assertNull(web.currentTitle.value)
            assertNull(web.detectedSize.value)
        }
    }

    @Test fun visibleRendererExitOffersRetry() {
        val first = checkNotNull(current())
        terminate(first)
        rule.onNodeWithText(rule.activity.getString(R.string.dl_retry)).performClick()
        rule.waitForIdle()
        assertNotSame(first, checkNotNull(current()))
    }

    @Test fun detachedRendererExitWaitsForReentry() {
        val first = checkNotNull(current())
        repeat(3) {
            tab(false)
            rule.runOnUiThread { assertNull(first.parent) }
            tab(true)
            assertSame(first, current())
        }
        tab(false)
        terminate(first)
        tab(true)
        assertNotSame(first, checkNotNull(current()))
    }

    private fun silence(seconds: Int): ByteArray {
        val size = seconds * 16000
        return ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(size).array()
    }

    @Test fun rendererExitDoesNotInterruptNativePlayback() {
        val view = checkNotNull(current())
        tab(false)
        val app = YogurtApplication.instance
        val fixture = File.createTempFile("renderer", ".wav", app.cacheDir)
        val player = rule.runOnUiThread { app.playbackManager }
        try {
            fixture.writeBytes(silence(30))
            rule.waitUntil(10_000) { rule.runOnUiThread { player.controller != null } }
            val controller = rule.runOnUiThread { checkNotNull(player.controller) }
            rule.runOnUiThread {
                controller.setMediaItem(MediaItem.fromUri(Uri.fromFile(fixture)))
                controller.prepare()
                controller.play()
            }
            rule.waitUntil(5000) { rule.runOnUiThread { controller.isPlaying } }
            terminate(view)
            val position = rule.runOnUiThread { controller.currentPosition }
            rule.waitUntil(5000) {
                rule.runOnUiThread { controller.isPlaying && controller.currentPosition > position + 500 }
            }
            if (InstrumentationRegistry.getArguments().getString("testMediaKeys") == "true") {
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                for (key in listOf("PAUSE", "PLAY")) {
                    ParcelFileDescriptor.AutoCloseInputStream(
                        automation.executeShellCommand("input keyevent KEYCODE_MEDIA_$key")
                    ).use { it.readBytes() }
                    rule.waitUntil(5000) { rule.runOnUiThread { controller.isPlaying == (key == "PLAY") } }
                }
            }
        } finally {
            rule.runOnUiThread {
                player.controller?.stop()
                player.controller?.clearMediaItems()
            }
            fixture.delete()
        }
    }

    private fun script(view: WebView, source: String): String {
        val result = AtomicReference<String>()
        rule.runOnUiThread { view.evaluateJavascript(source) { result.set(it) } }
        rule.waitUntil(5000) { result.get() != null }
        return result.get()
    }

    @Test fun detachedPlayingPageSurvivesAndIdlePageCanBeReleased() {
        val view = checkNotNull(current())
        val data = Base64.encodeToString(silence(2), Base64.NO_WRAP)
        rule.runOnUiThread {
            val page = """<title>fixture</title><audio autoplay loop src="data:audio/wav;base64,$data"></audio>"""
            view.loadDataWithBaseURL("https://play.dlsite.com/", page, "text/html", "UTF-8", null)
        }
        rule.waitUntil(10_000) { rule.runOnUiThread { view.title == "fixture" } }
        rule.runOnUiThread { web.releaseIfIdle() }
        val audio = "document.querySelector('audio')"
        rule.waitUntil(5000) { script(view, "$audio.currentTime > 0") == "true" }
        tab(false)
        rule.runOnUiThread { web.releaseIfIdle() }
        // A subsequent JS callback acts as a barrier for the previous idle probe.
        assertEquals("false", script(view, "$audio.paused"))
        assertSame(view, current())
        script(view, "$audio.pause()")
        rule.waitUntil(5000) {
            !rule.activity.getSystemService(android.media.AudioManager::class.java).isMusicActive
        }
        rule.runOnUiThread { web.releaseIfIdle() }
        rule.waitUntil(5000) { current() == null }
        tab(true)
        assertNotSame(view, checkNotNull(current()))
    }
}
