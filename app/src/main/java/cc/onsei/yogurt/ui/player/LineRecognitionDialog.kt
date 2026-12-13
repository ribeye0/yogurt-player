package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.translation.*
import cc.onsei.yogurt.ui.downloads.modelLabel
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

internal class LineRecognition(val engine: OfflineTranslation, val track: Track, val task: SubtitleTask) {
    val title = if (task == SubtitleTask.JAPANESE) R.string.line_recognize else R.string.line_translate
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LineRecognitionDialog(
    cues: List<Cue>, index: Int, editor: ScriptEditor, request: LineRecognition, close: () -> Unit,
) {
    val line = cues[index]
    val task = request.task
    val engine = request.engine
    val installed = task.models.filter { engine.modelFor(it).state.collectAsState().value.ready }
    val preferred by engine.japaneseModel.collectAsState()
    val default = preferred.takeIf { it in installed } ?: installed.firstOrNull()
    var choice by rememberSaveable { mutableStateOf(default) }
    val model = choice?.takeIf { it in installed } ?: default
    var padding by rememberSaveable { mutableIntStateOf(500) }
    val writer = rememberScriptWriter()
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var outcome by remember(model, padding) { mutableStateOf<LineResult?>(null) }
    val candidate = (outcome as? LineResult.Candidate)?.text
    val configurable = !running && !writer.saving
    val scroll = rememberScrollState()
    LaunchedEffect(outcome) {
        if (outcome != null) scroll.animateScrollTo(scroll.maxValue)
    }

    AlertDialog(
        onDismissRequest = { if (!writer.saving) close() },
        title = { Text(stringResource(request.title)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.line_current) + "  ·  " +
                    formatTime((line.startSeconds * 1000).roundToLong()) + " – " +
                    formatTime((line.endSeconds * 1000).roundToLong()),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(line.text, style = MaterialTheme.typography.bodyLarge)
                editor.repeater?.let { LinePreview(editor.trackId, line, it) }
                HorizontalDivider()
                if (model == null) {
                    Text(stringResource(R.string.line_missing_model))
                } else {
                    if (task == SubtitleTask.JAPANESE) {
                        Text(stringResource(R.string.line_model), style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (spec in installed) {
                                FilterChip(selected = spec == model, enabled = configurable,
                                    onClick = { choice = spec }, label = { Text(modelLabel(spec)) })
                            }
                        }
                    } else {
                        Text(stringResource(R.string.translation_model_help), style = MaterialTheme.typography.labelLarge)
                    }
                    Text(stringResource(R.string.line_padding), style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (ms in listOf(0, 500, 1000)) {
                            FilterChip(selected = padding == ms, enabled = configurable,
                                onClick = { padding = ms }, label = { Text("$ms ms") })
                        }
                    }
                    when (outcome) {
                        null -> if (running) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(stringResource(R.string.line_running))
                        } else Text(stringResource(R.string.line_hint), style = MaterialTheme.typography.bodySmall)
                        is LineResult.Candidate -> {
                            HorizontalDivider()
                            Text(stringResource(R.string.line_result), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary)
                            Text(candidate.orEmpty(), style = MaterialTheme.typography.bodyLarge)
                        }
                        LineResult.Unchanged -> Text(stringResource(R.string.line_same))
                        LineResult.NoSpeech -> Text(stringResource(R.string.line_no_speech))
                        LineResult.Busy -> Text(stringResource(R.string.line_busy))
                        LineResult.Failed -> Text(stringResource(R.string.line_failed), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            if (model != null && candidate != null) {
                Button(enabled = !writer.saving, onClick = {
                    writer.commit(editor, cues, mapOf(index to candidate), close)
                }) { Text(stringResource(R.string.line_apply)) }
            } else if (model != null) {
                Button(enabled = !running && outcome != LineResult.Unchanged, onClick = {
                    running = true
                    outcome = null
                    scope.launch {
                        try {
                            outcome = engine.recognizeLine(request.track, task, cues, index, model, padding)
                        } finally {
                            running = false
                        }
                    }
                }) { Text(stringResource(R.string.line_start)) }
            }
        },
        dismissButton = {
            TextButton(enabled = !writer.saving, onClick = close) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
