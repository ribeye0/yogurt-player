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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.R
import cc.onsei.yogurt.translation.OfflineTranslation
import cc.onsei.yogurt.translation.SubtitleSource
import cc.onsei.yogurt.translation.SubtitleModelSpec
import cc.onsei.yogurt.translation.canChangeJapaneseModel
import cc.onsei.yogurt.translation.TranslationModel
import cc.onsei.yogurt.translation.SubtitleTask
import cc.onsei.yogurt.translation.TranslationPhase
import cc.onsei.yogurt.translation.SubtitleStorageIssue
import cc.onsei.yogurt.translation.persistLibraryAccess
import cc.onsei.yogurt.translation.subtitleTree

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TranslationSheet(translation: OfflineTranslation, notifications: TranslationNotifications, track: Track, dismiss: () -> Unit) {
    val state by translation.state.collectAsState()
    val batch by translation.batch.state.collectAsState()
    val activeModel = subtitleModelFor(state.task, translation)
    val model = key(activeModel) { activeModel.state.collectAsState().value }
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
            Text(stringResource(R.string.translation_title), style = MaterialTheme.typography.titleLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(state.source == SubtitleSource.HIDDEN, { translation.selectSource(SubtitleSource.HIDDEN) },
                    { Text(stringResource(R.string.subtitle_hide)) })
                if (track.subtitleUri != null) FilterChip(state.source == SubtitleSource.SUPPLIED, { translation.select(false) },
                    { Text(stringResource(R.string.translation_supplied)) })
                for (task in SubtitleTask.entries) {
                    FilterChip(state.selected && state.task == task, { translation.selectTask(task) },
                        { Text(stringResource(if (task == SubtitleTask.JAPANESE) R.string.subtitle_japanese else R.string.subtitle_chinese)) })
                }
            }
            if (state.selected && state.task == SubtitleTask.JAPANESE) {
                JapaneseModelPicker(translation)
                if (state.phase == TranslationPhase.COMPLETE) Text(stringResource(R.string.asr_regenerate_hint))
            }
            if (state.canDelete && !batch.covers(track, state.task)) {
                TextButton(onClick = { confirmDelete = true }) { Text(deleteLabel, color = MaterialTheme.colorScheme.error) }
            }
            if (state.storageIssue != null && (state.selected || state.canDelete)) {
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
            if (!state.selected && !state.running && state.phase != TranslationPhase.DELETE_FAILED &&
                state.phase != TranslationPhase.DELETING) return@Column
            if (state.phase == TranslationPhase.DELETE_FAILED) {
                Text(stringResource(R.string.delete_subtitles_error), color = MaterialTheme.colorScheme.error)
            }
            if (state.phase == TranslationPhase.DELETING) {
                Text(stringResource(R.string.deleting_subtitles))
            } else if (!model.ready && state.phase != TranslationPhase.COMPLETE) {
                SubtitleModelSetup(activeModel, translation::modelFor)
            } else {
                when (state.phase) {
                    TranslationPhase.PREPARING -> Text(stringResource(R.string.translation_preparing))
                    TranslationPhase.TRANSLATING -> {
                        if (state.total > 0) {
                            LinearProgressIndicator(progress = { state.completed.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.translation_progress, state.completed, state.total))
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
                if (state.phase != TranslationPhase.COMPLETE && !notificationsEnabled) {
                    TextButton(onClick = {
                        if (notifications.shouldRequestPermission()) requestNotifications()
                        else context.startActivity(notifications.settingsIntent())
                    }) { Text(stringResource(R.string.translation_enable_notification)) }
                }
                if (batch.running) Text(stringResource(R.string.batch_other_work, batch.workTitle))
                if (state.running) {
                    OutlinedButton(onClick = translation::stop) { Text(stringResource(R.string.translation_stop)) }
                } else if (state.phase != TranslationPhase.COMPLETE) {
                    Button(enabled = !batch.running, onClick = {
                        translation.generate()
                        if (notifications.shouldRequestPermission()) requestNotifications()
                    }) {
                        Text(stringResource(when {
                            state.completed > 0 -> R.string.translation_resume
                            state.task == SubtitleTask.JAPANESE -> R.string.asr_generate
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

@Composable
private fun modelLabel(spec: SubtitleModelSpec) = stringResource(when (spec) {
    SubtitleModelSpec.JA_760M -> R.string.asr_760m
    SubtitleModelSpec.JA_51M -> R.string.asr_51m
    SubtitleModelSpec.JA_51M_Q6_K -> R.string.asr_51m_q6_k
    SubtitleModelSpec.CHINESE -> R.string.subtitle_chinese
})

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleModelSetup(activeModel: TranslationModel, modelFor: (SubtitleModelSpec) -> TranslationModel) {
    val spec = activeModel.spec
    val model = key(spec) { activeModel.state.collectAsState().value }
    var pickerModel by rememberSaveable { mutableStateOf(spec.name) }
    var showUrl by rememberSaveable(spec) { mutableStateOf(false) }
    var url by rememberSaveable(spec) { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) modelFor(SubtitleModelSpec.valueOf(pickerModel)).import(uri)
    }

    Text(if (spec == SubtitleModelSpec.CHINESE) stringResource(R.string.translation_model_help)
        else stringResource(R.string.asr_model_help, modelLabel(spec)))
    val percent = model.percent
    if (percent != null) {
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.translation_installing, percent))
    } else {
        if (model.error) Text(stringResource(R.string.translation_model_error), color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { activeModel.download(spec.huggingFaceUrl) }) {
                Text(stringResource(R.string.translation_install_from, "Hugging Face"))
            }
            Button(onClick = { activeModel.download(spec.modelScopeUrl) }) {
                Text(stringResource(R.string.translation_install_from, "ModelScope"))
            }
        }
        TextButton(onClick = { pickerModel = spec.name; picker.launch(arrayOf("*/*")) }) {
            Text(stringResource(R.string.translation_import))
        }
        if (showUrl) {
            OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.translation_url)) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { activeModel.download(url) }, enabled = url.isNotBlank()) {
                Text(stringResource(R.string.translation_download))
            }
        } else {
            TextButton(onClick = { showUrl = true }) { Text(stringResource(R.string.translation_url)) }
        }
    }
}
