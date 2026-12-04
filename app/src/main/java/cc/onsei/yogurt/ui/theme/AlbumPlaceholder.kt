package cc.onsei.yogurt.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp

/** Scales from the mini player thumbnail to the full album cover. */
@Composable
internal fun AlbumPlaceholder(
    base: Color = MaterialTheme.colorScheme.surfaceContainer,
    ink: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.linearGradient(listOf(lerp(base, ink, 0.22f), base)))
        val radius = size.minDimension * 0.34f
        drawCircle(lerp(base, ink, 0.28f), radius)
        for (groove in listOf(0.86f, 0.72f, 0.58f)) {
            drawCircle(ink.copy(alpha = 0.36f), radius * groove, style = Stroke(radius * 0.018f))
        }
        drawCircle(ink, radius * 0.29f)
        drawCircle(base, radius * 0.09f)
    }
}
