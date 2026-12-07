package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.playback.EqBands
import cc.onsei.yogurt.playback.EqSettings
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.ln

internal fun NumberFormat.frequency(hz: Int) =
    if (hz < 1000) "$hz Hz" else "${format(hz / 1000.0)} kHz"

internal fun NumberFormat.gainLabel(mb: Int) = "${if (mb > 0) "+" else ""}${format(mb / 100.0)} dB"

@Composable
internal fun rememberEqNumberFormat(): NumberFormat {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 } }
}

@Composable
internal fun EqualizerCurve(
    settings: EqSettings,
    bands: EqBands?,
    selectedHz: Int?,
    onGainChange: (Int, Float) -> Unit,
    onAdjustmentFinished: () -> Unit,
) {
    val numbers = rememberEqNumberFormat()
    val points = remember(settings, bands) {
        bands?.hz?.associateWith { bands.gain(settings, it) }?.toSortedMap() ?: settings.controlPoints.toSortedMap()
    }
    val fullLow = minOf(0, bands?.min ?: minOf(-1500, points.values.minOrNull() ?: 0))
    val fullHigh = maxOf(0, bands?.max ?: maxOf(1500, points.values.maxOrNull() ?: 0))
    val needsFullRange = points.values.any { it !in -600..600 }
    var preferFullRange by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(needsFullRange) { if (needsFullRange) preferFullRange = true }
    val fullRange = preferFullRange || needsFullRange
    val low = if (fullRange) fullLow else maxOf(-600, fullLow)
    val high = if (fullRange) fullHigh else minOf(600, fullHigh)
    val firstHz = minOf(20, points.keys.firstOrNull() ?: 20)
    val lastHz = maxOf(20000, points.keys.lastOrNull() ?: 20000)
    val title = stringResource(if (bands == null) R.string.eq_curve_preview else R.string.eq_curve)
    val selected = selectedHz?.let { hz -> points[hz]?.let { "${numbers.frequency(hz)} · ${numbers.gainLabel(it)}" } }
    val summary = selected ?: points.entries.joinToString { (hz, gain) -> "${numbers.frequency(hz)} ${numbers.gainLabel(gain)}" }
        .ifEmpty { numbers.gainLabel(0) }
    val colors = MaterialTheme.colorScheme
    val textStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val measure = rememberTextMeasurer()
    val yTicks = remember(low, high, numbers, textStyle, measure) {
        listOf(high, 0, low).distinct().map { it to measure.measure(numbers.gainLabel(it), textStyle) }
    }
    val xTicks = remember(firstHz, lastHz, numbers, textStyle, measure) {
        listOf(firstHz, 200, 2000, lastHz).map { it to measure.measure(numbers.frequency(it), textStyle) }
    }

    val density = LocalDensity.current
    val graphHeight = with(density) { maxOf(140.dp, (4 * yTicks.maxOf { it.second.size.height }).toDp() + 20.dp) }
    val pad = with(density) { 5.dp.toPx() }
    val geometry = CurveGeometry(
        left = yTicks.maxOf { it.second.size.width } + pad * 2,
        top = yTicks.maxOf { it.second.size.height } / 2f + pad,
        rightInset = pad, bottomInset = xTicks.maxOf { it.second.size.height } + pad * 2,
        firstHz = firstHz, lastHz = lastHz, low = low, high = high,
    )
    val latestPoints by rememberUpdatedState(points)
    val changeGain by rememberUpdatedState(onGainChange)
    val finish by rememberUpdatedState(onAdjustmentFinished)
    val dragPoints = if (bands == null) Modifier else Modifier.pointerInput(bands, geometry) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val width = size.width.toFloat()
            val height = size.height.toFloat()
            if (!geometry.fits(width, height)) return@awaitEachGesture
            fun distance(point: Map.Entry<Int, Int>): Float {
                val center = Offset(geometry.x(point.key, width), geometry.y(point.value, height))
                return (center - down.position).getDistance()
            }
            val point = latestPoints.entries.minByOrNull(::distance) ?: return@awaitEachGesture
            if (distance(point) > 24.dp.toPx()) return@awaitEachGesture
            down.consume()
            var moved = false
            try {
                do {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (change.isConsumed) break
                    val dy = change.position.y - down.position.y
                    if (moved || abs(dy) > viewConfiguration.touchSlop) {
                        moved = true
                        changeGain(point.key, geometry.dragGain(point.value, dy, height))
                    }
                    change.consume()
                } while (change.pressed)
            } finally {
                if (moved) finish()
            }
        }
    }

    Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                if (selected != null) Text(selected, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                if (fullLow < -600 || fullHigh > 600) {
                    IconButton(onClick = { preferFullRange = !fullRange }, enabled = !needsFullRange) {
                        Icon(if (fullRange) Icons.Outlined.ZoomIn else Icons.Outlined.ZoomOut,
                            stringResource(if (fullRange) R.string.eq_zoom_in else R.string.eq_zoom_out))
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(graphHeight).then(dragPoints).clearAndSetSemantics {
                contentDescription = title
                stateDescription = summary
            }) {
                if (!geometry.fits(size.width, size.height)) return@Canvas
                val left = geometry.left
                val right = size.width - geometry.rightInset
                val top = geometry.top
                val bottom = size.height - geometry.bottomInset
                fun x(hz: Int) = geometry.x(hz, size.width)
                fun y(mb: Int) = geometry.y(mb, size.height)
                val grid = colors.outlineVariant
                for ((mb, label) in yTicks) {
                    val pos = y(mb)
                    drawLine(if (mb == 0) colors.outline else grid, Offset(left, pos), Offset(right, pos), 1.dp.toPx())
                    drawText(label, topLeft = Offset(left - pad * 2 - label.size.width, pos - label.size.height / 2f))
                }
                var previousLabelEnd = 0f
                for ((hz, label) in xTicks) {
                    val pos = x(hz)
                    drawLine(grid, Offset(pos, top), Offset(pos, bottom), 1.dp.toPx())
                    val start = (pos - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                    if (start >= previousLabelEnd) {
                        drawText(label, topLeft = Offset(start, bottom + pad))
                        previousLabelEnd = start + label.size.width + pad
                    }
                }
                val line = Path().apply {
                    moveTo(left, y(points.values.firstOrNull() ?: 0))
                    for ((hz, mb) in points) lineTo(x(hz), y(mb))
                    lineTo(right, y(points.values.lastOrNull() ?: 0))
                }
                val fill = Path().apply {
                    addPath(line)
                    lineTo(right, y(0))
                    lineTo(left, y(0))
                    close()
                }
                drawPath(fill, colors.primary.copy(alpha = .12f))
                drawPath(line, colors.primary, style = Stroke(2.dp.toPx()))
                for ((hz, mb) in points) {
                    val center = Offset(x(hz), y(mb))
                    if (hz == selectedHz) drawCircle(colors.primary.copy(alpha = .24f), 8.dp.toPx(), center)
                    drawCircle(colors.primary, if (hz == selectedHz) 6.dp.toPx() else 4.dp.toPx(), center)
                }
            }
        }
    }
}

private data class CurveGeometry(
    val left: Float, val top: Float, val rightInset: Float, val bottomInset: Float,
    val firstHz: Int, val lastHz: Int, val low: Int, val high: Int,
) {
    private val logSpan = ln(lastHz.toDouble() / firstHz)

    fun fits(width: Float, height: Float) = width > left + rightInset && height > top + bottomInset
    fun x(hz: Int, width: Float) = left + (width - rightInset - left) * (ln(hz.toDouble() / firstHz) / logSpan).toFloat()
    fun y(mb: Int, height: Float) = top + (height - bottomInset - top) * (high - mb) / (high - low)
    fun dragGain(initial: Int, dy: Float, height: Float) =
        (initial - dy * (high - low) / (height - bottomInset - top)).coerceIn(low.toFloat(), high.toFloat())
}
