package cc.onsei.yogurt.ui.player

import android.Manifest
import android.net.Uri
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import cc.onsei.yogurt.translation.TranslationNotifications
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.translation.SubtitleModelSpec
import cc.onsei.yogurt.R
import cc.onsei.yogurt.ui.settings.messageId
import cc.onsei.yogurt.ui.settings.BackgroundRestrictionHint
import cc.onsei.yogurt.translation.OfflineTranslation
import androidx.compose.runtime.saveable.rememberSaveable
import cc.onsei.yogurt.translation.SavedSubtitleProgress
import cc.onsei.yogurt.translation.SubtitleSource
import cc.onsei.yogurt.translation.canChangeJapaneseModel
import cc.onsei.yogurt.translation.TranslationModel
import cc.onsei.yogurt.ui.downloads.SubtitleModelSetup
import cc.onsei.yogurt.ui.downloads.modelLabel
import cc.onsei.yogurt.translation.SubtitleTask
import cc.onsei.yogurt.translation.TranslationPhase
import cc.onsei.yogurt.translation.SubtitleStorageIssue
import cc.onsei.yogurt.translation.persistLibraryAccess
import cc.onsei.yogurt.translation.subtitleTree

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TranslationSheet(translation: OfflineTranslation, notifications: TranslationNotifications, track: Track,
    pickSubtitle: (Track) -> Unit = rememberManualSubtitlePicker(translation),
    toggleDesktopSubtitles: (Boolean) -> Unit = rememberDesktopSubtitleToggle(), previewCue: String? = null, work: Work? = null, dismiss: () -> Unit) {
    val state by translation.state.collectAsState()
    val batch by translation.batch.state.collectAsState()
    var setupTask by rememberSaveable(track.id, track.fileUri) {
        mutableStateOf(state.task.takeIf { state.running || state.phase == TranslationPhase.ERROR })
    }
    val otherTask = SubtitleTask.entries.single { it != state.task }
    val batchGeneratingOther = batch.covers(track, otherTask) && batch.currentTitle == track.title
    val otherProgress = key(track.id, track.fileUri, otherTask) {
        produceState<SavedSubtitleProgress?>(null, batchGeneratingOther,
            batchGeneratingOther && batch.windowsDone > 0) {
            value = translation.savedProgress(track, otherTask)
        }.value
    }
    val busy = state.running || state.phase == TranslationPhase.DELETING
    val context = LocalContext.current
    var notificationsEnabled by remember(notifications) { mutableStateOf(notifications.enabled()) }
    fun refreshNotifications() {
        notificationsEnabled = notifications.enabled()
        if (notificationsEnabled && translation.state.value.running) notifications.update(translation.state.value)
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshNotifications()
    }
    fun requestNotifications() {
        notifications.markPermissionRequested()
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    LifecycleResumeEffect(notifications) {
        refreshNotifications()
        onPauseOrDispose { }
    }
    val tree = remember(track.fileUri) { subtitleTree(Uri.parse(track.fileUri)) }
    var wrongFolder by remember(track.fileUri) { mutableStateOf(false) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { chosen ->
        if (chosen != null) {
            wrongFolder = chosen != tree
            if (!wrongFolder) {
                try { persistLibraryAccess(context, chosen) } catch (_: SecurityException) { }
                translation.retrySubtitleFolder()
            }
        }
    }
    val deleteTask = state.task
    val deleteLabel = stringResource(if (deleteTask == SubtitleTask.CHINESE) R.string.delete_chinese_subtitles else R.string.delete_japanese_subtitles)
    var confirmDelete by remember(track.id, track.fileUri, state.task) { mutableStateOf(false) }
    if (confirmDelete && state.canDelete && !batch.covers(track, state.task)) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(deleteLabel) },
            text = { Text(stringResource(R.string.delete_subtitles_message, track.title)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    translation.deleteGenerated(track, deleteTask)
                }) { Text(stringResource(R.string.delete_subtitles_confirm), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding()
            .padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var showAppearance by rememberSaveable { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.translation_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                val label = stringResource(R.string.subtitle_reading_style)
                TextButton(onClick = { showAppearance = true }, modifier = Modifier.semantics { contentDescription = label }) {
                    Text("Aa")
                }
            }
            if (showAppearance) SubtitleAppearanceDialog(previewCue) { showAppearance = false }
            val quickActions = work != null && setupTask == null && track.subtitleUri == null && state.manual == null &&
                !busy && !state.canDelete && otherProgress == SavedSubtitleProgress.NONE && !batch.running && !batch.resumable && batch.ready
            if (quickActions || setupTask != null || track.id in batch.trackIds && (batch.running || batch.resumable)) {
                BackgroundRestrictionHint()
            }
            if (quickActions) {
                QuickSubtitleActions(translation, work, track) { setupTask = it }
            }
            Text(stringResource(R.string.subtitle_source), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.source == SubtitleSource.HIDDEN, { translation.selectSource(SubtitleSource.HIDDEN) },
                    { Text(stringResource(R.string.subtitle_hide)) })
                if (track.subtitleUri != null) FilterChip(state.source == SubtitleSource.SUPPLIED, { translation.select(false) },
                    { Text(stringResource(R.string.translation_supplied)) })
                if (state.manual != null) FilterChip(state.source == SubtitleSource.MANUAL,
                    { translation.selectSource(SubtitleSource.MANUAL) }, { Text(stringResource(R.string.manual_subtitle)) })
                for (task in SubtitleTask.entries) {
                    val available = if (task == state.task) state.canDelete || state.selected
                        else otherProgress == SavedSubtitleProgress.COMPLETE || otherProgress == SavedSubtitleProgress.PARTIAL
                    if (!available) continue
                    FilterChip(selected = state.selected && state.task == task,
                        enabled = !busy || (state.running && task == state.task),
                        onClick = {
                            translation.selectTask(task)
                            if (setupTask != null) setupTask = task
                        },
                        label = { Text(stringResource(if (task == SubtitleTask.JAPANESE)
                            R.string.subtitle_japanese else R.string.subtitle_chinese)) })
                }
            }
            if (state.source == SubtitleSource.MANUAL) {
                if (state.manualReadFailed) Text(stringResource(R.string.subtitle_read_error))
                state.manual?.let { manual ->
                    if (manual.name.isNotBlank()) Text(manual.name, style = MaterialTheme.typography.bodySmall)
                    val offset = manual.offsetMs
                    Text(stringResource(R.string.manual_timing, offset / 1000.0))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton({ translation.setManualOffset(offset - 100) }) { Text(stringResource(R.string.cue_earlier)) }
                        TextButton({ translation.setManualOffset(offset + 100) }) { Text(stringResource(R.string.cue_later)) }
                        TextButton({ translation.setManualOffset(0) }, enabled = offset != 0) { Text(stringResource(R.string.cue_reset)) }
                    }
                    previewCue?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            OutlinedButton(onClick = { pickSubtitle(track) }) { Text(stringResource(R.string.load_subtitle_file)) }
            DesktopSubtitleOption(toggleDesktopSubtitles)
            HorizontalDivider()
            Text(stringResource(R.string.subtitle_generation), style = MaterialTheme.typography.titleSmall)
            if (batch.covers(track, state.task)) {
                Text(if (batch.windowsTotal > 0) {
                    pluralStringResource(R.plurals.translation_progress, batch.windowsTotal, batch.windowsDone, batch.windowsTotal)
                } else stringResource(R.string.translation_generating))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (batch.resumable && track.id in batch.trackIds && batch.workId == track.workId) {
                batch.interruption?.let { Text(stringResource(it.messageId())) }
                val spec = batch.waitingModel?.let { SubtitleModelSpec.valueOf(it) }
                if (spec != null) {
                    Text(stringResource(R.string.subtitle_after_download))
                    SubtitleModelSetup(translation.modelFor(spec), translation::modelFor)
                }
                if (spec == null || translation.modelFor(spec).state.collectAsState().value.ready) {
                    TextButton(onClick = { translation.batch.resume() }) { Text(stringResource(R.string.translation_resume)) }
                }
                TextButton(onClick = { translation.batch.discard() }) { Text(stringResource(android.R.string.cancel)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (task in SubtitleTask.entries) {
                    FilterChip(selected = setupTask == task, enabled = !busy || task == state.task,
                        onClick = { setupTask = if (setupTask == task) null else task },
                        label = { Text(stringResource(if (task == SubtitleTask.JAPANESE)
                            R.string.subtitle_setup_ja else R.string.subtitle_setup_zh)) })
                }
            }
            val task = setupTask ?: return@Column
            val current = task == state.task
            if (task == SubtitleTask.JAPANESE) JapaneseModelPicker(translation)
            if (!current && otherProgress == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                return@Column
            }
            if (!current && otherProgress == SavedSubtitleProgress.COMPLETE) {
                Text(stringResource(R.string.translation_timeline_done))
                OutlinedButton(onClick = { translation.selectTask(task) }, enabled = !busy) {
                    Text(stringResource(R.string.subtitle_use_saved))
                }
                return@Column
            }
            if (current && task == SubtitleTask.JAPANESE && state.phase == TranslationPhase.COMPLETE) {
                Text(stringResource(R.string.asr_regenerate_hint))
            }
            if (current && state.canDelete && !batch.covers(track, task)) {
                TextButton(onClick = { confirmDelete = true }) { Text(deleteLabel, color = MaterialTheme.colorScheme.error) }
            }
            if (current && state.storageIssue != null) {
                Text(stringResource(if (state.storageIssue == SubtitleStorageIssue.CONFLICT)
                    R.string.subtitle_file_conflict else R.string.subtitle_folder_unavailable))
                if (wrongFolder) Text(stringResource(R.string.subtitle_wrong_folder))
                if (tree != null && state.storageIssue == SubtitleStorageIssue.FOLDER) {
                    TextButton(onClick = { folderPicker.launch(tree) }) { Text(stringResource(R.string.subtitle_grant_folder)) }
                }
                if (!state.running) TextButton(onClick = translation::retrySubtitleFolder) {
                    Text(stringResource(R.string.subtitle_retry_folder))
                }
            }
            val activeModel = subtitleModelFor(task, translation)
            val model = key(activeModel) { activeModel.state.collectAsState().value }
            val phase = if (current) state.phase else TranslationPhase.IDLE
            if (phase == TranslationPhase.DELETE_FAILED) {
                Text(stringResource(R.string.delete_subtitles_error), color = MaterialTheme.colorScheme.error)
            }
            if (phase == TranslationPhase.DELETING) {
                Text(stringResource(R.string.deleting_subtitles))
            } else if (!model.ready && phase != TranslationPhase.COMPLETE) {
                SubtitleModelSetup(activeModel, translation::modelFor)
            } else {
                when (phase) {
                    TranslationPhase.PREPARING -> Text(stringResource(R.string.translation_preparing))
                    TranslationPhase.TRANSLATING -> {
                        if (state.total > 0) {
                            LinearProgressIndicator(progress = { state.completed.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                            Text(pluralStringResource(R.plurals.translation_progress, state.total, state.completed, state.total))
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.translation_generating))
                        }
                    }
                    TranslationPhase.COMPLETE -> {
                        if (state.cues.isEmpty()) Text(stringResource(R.string.translation_silent))
                        else if (state.storageIssue == null) Text(stringResource(R.string.translation_saved))
                    }
                    TranslationPhase.ERROR -> Text(stringResource(R.string.translation_error), color = MaterialTheme.colorScheme.error)
                    TranslationPhase.DELETING, TranslationPhase.DELETE_FAILED -> Unit
                    TranslationPhase.IDLE -> Text(stringResource(R.string.translation_ready))
                }
                if (phase != TranslationPhase.COMPLETE && !notificationsEnabled) {
                    TextButton(onClick = {
                        if (notifications.shouldRequestPermission()) requestNotifications()
                        else context.startActivity(notifications.settingsIntent())
                    }) { Text(stringResource(R.string.translation_enable_notification)) }
                }
                if ((batch.running || batch.resumable) && !batch.covers(track, task)) {
                    Text(stringResource(R.string.batch_other_work, batch.workTitle))
                }
                if (batch.covers(track, task)) {
                    OutlinedButton(onClick = translation.batch::pause) { Text(stringResource(R.string.translation_stop)) }
                } else if (current && state.running) {
                    OutlinedButton(onClick = translation::stop) { Text(stringResource(R.string.translation_stop)) }
                } else if (phase != TranslationPhase.COMPLETE) {
                    Button(enabled = work != null && batch.ready && !busy && !batch.running && !batch.resumable, onClick = {
                        work?.let { translation.requestSubtitles(it, track, task, null) }
                        if (notifications.shouldRequestPermission()) requestNotifications()
                    }) {
                        Text(stringResource(when {
                            (current && state.completed > 0) || (!current && otherProgress == SavedSubtitleProgress.PARTIAL) -> R.string.translation_resume
                            task == SubtitleTask.JAPANESE -> R.string.asr_generate
                            else -> R.string.translation_generate
                        }))
                    }
                }
            }

        }
    }
}

@Composable
internal fun TranslationStatusButton(onClick: () -> Unit, @androidx.annotation.StringRes label: Int) {
    TextButton(onClick = onClick) {
        Text(stringResource(label),
            color = androidx.compose.ui.graphics.Color.White)
    }
}

@Composable
internal fun subtitleModelFor(task: SubtitleTask, engine: OfflineTranslation): TranslationModel {
    val japanese by engine.japaneseModel.collectAsState()
    return engine.modelFor(if (task == SubtitleTask.JAPANESE) japanese else task.defaultModel)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JapaneseModelPicker(engine: OfflineTranslation) {
    val selected by engine.japaneseModel.collectAsState()
    val single by engine.state.collectAsState()
    val batch by engine.batch.state.collectAsState()
    Text(stringResource(R.string.asr_model_label), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (spec in SubtitleTask.JAPANESE.models) {
            FilterChip(selected = spec == selected, enabled = canChangeJapaneseModel(single, batch),
                onClick = { engine.selectJapaneseModel(spec) }, label = { Text(modelLabel(spec)) })
        }
    }
}
