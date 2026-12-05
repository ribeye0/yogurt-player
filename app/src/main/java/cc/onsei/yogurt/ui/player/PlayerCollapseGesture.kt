package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/** A scrollable child can consume touch events even when it is already at the top. */
private class PlayerScrollBoundary : NestedScrollConnection {
    var childMoved = false
    var pulledPastTop = false

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source == NestedScrollSource.UserInput) {
            if (consumed.y != 0f) childMoved = true
            if (available.y > 0f) pulledPastTop = true
        }
        return Offset.Zero
    }
}

@Composable
internal fun Modifier.swipeDownToCollapse(onCollapse: () -> Unit): Modifier {
    val collapse by rememberUpdatedState(onCollapse)
    val boundary = remember { PlayerScrollBoundary() }
    return nestedScroll(boundary).pointerInput(boundary) {
        val threshold = 64.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            boundary.childMoved = false
            boundary.pulledPastTop = false
            var draggingDown = false
            var childClaimed = false
            do {
                val event = awaitPointerEvent()
                val change = event.changes.singleOrNull() ?: return@awaitEachGesture
                if (change.id != down.id) return@awaitEachGesture
                val delta = change.position - down.position
                if (!change.pressed) {
                    if (!change.isConsumed && !boundary.childMoved && draggingDown && delta.y >= threshold && delta.y > abs(delta.x) &&
                        (!childClaimed || boundary.pulledPastTop)) collapse()
                    return@awaitEachGesture
                }
                if (change.isConsumed) childClaimed = true
                if (!draggingDown) {
                    if (delta.getDistance() < viewConfiguration.touchSlop) continue
                    if (delta.y <= abs(delta.x)) return@awaitEachGesture
                    draggingDown = true
                }
                // Let sliders and scrolling children finish gestures they have taken.
                if (!childClaimed) change.consume()
            } while (true)
        }
    }
}
