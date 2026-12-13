package cc.onsei.yogurt.ui.player

import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class WidePlayerInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensScriptOnTheLeftAndQueueInASheet() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext.applicationContext as YogurtApplication
        val dir = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "wide").toFile()
        val audio = File(dir, "audio.mp3")
        inst.context.assets.open("audio/cut-vbr.mp3").use { src -> audio.outputStream().use(src::copyTo) }
        val subtitle = File(dir, "audio.srt").apply { writeText("1\n00:00:00,100 --> 00:00:00,650\nFirst line\n") }
        val work = Work("wide-test", "Wide")
        val track = Track(id = -System.nanoTime(), workId = work.id, title = "First track",
            fileUri = Uri.fromFile(audio).toString(), subtitleUri = Uri.fromFile(subtitle).toString())
        val manager = compose.runOnUiThread { app.playbackManager.also { it.connect() } }
        var revealed: Track? = null
        try {
            compose.setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f)) {
                    Box(Modifier.size(900.dp, 510.dp)) { NowPlayingScreen({}, { revealed = it }, manager) }
                }
            }
            compose.waitUntil(10000) { manager.controller != null && manager.rememberProgress.value != null }
            compose.runOnUiThread { manager.playWork(work, listOf(track)); manager.controller?.pause() }
            compose.waitUntil(10000) { compose.onAllNodesWithText(track.title).fetchSemanticsNodes().isNotEmpty() }
            val controls = compose.onNodeWithContentDescription(app.getString(R.string.player_queue))
            val right = controls.fetchSemanticsNode().boundsInRoot.left
            assertTrue(compose.onNodeWithText(track.title).fetchSemanticsNode().boundsInRoot.right <= right)
            compose.onNodeWithText(app.getString(R.string.player_show_track_folder)).assertDoesNotExist()
            compose.onNodeWithContentDescription(app.getString(R.string.player_script)).performClick()
            val row = compose.onNodeWithText("First line")
            compose.waitUntil(10000) { compose.onAllNodesWithText("First line").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(row.fetchSemanticsNode().boundsInRoot.right <= right)
            val original = subtitle.readText()
            row.performSemanticsAction(SemanticsActions.OnLongClick)
            compose.onNodeWithText(app.getString(R.string.script_edit)).performClick()
            compose.onNode(hasSetTextAction()).performTextReplacement("Revised line")
            compose.onNodeWithText(app.getString(R.string.script_save)).performClick()
            compose.waitUntil(5000) { manager.playerState.value.cues.firstOrNull()?.text == "Revised line" }
            assertEquals(original, subtitle.readText())
            compose.onNodeWithText("Revised line").performSemanticsAction(SemanticsActions.OnLongClick)
            compose.onNode(hasText(app.getString(R.string.loop_this_cue)) and hasClickAction()).performClick()
            compose.waitUntil(5000) { app.cueRepeater.cue.value != null }
            compose.onNodeWithText(app.getString(R.string.stop_cue_loop)).performClick()
            assertNull(app.cueRepeater.cue.value)
            controls.performClick()
            compose.onNodeWithText(app.getString(R.string.player_queue)).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.player_show_track_folder)).performClick()
            assertEquals(track.id, revealed?.id)
        } finally {
            compose.runOnUiThread { manager.controller?.pause(); manager.controller?.clearMediaItems() }
            cc.onsei.yogurt.data.repository.SubtitleRevisions(app).delete(cc.onsei.yogurt.translation.subtitleKey(track))
            dir.deleteRecursively()
        }
    }
}
