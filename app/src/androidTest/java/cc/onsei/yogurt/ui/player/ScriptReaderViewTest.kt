package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.subtitle.Cue
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ScriptReaderViewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun currentLineStaysStillAcrossFramesWhenEarlierLinesArrive() {
        val playing = Cue(30.0, 31.0, "Playing")
        val sameTime = playing.copy(text = "Also at 30")
        var cues by mutableStateOf(listOf(playing, sameTime) + (31..45).map {
            Cue(it.toDouble(), it + 1.0, "Line $it")
        })
        compose.setContent {
            Box(Modifier.size(320.dp, 240.dp)) {
                ScriptReaderView(cues, cues.indexOf(playing)) {}
            }
        }
        val currentRow = compose.onNodeWithText(playing.text)
        val initialY = currentRow.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithText(sameTime.text).assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            for (start in listOf(20, 10, 0)) {
                compose.runOnUiThread {
                    cues = (start until start + 10).map { Cue(it.toDouble(), it + 1.0, "Line $it") } + cues
                }
                repeat(4) {
                    compose.mainClock.advanceTimeByFrame()
                    assertEquals(initialY, currentRow.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun backfillPreservesReadingPositionAndPlaybackStillFollowsAndSeeks() {
        fun cue(i: Int) = Cue(i.toDouble(), i + 1.0, "Line $i")
        val current = cue(500)
        var cues by mutableStateOf((480..560).map(::cue))
        var active by mutableIntStateOf(cues.indexOf(current))
        compose.setContent {
            Box(Modifier.size(320.dp, 220.dp)) {
                ScriptReaderView(cues, active) { active = cues.indexOf(it) }
            }
        }
        fun top(text: String) = compose.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        fun prepend(rows: List<Cue>) = compose.runOnIdle {
            cues = rows + cues
            active = cues.indexOf(current)
        }

        val playingY = top(current.text)
        prepend((470 until 480).map(::cue))
        assertEquals(playingY, top(current.text), 1f)

        // Read ahead manually while the same line is playing.
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(cues.indexOf(cue(530)))
        val readingY = top("Line 530")
        prepend((460 until 470).map(::cue))
        assertEquals(readingY, top("Line 530"), 1f)
        // A large backfill can move the anchor outside the lazy list's nearby key map.
        prepend((0 until 460).map(::cue) + listOf(cue(459)))
        assertEquals(readingY, top("Line 530"), 1f)

        compose.onNodeWithText("Line 530").performClick()
        compose.runOnIdle { assertEquals(cue(530), cues[active]) }
        compose.runOnIdle { active = cues.indexOf(cue(507)) }
        compose.onNodeWithText("Line 507").assertIsDisplayed()
    }
}
