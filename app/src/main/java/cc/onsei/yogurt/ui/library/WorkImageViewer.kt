package cc.onsei.yogurt.ui.library

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.WorkAttachment
import coil.compose.AsyncImage
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import coil.size.Precision
import coil.size.Scale
import kotlin.math.min

@Composable
internal fun WorkImageViewer(images: List<WorkAttachment>, initialPage: Int, onSelect: (String) -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val pager = rememberPagerState(initialPage = initialPage) { images.size }
        val current = images.getOrNull(pager.settledPage)
        LaunchedEffect(current?.path) { current?.let { onSelect(it.path) } }
        Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
            HorizontalPager(pager, modifier = Modifier.fillMaxSize(), key = { images[it].path }) { page ->
                key(images[page].uri) { ZoomableImage(images[page]) }
            }
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).background(Color.Black.copy(alpha = .65f)),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.navigate_back), tint = Color.White) }
                Text(current?.name.orEmpty(), Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${pager.currentPage + 1} / ${images.size}", Modifier.padding(horizontal = 12.dp), color = Color.White)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ZoomableImage(image: WorkAttachment) {
    val context = LocalContext.current
    var stamp by remember(context, image.uri) { mutableStateOf<Result<String?>?>(null) }
    LaunchedEffect(context, image.uri) {
        stamp = withContext(Dispatchers.IO) {
            try {
                Result.success(attachmentRevision(context, Uri.parse(image.uri)))
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: SecurityException) {
                Result.failure(e)
            } catch (e: IllegalArgumentException) {
                Result.failure(e)
            }
        }
    }
    if (stamp == null || stamp?.isFailure == true) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (stamp?.isFailure == true) Text(stringResource(R.string.cannot_show_image), color = Color.White)
            else CircularProgressIndicator()
        }
        return
    }
    val revision = stamp?.getOrNull()
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        var aspect by remember(image.uri) { mutableFloatStateOf(1f) }
        var scale by remember(image.uri) { mutableFloatStateOf(1f) }
        var offset by remember(image.uri, width, height) { mutableStateOf(Offset.Zero) }
        var failed by remember(image.uri) { mutableStateOf(false) }
        var requestedDetail by remember(image.uri) { mutableStateOf(false) }
        var previewSampled by remember(image.uri, width, height) { mutableStateOf(false) }
        val gestures = rememberTransformableState { zoom, pan, _ ->
            val next = (scale * zoom).coerceIn(1f, 5f)
            if (next > 1.25f) requestedDetail = true
            val boundX = ((min(width.toFloat(), height * aspect) * next - width) / 2).coerceAtLeast(0f)
            val boundY = ((min(height.toFloat(), width / aspect) * next - height) / 2).coerceAtLeast(0f)
            offset = Offset((offset.x * next / scale + pan.x).coerceIn(-boundX, boundX),
                (offset.y * next / scale + pan.y).coerceIn(-boundY, boundY))
            scale = next
        }
        // Decode for the screen first. Keep that bitmap visible while loading the zoom level.
        var detailFailed by remember(image.uri) { mutableStateOf(false) }
        var previewKey by remember(image.uri, width, height) { mutableStateOf<MemoryCache.Key?>(null) }
        val detail = requestedDetail && previewSampled && !detailFailed
        val model = remember(image.uri, revision, width, height, detail) {
            val multiplier = if (detail) 2 else 1
            ImageRequest.Builder(context).data(image.uri)
                .size((width * multiplier).coerceIn(1, 3072), (height * multiplier).coerceIn(1, 3072))
                .scale(Scale.FIT).precision(Precision.INEXACT)
                .setParameter("attachmentRevision", revision)
                .memoryCachePolicy(if (revision == null) CachePolicy.WRITE_ONLY else CachePolicy.ENABLED)
                .placeholderMemoryCacheKey(if (detail) previewKey else null).build()
        }
        Box(Modifier.fillMaxSize().transformable(state = gestures, canPan = { scale > 1f })) {
            AsyncImage(model, contentDescription = image.name, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale; scaleY = scale
                    translationX = offset.x; translationY = offset.y
                },
                onSuccess = {
                    failed = false
                    if (!detail) {
                        previewKey = it.result.memoryCacheKey
                        previewSampled = it.result.isSampled
                    }
                    val drawable = it.result.drawable
                    if (drawable.intrinsicHeight > 0 && drawable.intrinsicWidth > 0)
                        aspect = drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight
                },
                onError = {
                    if (detail) detailFailed = true else failed = true
                })
        }
        if (failed) Text(stringResource(R.string.cannot_show_image), color = Color.White)
    }
}
