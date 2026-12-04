package cc.onsei.yogurt.ui.player

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PlayerAppearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun captionCentersSingleAndMultipleLinesAndOpensTranscript() {
        val caption = mutableStateOf("屋上へ。")
        var opened = false
        compose.setContent {
            Box(Modifier.size(300.dp, 180.dp)) { PlayerCaption(caption.value, true) { opened = true } }
        }
        val card = compose.onNode(hasClickAction())
        for (text in listOf("屋上へ。", "第一行\n第二行\n第三行")) {
            compose.runOnIdle { caption.value = text }
            val textBounds = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val cardBounds = card.fetchSemanticsNode().boundsInRoot
            assertEquals(cardBounds.center.y, textBounds.center.y, 1f)
            assertEquals(cardBounds.center.x, textBounds.center.x, 1f)
        }
        card.performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun backdropIsOpaqueWithMissingArtAndBlursTheLoadedCover() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("cover-", ".png", context.cacheDir)
        val underlay = mutableStateOf(Color.Green)
        val cover = mutableStateOf<String?>(null)
        val ambient = mutableStateOf(true)
        try {
            val image = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val pixels = IntArray(96 * 96) { if (it % 96 < 48) android.graphics.Color.RED else android.graphics.Color.BLUE }
            image.setPixels(pixels, 0, 96, 0, 0, 96, 96)
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            compose.setContent {
                Box(Modifier.size(140.dp).background(underlay.value).testTag("backdrop")) {
                    PlayerBackdrop(cover.value, ambient.value)
                }
            }
            fun sample(x: Float): Color {
                val map = compose.onNodeWithTag("backdrop").captureToImage().toPixelMap()
                return map[(map.width * x).toInt(), map.height / 2]
            }
            val fallback = sample(.5f)
            compose.runOnIdle { underlay.value = Color.Magenta }
            assertEquals(fallback, sample(.5f))
            compose.runOnIdle { cover.value = Uri.fromFile(file).toString() }
            compose.waitUntil(10000) { sample(.15f).red > .32f && sample(.85f).blue > .32f }
            val edge = sample(.49f)
            assertTrue("Expected both cover colors at a blurred edge: $edge", edge.red > .06f && edge.blue > .06f)
            compose.runOnIdle { cover.value = Uri.fromFile(File(context.cacheDir, "missing-cover.png")).toString() }
            compose.waitUntil(10000) { sample(.5f) == fallback }
            compose.runOnIdle { cover.value = Uri.fromFile(file).toString(); ambient.value = false }
            val disabled = sample(.5f)
            compose.runOnIdle { underlay.value = Color.Yellow }
            assertEquals(disabled, sample(.5f))
            compose.runOnIdle { ambient.value = true }
            compose.waitUntil(10000) { sample(.15f).red > .32f }
        } finally {
            file.delete()
        }
    }
}
