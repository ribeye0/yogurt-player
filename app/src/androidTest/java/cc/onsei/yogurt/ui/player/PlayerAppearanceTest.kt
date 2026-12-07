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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.MiniPlayerAction
import cc.onsei.yogurt.data.repository.SeekIntervals
import cc.onsei.yogurt.data.repository.SubtitleTextSize
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class PlayerAppearanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun miniPlayerFormatSharesTheCreditLineAndLeavesTitleWidthAlone() {
        val format = mutableStateOf<String?>("FLAC 48 kHz")
        val title = "A long audio filename that extends beyond the available width"
        val credit = mutableStateOf<String?>("A circle with a long name")
        compose.setContent {
            Box(Modifier.size(320.dp, 110.dp)) {
                MiniPlayer(title = title, artist = credit.value, audioFormatText = format.value,
                    intervals = SeekIntervals(), action = MiniPlayerAction.REWIND,
                    onSeekBack = {}, onSeekForward = {}, onPrevious = {}, onNext = {})
            }
        }
        fun bounds(text: String) = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val titleBounds = bounds(title)
        val badge = bounds("FLAC")
        assertTrue(badge.top >= titleBounds.bottom)
        val creditBounds = bounds(requireNotNull(credit.value))
        assertTrue(creditBounds.left >= badge.right)
        assertTrue(creditBounds.top < badge.bottom)
        val badgePadding = with(compose.density) { 4.dp.toPx() }
        assertTrue(badge.left - titleBounds.left in 0f..(badgePadding + 1f))
        compose.runOnIdle { credit.value = null }
        assertEquals(badge.left, bounds("FLAC").left, 0.1f)
        compose.runOnIdle { credit.value = "Circle" }
        compose.runOnIdle { format.value = null }
        assertEquals(titleBounds.width, bounds(title).width, 0.1f)
        assertEquals(titleBounds.left, bounds("Circle").left, 0.1f)
    }

    @Test fun previewUpdatesAndRemembersSeparateSubtitleStyles() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val prefs = app.preferencesRepository
        val initial = runBlocking { prefs.subtitleAppearance.first() }
        val cue = "現在播放的台詞"
        fun select(label: Int) = compose.onNodeWithText(app.getString(label)).performScrollTo().performClick()
        fun previewSize(): Float {
            val result = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(cue).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
            return result.single().layoutInput.style.fontSize.value
        }
        try {
            runBlocking { prefs.setSubtitleTextSize(SubtitleTextSize.STANDARD, false) }
            compose.setContent { SubtitleAppearanceDialog(cue) {} }
            val standard = previewSize()
            select(R.string.subtitle_size_large)
            compose.waitUntil(5000) { previewSize() > standard }
            select(R.string.desktop_subtitles)
            select(R.string.subtitle_size_small)
            compose.onNodeWithText("100%").performScrollTo().performClick()
            compose.waitUntil(5000) { runBlocking { prefs.subtitleAppearance.first() }.backgroundTransparency == 100 }
            val result = runBlocking { prefs.subtitleAppearance.first() }
            assertEquals(SubtitleTextSize.LARGE, result.player)
            assertEquals(SubtitleTextSize.SMALL, result.desktop)
            select(R.string.player_and_transcript)
            assertTrue(previewSize() > standard)
        } finally {
            runBlocking {
                prefs.setSubtitleTextSize(initial.player, false)
                prefs.setSubtitleTextSize(initial.desktop, true)
                prefs.setDesktopSubtitleTransparency(initial.backgroundTransparency)
            }
        }
    }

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
