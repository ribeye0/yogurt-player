package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.translation.TranslationPhase
import cc.onsei.yogurt.translation.TranslationStatus
import cc.onsei.yogurt.ui.theme.YogurtPrimaryDark

@Composable
internal fun SubtitleTimelineLabel(status: TranslationStatus, positionMs: Long, durationMs: Long, modifier: Modifier = Modifier) {
    val complete = status.phase == TranslationPhase.COMPLETE
    val length = durationMs.takeIf { it > 0 } ?: status.durationMs
    val position = positionMs.coerceIn(0L, length.coerceAtLeast(0))
    val available = status.ready.firstOrNull { position >= it.startMs && position < it.endMs }
    val label = when {
        complete -> stringResource(R.string.translation_timeline_done)
        available != null -> stringResource(R.string.translation_timeline_until, formatTime(available.endMs.coerceAtMost(length)))
        status.phase == TranslationPhase.PREPARING -> stringResource(R.string.translation_timeline_preparing)
        else -> stringResource(R.string.translation_timeline_waiting)
    }
    Text(label, modifier = modifier, color = YogurtPrimaryDark, style = MaterialTheme.typography.labelSmall,
        maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
}

@Composable
internal fun SubtitleTimeline(status: TranslationStatus, positionMs: Long, durationMs: Long) {
    val complete = status.phase == TranslationPhase.COMPLETE
    val length = durationMs.takeIf { it > 0 } ?: status.durationMs
    val position = positionMs.coerceIn(0L, length.coerceAtLeast(0))
    val rail = Modifier.fillMaxWidth().padding(horizontal = 2.dp).height(3.dp)
    if (status.phase == TranslationPhase.PREPARING && status.ready.isEmpty()) {
        LinearProgressIndicator(modifier = rail, color = YogurtPrimaryDark, trackColor = Color.White.copy(alpha = 0.22f))
    } else {
        Canvas(rail) {
            drawRect(if (complete) YogurtPrimaryDark else Color.White.copy(alpha = 0.22f))
            if (length <= 0) return@Canvas
            fun x(ms: Long) = (ms.coerceIn(0L, length).toDouble() / length * size.width).toFloat()
            if (!complete) {
                for (span in status.ready) {
                    val left = x(span.startMs)
                    drawRect(YogurtPrimaryDark, Offset(left, 0f), Size(x(span.endMs) - left, size.height))
                }
            }
            val marker = x(position)
            drawLine(Color.White, Offset(marker, 0f), Offset(marker, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}
