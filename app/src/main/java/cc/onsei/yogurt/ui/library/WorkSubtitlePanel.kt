package cc.onsei.yogurt.ui.library

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.ui.settings.messageId
import cc.onsei.yogurt.ui.settings.BackgroundRestrictionHint
import cc.onsei.yogurt.ui.player.JapaneseModelPicker
import cc.onsei.yogurt.ui.player.subtitleModelFor
import cc.onsei.yogurt.ui.downloads.SubtitleModelSetup
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.translation.BatchPhase
import cc.onsei.yogurt.translation.OfflineTranslation
import cc.onsei.yogurt.translation.SubtitleTask
import cc.onsei.yogurt.translation.TranslationPhase

@Composable
internal fun WorkSubtitlePanel(work: Work, files: List<AudioFileEntry>, engine: OfflineTranslation = YogurtApplication.instance.subtitles) {
    val batch = engine.batch
    val status by batch.state.collectAsState()
    val single by engine.state.collectAsState()
    val busy = single.running || single.phase == TranslationPhase.DELETING
    val own = status.workId == work.id
    val showStatus = own && (status.running || status.resumable || files.any { it.track.id in status.trackIds })
    var choosing by rememberSaveable(work.id) { mutableStateOf(false) }
    var task by rememberSaveable(work.id) { mutableStateOf(if (own) status.task else SubtitleTask.CHINESE) }
    val notifications = YogurtApplication.instance.subtitleNotifications
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (files.isNotEmpty() && status.ready && !status.running && !status.resumable) {
            OutlinedButton(onClick = { choosing = true }, enabled = !busy) {
                Icon(Icons.Default.Subtitles, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.batch_subtitles))
            }
            if (busy) Text(stringResource(R.string.batch_single_busy))
        }
        if (status.resumable) {
            BackgroundRestrictionHint()
            if (!own) Text(status.workTitle)
            if (status.needsModel && status.task == SubtitleTask.JAPANESE) JapaneseModelPicker(engine)
            val activeModel = subtitleModelFor(status.task, engine)
            val resumedModel = key(activeModel) { activeModel.state.collectAsState().value }
            if (status.needsModel && !resumedModel.ready) SubtitleModelSetup(activeModel, engine::modelFor)
            Row {
                TextButton(onClick = { batch.resume() }, enabled = !busy && (!status.needsModel || resumedModel.ready)) {
                    Text(stringResource(R.string.batch_resume))
                }
                TextButton(onClick = { batch.discard() }) { Text(stringResource(R.string.batch_discard)) }
            }
        }
        if (showStatus) {
            val language = stringResource(if (status.task == SubtitleTask.JAPANESE) R.string.subtitle_japanese else R.string.subtitle_chinese)
            when (status.phase) {
                BatchPhase.RUNNING -> {
                    Text(pluralStringResource(R.plurals.batch_progress, status.total, language, status.processed, status.total, status.currentTitle))
                    LinearProgressIndicator(progress = { status.processed.toFloat() / status.total }, modifier = Modifier.fillMaxWidth())
                    if (status.windowsTotal > 0) Text(pluralStringResource(R.plurals.translation_progress, status.windowsTotal, status.windowsDone, status.windowsTotal))
                    TextButton(onClick = batch::pause) { Text(stringResource(R.string.translation_stop)) }
                }
                BatchPhase.PAUSED -> Text(pluralStringResource(R.plurals.batch_paused, status.total, language, status.processed, status.total))
                BatchPhase.FINISHED -> Text(pluralStringResource(R.plurals.batch_finished, status.total, language,
                    status.processed - status.failures.size, status.total))
                BatchPhase.START_FAILED -> if (status.interruption == null) Text(stringResource(R.string.batch_start_error))
                BatchPhase.IDLE -> Unit
            }
            status.interruption?.let { Text(stringResource(it.messageId())) }
            if (status.failures.isNotEmpty()) Text(stringResource(R.string.batch_failures, status.failures.joinToString("、")))
            if (status.exportPending.isNotEmpty()) Text(stringResource(R.string.batch_export_pending, status.exportPending.joinToString("、")))
        } else if (status.running) Text(stringResource(R.string.batch_other_work, status.workTitle))
    }
    if (choosing) {
        val choices = rememberSaveableStateHolder()
        choices.SaveableStateProvider(task.name) {
            BatchTrackPicker(files, task, engine, canStart = !busy && !status.running,
                changeTask = { task = it }, dismiss = { choosing = false }, start = { selected ->
                    choosing = false
                    batch.start(work, selected, task)
                    if (notifications.shouldRequestPermission()) {
                        notifications.markPermissionRequested()
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                })
        }
    }
}

