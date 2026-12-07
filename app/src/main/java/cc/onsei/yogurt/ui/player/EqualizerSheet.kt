package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.playback.EqOutput
import cc.onsei.yogurt.playback.EqPreset
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun EqualizerSheet(onDismiss: () -> Unit) {
    val controls = YogurtApplication.instance.equalizer
    val settings by controls.settings.collectAsState()
    val output by controls.output.collectAsState()
    var draggingHz by remember { mutableStateOf<Int?>(null) }
    var presetAtDragStart by remember { mutableStateOf<EqPreset?>(null) }
    val previewGain: (Int, Float) -> Unit = { hz, millibels ->
        if (draggingHz == null) presetAtDragStart = settings?.preset
        draggingHz = hz
        controls.preview(hz, (millibels / 50).roundToInt() * 50)
    }
    val finishAdjustment = {
        controls.save()
        draggingHz = null
        presetAtDragStart = null
    }
    DisposableEffect(controls) { onDispose { if (draggingHz != null) controls.save() } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val value = settings ?: return@ModalBottomSheet
        val activeBands = (output as? EqOutput.Active)?.bands?.takeIf { value.enabled }
        BoxWithConstraints {
            val scroll = rememberScrollState()
            val pinCurve = maxHeight >= 420.dp && LocalDensity.current.fontScale <= 1.5f
            val scrolling = Modifier.verticalScroll(scroll)
            Column(Modifier.fillMaxWidth().then(if (pinCurve) Modifier else scrolling).padding(horizontal = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val title = stringResource(R.string.equalizer)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Switch(checked = value.enabled, onCheckedChange = controls::setEnabled,
                        modifier = Modifier.semantics { contentDescription = title })
                }
                EqualizerCurve(value, activeBands, draggingHz, previewGain, finishAdjustment)
                Column(Modifier.fillMaxWidth().then(if (pinCurve) Modifier.weight(1f, fill = false).then(scrolling) else Modifier)
                    .padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.eq_scope), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (preset in EqPreset.entries) {
                            val label = when (preset) {
                                EqPreset.FLAT -> R.string.eq_flat
                                EqPreset.SOFTEN_SIBILANCE -> R.string.eq_soften
                                EqPreset.REDUCE_RUMBLE -> R.string.eq_rumble
                                EqPreset.CUSTOM -> R.string.eq_custom
                            }
                            FilterChip(selected = value.preset == preset, onClick = { controls.select(preset) },
                                label = { Text(stringResource(label)) })
                        }
                    }
                    val hintPreset = presetAtDragStart ?: value.preset
                    if (hintPreset == EqPreset.SOFTEN_SIBILANCE || hintPreset == EqPreset.REDUCE_RUMBLE) {
                        Text(stringResource(R.string.eq_preset_hint), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (value.enabled) {
                        when (val state = output) {
                            EqOutput.Waiting -> Text(stringResource(R.string.eq_waiting))
                            EqOutput.Unavailable -> Text(stringResource(R.string.eq_unavailable))
                            is EqOutput.Active -> {
                                val bands = state.bands
                                val numbers = rememberEqNumberFormat()
                                for (hz in bands.hz) {
                                    val gain = bands.gain(value, hz)
                                    val frequency = numbers.frequency(hz)
                                    val gainLabel = numbers.gainLabel(gain)
                                    Column {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(frequency)
                                            Text(gainLabel)
                                        }
                                        Slider(value = gain / 100f, onValueChange = { raw ->
                                            previewGain(hz, raw * 100)
                                        }, onValueChangeFinished = finishAdjustment, valueRange = (bands.min / 100f)..(bands.max / 100f),
                                            modifier = Modifier.semantics { contentDescription = frequency; stateDescription = gainLabel })
                                    }
                                }
                            }
                        }
                    }
                    if ((value.enabled && output is EqOutput.Active) || value.preset == EqPreset.CUSTOM) {
                        TextButton(onClick = controls::resetCustom, enabled = value.preset == EqPreset.CUSTOM && value.custom.isNotEmpty()) { Text(stringResource(R.string.eq_reset)) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun PlaybackAdjustmentSheet(speed: Float, onSpeed: (Float) -> Unit, onEqualizer: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 20.dp)) {
            Text(stringResource(R.string.eq_playback_adjustments), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.eq_speed), modifier = Modifier.padding(top = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (option in listOf(0.75f, 1f, 1.25f, 1.5f, 2f)) {
                    FilterChip(selected = option == speed, onClick = { onSpeed(option) }, label = { Text("${option}×") })
                }
            }
            HorizontalDivider()
            TextButton(onClick = onEqualizer) { Text(stringResource(R.string.equalizer)) }
        }
    }
}
