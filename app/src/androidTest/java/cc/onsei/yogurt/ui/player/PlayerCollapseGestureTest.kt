package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PlayerCollapseGestureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun scrollAndSeekKeepThePlayerOpenButPullFromTopCollapsesIt() {
        var collapsed = 0
        var position by mutableFloatStateOf(0.2f)
        compose.setContent {
            Column(Modifier.size(320.dp, 320.dp).swipeDownToCollapse { collapsed++ }) {
                Slider(value = position, onValueChange = { position = it }, modifier = Modifier.testTag("seek"))
                Column(Modifier.fillMaxWidth().height(240.dp).testTag("scroll").verticalScroll(rememberScrollState())) {
                    Box(Modifier.fillMaxWidth().height(720.dp))
                }
            }
        }
        compose.onNodeWithTag("seek").performTouchInput {
            swipe(Offset(width * 0.2f, centerY), Offset(width * 0.8f, centerY + 4f))
        }
        compose.runOnIdle { assertTrue(position > 0.65f); assertEquals(0, collapsed) }
        val scroll = compose.onNodeWithTag("scroll")
        fun drag(from: Float, to: Float) = scroll.performTouchInput {
            swipe(Offset(centerX, height * from), Offset(centerX, height * to), durationMillis = 800)
        }
        drag(0.75f, 0.15f)
        drag(0.2f, 0.9f)
        compose.runOnIdle { assertEquals(0, collapsed) }
        drag(0.2f, 0.3f)
        compose.runOnIdle { assertEquals(0, collapsed) }
        drag(0.15f, 0.85f)
        compose.runOnIdle { assertEquals(1, collapsed) }
    }
}
