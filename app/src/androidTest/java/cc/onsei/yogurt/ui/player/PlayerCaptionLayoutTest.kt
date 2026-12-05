package cc.onsei.yogurt.ui.player

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.translation.SubtitleTask
import cc.onsei.yogurt.translation.Checkpoint
import cc.onsei.yogurt.translation.TranslationCache
import cc.onsei.yogurt.translation.Window
import cc.onsei.yogurt.translation.toHex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class PlayerCaptionLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun fourLinesRemainVisibleWithTranslationProgress() = checkCaption(347, 705, 1f)
    @Test fun fourLinesRemainVisibleOnShortScreenWithLargerText() = checkCaption(320, 570, 1.3f)

    private fun checkCaption(width: Int, height: Int, fontScale: Float) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val caption = "第一行，回到屋頂。\n第二行，抬頭看天空。\n第三行，風很溫柔。\n第四行，你還記得嗎？"
        val wave = File.createTempFile("caption-", ".wav", app.cacheDir)
        val samples = ByteArray(10 * 32000)
        wave.outputStream().use {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + samples.size).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2)
                .putShort(16).put("data".toByteArray()).putInt(samples.size)
            it.write(header.array())
            it.write(samples)
        }
        val track = Track(id = -System.nanoTime(), workId = "layout", title = "字幕排版測試", fileUri = Uri.fromFile(wave).toString())
        val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:${track.fileUri}".encodeToByteArray()).toHex()
        val file = File(app.noBackupFilesDir, "subtitles-ja-zh-v1/$key.json")
        val window = Window(0, 500)
        TranslationCache(file).save(Checkpoint(mutableMapOf(window to listOf(Cue(0.0, 5.0, caption))),
            plan = listOf(window, Window(500, 1000)), durationMs = 10000))
        val manager = compose.runOnUiThread { app.playbackManager.also { it.connect() } }
        try {
            compose.setContent {
                val density = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                    Box(Modifier.size(width.dp, height.dp)) { NowPlayingScreen({}, {}, manager) }
                }
            }
            compose.waitUntil(10000) { compose.runOnUiThread { manager.controller != null && manager.rememberProgress.value != null } }
            compose.runOnUiThread {
                manager.playWork(Work(id = "layout", title = "作品"), listOf(track))
                manager.controller?.pause()
            }
            compose.waitUntil(10000) { manager.translation.state.value.completed == 1 && manager.playerState.value.durationMs > 0 }
            compose.onNodeWithText(caption, useUnmergedTree = true).assertDoesNotExist()
            compose.runOnUiThread {
                manager.translation.selectTask(SubtitleTask.CHINESE)
                manager.seekTo(1000)
            }
            val node = compose.onNodeWithText(caption, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(4, layout.lineCount)
            assertFalse(layout.hasVisualOverflow)
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue("Last line is clipped: $bounds, ${layout.getLineBottom(3)}", bounds.height + 1 >= layout.getLineBottom(3))
            val until = app.getString(R.string.translation_timeline_until, "00:05")
            val label = compose.onNodeWithText(until, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.bottom <= label.top)
            val time = compose.onNodeWithText("00:10", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(time.top, label.top, 1f)
        } finally {
            compose.runOnUiThread { manager.controller?.stop() }
            wave.delete()
            file.delete()
            app.getSharedPreferences("subtitle-source", 0).edit().remove("$key.source").apply()
        }
    }
}
