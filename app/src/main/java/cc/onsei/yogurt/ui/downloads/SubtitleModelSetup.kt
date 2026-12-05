package cc.onsei.yogurt.ui.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.translation.*

@Composable
internal fun modelDescription(spec: SubtitleModelSpec): String = when (spec) {
    SubtitleModelSpec.CHINESE -> stringResource(R.string.translation_model_help)
    else -> stringResource(R.string.asr_model_help, modelLabel(spec))
}

@Composable
internal fun modelLabel(spec: SubtitleModelSpec) = stringResource(when (spec) {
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

    Text(modelDescription(spec))
    val requestNotifications = rememberDownloadNotificationRequest()
    fun download(address: String) {
        activeModel.download(address)
        if (activeModel.state.value.download == ModelDownloadPhase.Queued) requestNotifications()
    }
    val percent = model.percent
    if (model.removing) {
        Text(stringResource(R.string.model_removing))
    } else if (model.ready || model.download != null) {
        ModelTransferStatus(activeModel, model)
    } else if (percent != null) {
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.translation_installing, percent))
    } else {
        if (model.error) Text(stringResource(R.string.translation_model_error), color = MaterialTheme.colorScheme.error)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { download(spec.huggingFaceUrl) }) {
                Text(stringResource(R.string.translation_install_from, "Hugging Face"))
            }
            Button(onClick = { download(spec.modelScopeUrl) }) {
                Text(stringResource(R.string.translation_install_from, "ModelScope"))
            }
        }
        TextButton(onClick = { pickerModel = spec.name; picker.launch(arrayOf("*/*")) }) {
            Text(stringResource(R.string.translation_import))
        }
        if (showUrl) {
            OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.translation_url)) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { download(url) }, enabled = url.isNotBlank()) {
                Text(stringResource(R.string.translation_download))
            }
        } else {
            TextButton(onClick = { showUrl = true }) { Text(stringResource(R.string.translation_url)) }
        }
    }
}

@Composable
internal fun ModelTransferStatus(model: TranslationModel, state: ModelStatus) {
    val requestNotifications = rememberDownloadNotificationRequest()
    if (state.ready) {
        Text(stringResource(R.string.model_installed), color = MaterialTheme.colorScheme.primary)
        return
    }
    val percent = state.percent ?: return
    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    val label = when (state.download) {
        ModelDownloadPhase.Queued -> R.string.dl_queued
        ModelDownloadPhase.Downloading -> R.string.dl_downloading
        ModelDownloadPhase.Verifying -> R.string.model_verifying
        ModelDownloadPhase.Paused -> R.string.dl_paused
        ModelDownloadPhase.Failed -> R.string.dl_failed
        else -> return
    }
    Text("${stringResource(label)} · $percent%")
    when (state.download) {
        ModelDownloadPhase.Queued, ModelDownloadPhase.Downloading ->
            TextButton(onClick = model::pause) { Text(stringResource(R.string.player_pause)) }
        ModelDownloadPhase.Paused, ModelDownloadPhase.Failed -> {
            if (state.error) Text(stringResource(if (state.wifiRequired) R.string.dl_wifi else R.string.translation_model_error),
                color = MaterialTheme.colorScheme.error)
            Row {
                TextButton(onClick = { model.resume(); requestNotifications() }) { Text(stringResource(R.string.model_resume)) }
                TextButton(onClick = model::discard) { Text(stringResource(R.string.update_cancel)) }
            }
        }
        else -> Unit
    }
}
