package cc.onsei.yogurt.ui.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Scale
import coil.size.Size
import coil.transform.Transformation

@Composable
internal fun PlayerBackdrop(coverUri: String?, ambient: Boolean) {
    // This overlay sits above the library. Every frame needs an opaque base, including
    // while changing covers, after a failed image request, and with ambient glow disabled.
    Box(Modifier.fillMaxSize().background(Color(0xFF16171D))) {
        if (ambient) {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(
                listOf(Color(0xFF515771), Color(0xFF363749), Color(0xFF23252F))
            )))
            if (!coverUri.isNullOrBlank()) {
                val context = LocalContext.current
                val request = remember(context, coverUri) {
                    ImageRequest.Builder(context).data(coverUri).size(96, 96).scale(Scale.FIT)
                        .allowHardware(false).transformations(BlurredCover).build()
                }
                AsyncImage(model = request, contentDescription = null, modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                listOf(Color.Black.copy(alpha = 0.64f), Color.Black.copy(alpha = 0.62f), Color.Black.copy(alpha = 0.82f))
            )))
        }
    }
}

// Coil runs this once per cached thumbnail. The player can scale the result on any
// supported Android version without allocating a full-screen blur layer.
private object BlurredCover : Transformation {
    override val cacheKey = "yogurt.player.blurred-cover.v1"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val side = 32
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val crop = minOf(input.width, input.height)
        val x = (input.width - crop) / 2
        val y = (input.height - crop) / 2
        Canvas(bitmap).apply {
            drawColor(0xFF363749.toInt())
            drawBitmap(input, Rect(x, y, x + crop, y + crop), Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        val pixels = IntArray(side * side)
        bitmap.getPixels(pixels, 0, side, 0, 0, side, side)
        val kernel = intArrayOf(1, 4, 6, 4, 1)
        val blurred = IntArray(pixels.size) { index ->
            var red = 0
            var green = 0
            var blue = 0
            for (dy in -2..2) {
                val row = (index / side + dy).coerceIn(0, side - 1) * side
                for (dx in -2..2) {
                    val pixel = pixels[row + (index % side + dx).coerceIn(0, side - 1)]
                    val weight = kernel[dx + 2] * kernel[dy + 2]
                    red += android.graphics.Color.red(pixel) * weight
                    green += android.graphics.Color.green(pixel) * weight
                    blue += android.graphics.Color.blue(pixel) * weight
                }
            }
            android.graphics.Color.rgb(red / 256, green / 256, blue / 256)
        }
        bitmap.setPixels(blurred, 0, side, 0, 0, side, side)
        return bitmap
    }
}