@Composable
private fun BatchTrackPicker(
    files: List<AudioFileEntry>, task: SubtitleTask, engine: OfflineTranslation, canStart: Boolean,
    changeTask: (SubtitleTask) -> Unit, dismiss: () -> Unit, start: (List<Track>) -> Unit,
) {
    val ordered = remember(files) { files.map { it.track } }
    // Playback position updates do not invalidate subtitle availability.
    val identities = ordered.map { it.id to it.fileUri }
    var complete by remember(identities, task) { mutableStateOf<Set<Long>?>(null) }
    LaunchedEffect(identities, task) { complete = engine.completedTracks(ordered, task) }
    val finished = complete
    var exclusions by rememberSaveable { mutableStateOf(longArrayOf()) }
    val omitted = remember(exclusions) { exclusions.toSet() }
    val eligible = if (finished == null) emptyList() else ordered.filter { it.id !in finished }
    val selected = eligible.filter { it.id !in omitted }
    val activeModel = subtitleModelFor(task, engine)
    val model = key(activeModel) { activeModel.state.collectAsState().value }
    val allState = when {
        selected.size == eligible.size && ordered.isNotEmpty() -> ToggleableState.On
        selected.isEmpty() -> ToggleableState.Off
        else -> ToggleableState.Indeterminate
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.batch_subtitles)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth()) {
                item {
                    BackgroundRestrictionHint()
                    for (option in SubtitleTask.entries) {
                        FilterChip(selected = task == option, onClick = { changeTask(option) }, label = {
                            Text(stringResource(if (option == SubtitleTask.JAPANESE) R.string.batch_japanese else R.string.batch_chinese))
                        })
                    }
                    if (task == SubtitleTask.JAPANESE) JapaneseModelPicker(engine)
                    if (!model.ready) SubtitleModelSetup(activeModel, engine::modelFor)
                }
                if (finished == null) {
                    item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
                } else {
                    item {
                        Row(Modifier.fillMaxWidth().triStateToggleable(state = allState, enabled = eligible.isNotEmpty(),
                            role = Role.Checkbox, onClick = {
                                exclusions = if (allState == ToggleableState.On) eligible.map { it.id }.toLongArray() else longArrayOf()
                            }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            TriStateCheckbox(allState, onClick = null, enabled = eligible.isNotEmpty())
                            Spacer(Modifier.width(12.dp))
                            Text(stringResource(R.string.batch_select_all), Modifier.weight(1f))
                            Text(stringResource(R.string.batch_selected, selected.size), style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                    items(files, key = { it.track.id }) { file ->
                        val track = file.track
                        val done = track.id in finished
                        val checked = done || track.id !in omitted
                        val textColor = MaterialTheme.colorScheme.onSurface
                        Row(Modifier.fillMaxWidth().toggleable(value = checked, enabled = !done, role = Role.Checkbox,
                            onValueChange = { check ->
                                exclusions = (if (check) omitted - track.id else omitted + track.id).toLongArray()
                            }).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, onCheckedChange = null, enabled = !done)
                            Spacer(Modifier.width(12.dp))
                            Text(file.name, Modifier.weight(1f), color = if (done) textColor.copy(alpha = 0.38f) else textColor)
                            if (done) Text(stringResource(R.string.batch_track_complete), Modifier.padding(start = 8.dp),
                                color = textColor.copy(alpha = 0.38f), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = model.ready && canStart && selected.isNotEmpty(), onClick = { start(selected) }) {
                Text(stringResource(R.string.batch_start))
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } })
}
