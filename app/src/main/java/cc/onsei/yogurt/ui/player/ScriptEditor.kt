package cc.onsei.yogurt.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.playback.CueRepeater
import cc.onsei.yogurt.playback.PlaybackManager
import cc.onsei.yogurt.translation.SubtitleBatchStatus
import cc.onsei.yogurt.translation.SubtitleSource
import cc.onsei.yogurt.translation.TranslationStatus
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.MAX_CUE_CHARS
import cc.onsei.yogurt.subtitle.cleanCaption
import cc.onsei.yogurt.translation.ScriptSaveResult
import kotlin.math.roundToLong

internal class ScriptEditor(
    val trackId: Long,
    val generated: Boolean,
    val repeater: CueRepeater?,
    private val generating: Boolean = false,
    val recognition: LineRecognition? = null,
    val save: (List<Cue>, Map<Int, String>, (ScriptSaveResult) -> Unit) -> Unit,
) {
    fun canEdit(context: android.content.Context): Boolean {
        if (generating) Toast.makeText(context, R.string.script_pause_first, Toast.LENGTH_LONG).show()
        return !generating
    }
}

@Composable
internal fun rememberScriptEditor(
    track: Track, manager: PlaybackManager, repeater: CueRepeater, status: TranslationStatus, batch: SubtitleBatchStatus,
): ScriptEditor {
    val task = status.task
    val source = status.source
    val busy = status.selected && (status.running || batch.covers(track, task))
    return remember(track.id, track.fileUri, source, task, busy, manager) {
        val recognition = if (source == SubtitleSource.GENERATED) LineRecognition(manager.translation, track, task) else null
        ScriptEditor(track.id, recognition != null, repeater, busy, recognition) { cues, changes, done ->
            val now = manager.playerState.value.currentTrack
            val active = manager.translation.state.value
            if (now?.id != track.id || now.fileUri != track.fileUri || source != active.source ||
                (recognition != null && task != active.task)) {
                done(ScriptSaveResult.FAILED)
            } else manager.editScript(cues, changes, done)
        }
    }
}

/** A confirmed write belongs to the app. The dialog only observes its outcome. */
internal class ScriptWriter(private val context: android.content.Context) {
    var saving by mutableStateOf(false)
        private set

    fun commit(editor: ScriptEditor, cues: List<Cue>, changes: Map<Int, String>, success: () -> Unit) {
        if (saving) return
        saving = true
        editor.repeater?.stopPreview()
        editor.save(cues, changes) { result ->
            saving = false
            val message = when (result) {
                ScriptSaveResult.GENERATING -> R.string.script_pause_first
                ScriptSaveResult.LOCAL_ONLY -> R.string.script_local_only
                ScriptSaveResult.FAILED -> R.string.script_save_error
                ScriptSaveResult.SAVED -> R.string.script_saved
            }
            Toast.makeText(context, message, if (result == ScriptSaveResult.SAVED) Toast.LENGTH_SHORT else Toast.LENGTH_LONG).show()
            if (result == ScriptSaveResult.SAVED || result == ScriptSaveResult.LOCAL_ONLY) success()
        }
    }
}

@Composable
internal fun rememberScriptWriter(): ScriptWriter {
    val context = LocalContext.current
    return remember(context) { ScriptWriter(context) }
}

private enum class LineAction { MENU, EDIT, RESTORE, RECOGNIZE }

