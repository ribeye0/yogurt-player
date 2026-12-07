package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.SubtitleAppearance
import cc.onsei.yogurt.data.repository.SubtitleTextSize
import kotlinx.coroutines.launch

internal fun TextStyle.withSubtitleSize(size: SubtitleTextSize) =
    copy(fontSize = fontSize * size.scale, lineHeight = lineHeight * size.scale)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleAppearanceDialog(cue: String?, dismiss: () -> Unit) {
    val prefs = YogurtApplication.instance.preferencesRepository
    val appearance by prefs.subtitleAppearance.collectAsState(initial = SubtitleAppearance())
    val scope = rememberCoroutineScope()
    var desktop by rememberSaveable { mutableStateOf(false) }
    val size = if (desktop) appearance.desktop else appearance.player
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.subtitle_reading_style)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!desktop, { desktop = false }, { Text(stringResource(R.string.player_and_transcript)) })
                    FilterChip(desktop, { desktop = true }, { Text(stringResource(R.string.desktop_subtitles)) })
                }
                val style = MaterialTheme.typography.bodyLarge.withSubtitleSize(size)
                Box(Modifier.fillMaxWidth().background(Color.DarkGray, RoundedCornerShape(12.dp)).padding(12.dp),
                    contentAlignment = Alignment.Center) {
                    Text(cue?.takeIf { it.isNotBlank() } ?: stringResource(R.string.subtitle_preview),
                        modifier = Modifier.background(Color.Black.copy(alpha = if (desktop)
                            0.8f * (1f - appearance.backgroundTransparency / 100f) else 0.4f),
                            RoundedCornerShape(12.dp)).padding(10.dp),
                        style = if (desktop) style.copy(fontSize = (18 * size.scale).sp) else style,
                        color = Color.White, textAlign = TextAlign.Center, maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Text(stringResource(R.string.subtitle_font_size))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (option in SubtitleTextSize.entries) {
                        val label = when (option) {
                            SubtitleTextSize.SMALL -> R.string.subtitle_size_small
                            SubtitleTextSize.STANDARD -> R.string.subtitle_size_standard
                            SubtitleTextSize.LARGE -> R.string.subtitle_size_large
                        }
                        FilterChip(size == option, { scope.launch { prefs.setSubtitleTextSize(option, desktop) } },
                            { Text(stringResource(label)) })
                    }
                }
                if (desktop) {
                    Text(stringResource(R.string.subtitle_background_transparency))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (percent in listOf(0, 50, 100)) {
                            FilterChip(appearance.backgroundTransparency == percent,
                                { scope.launch { prefs.setDesktopSubtitleTransparency(percent) } }, { Text("$percent%") })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) } },
    )
}