@Composable
internal fun ScriptLineActions(
    cues: List<Cue>, index: Int, editor: ScriptEditor?, onLoop: ((Cue) -> Unit)?, close: () -> Unit,
) {
    val context = LocalContext.current
    val line = cues[index]
    val writer = rememberScriptWriter()
    var mode by rememberSaveable { mutableStateOf(LineAction.MENU) }
    var text by rememberSaveable { mutableStateOf(line.text) }
    val recognition = editor?.recognition
    if (mode == LineAction.RECOGNIZE && recognition != null) {
        key(cues, index, recognition.task) {
            LineRecognitionDialog(cues, index, editor, recognition, close)
        }
        return
    }
    val original = line.originalText
    val editing = mode == LineAction.EDIT
    val restoring = mode == LineAction.RESTORE
    val title = when (mode) {
        LineAction.MENU, LineAction.RECOGNIZE -> R.string.script_actions
        LineAction.EDIT -> R.string.script_edit
        LineAction.RESTORE -> R.string.script_restore
    }
    AlertDialog(
        onDismissRequest = { if (!writer.saving) close() },
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(formatTime((line.startSeconds * 1000).roundToLong()) + " – " +
                    formatTime((line.endSeconds * 1000).roundToLong()), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)
                if (editing && editor != null) {
                    OutlinedTextField(text, { if (it.length <= MAX_CUE_CHARS) text = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 5, enabled = !writer.saving,
                        label = { Text(stringResource(R.string.script_text)) })
                    editor.repeater?.let { LinePreview(editor.trackId, line, it) }
                    Text(stringResource(if (editor.generated) R.string.script_generated_hint else R.string.script_private_hint),
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    Text(if (restoring) original.orEmpty() else line.text, maxLines = if (restoring) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                }
                if (mode == LineAction.MENU) {
                    HorizontalDivider()
                    if (onLoop != null) LineButton(Icons.Outlined.RepeatOne, R.string.loop_this_cue) {
                        close()
                        onLoop(line)
                    }
                    if (recognition != null) LineButton(Icons.Outlined.Refresh, recognition.title) {
                        if (editor.canEdit(context)) mode = LineAction.RECOGNIZE
                    }
                    if (editor != null) LineButton(Icons.Outlined.Edit, R.string.script_edit) {
                        if (editor.canEdit(context)) mode = LineAction.EDIT
                    }
                    LineButton(Icons.Outlined.ContentCopy, R.string.script_copy) {
                        val clip = ClipData.newPlainText("Yogurt", line.text)
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                        if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.script_copied, Toast.LENGTH_SHORT).show()
                        close()
                    }
                    if (editor != null && original != null) LineButton(Icons.Outlined.Restore, R.string.script_restore) {
                        if (editor.canEdit(context)) mode = LineAction.RESTORE
                    }
                }
            }
        },
        confirmButton = {
            if (mode != LineAction.MENU && editor != null) {
                val replacement = if (restoring) original.orEmpty() else cleanCaption(text)
                TextButton(enabled = !writer.saving && replacement.isNotBlank() && replacement != line.text &&
                    (restoring || replacement.length <= MAX_CUE_CHARS), onClick = {
                    writer.commit(editor, cues, mapOf(index to replacement), close)
                }) { Text(stringResource(if (restoring) R.string.script_restore else R.string.script_save)) }
            }
        },
        dismissButton = { TextButton(enabled = !writer.saving, onClick = close) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun LineButton(icon: ImageVector, label: Int, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Text(stringResource(label), modifier = Modifier.weight(1f))
    }
}

@Composable
internal fun LinePreview(trackId: Long, cue: Cue, repeater: CueRepeater) {
    val playing by repeater.previewing.collectAsState()
    var loop by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(repeater, trackId) { onDispose { repeater.stopPreview() } }
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        TextButton(onClick = {
            if (playing) repeater.stopPreview() else repeater.preview(trackId, cue, loop)
        }, modifier = Modifier.weight(1f)) {
            Icon(if (playing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow, null)
            Text(stringResource(if (playing) R.string.script_stop_preview else R.string.script_preview))
        }
        FilterChip(selected = loop, onClick = { loop = !loop }, enabled = !playing,
            label = { Text(stringResource(R.string.script_loop)) },
            leadingIcon = { Icon(Icons.Outlined.Repeat, null, modifier = Modifier.size(16.dp)) })
    }
}
