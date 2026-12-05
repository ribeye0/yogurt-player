package cc.onsei.yogurt.ui.downloads

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.translation.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelDownloadsScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val engine = YogurtApplication.instance.subtitles
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.model_downloads)) }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.navigate_back)) }
        })
    }) { inset ->
        LazyColumn(Modifier.fillMaxSize().padding(inset), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(SubtitleTask.JAPANESE.models + SubtitleTask.CHINESE.models, key = { it.name }) {
                ModelDownloadCard(engine.modelFor(it), catalog = true)
            }
        }
    }
}

@Composable
internal fun ModelDownloadCard(model: TranslationModel, catalog: Boolean) {
    val status by model.state.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (catalog) {
                val engine = YogurtApplication.instance.subtitles
                SubtitleModelSetup(model, engine::modelFor)
                if (status.ready) RemoveModelButton(engine, model.spec, status.error)
            } else {
                Text(modelDescription(model.spec), style = MaterialTheme.typography.titleSmall)
                ModelTransferStatus(model, status)
            }
        }
    }
}

@Composable
private fun RemoveModelButton(engine: OfflineTranslation, spec: SubtitleModelSpec, failed: Boolean) {
    val single by engine.state.collectAsState()
    val batch by engine.batch.state.collectAsState()
    val japanese by engine.japaneseModel.collectAsState()
    val inUse = modelInUse(spec, single, batch, japanese)
    var confirming by rememberSaveable(spec) { mutableStateOf(false) }
    TextButton(onClick = { confirming = true }, enabled = !inUse,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
        Text(stringResource(if (inUse) R.string.model_in_use else R.string.model_remove))
    }
    if (failed) Text(stringResource(R.string.model_remove_failed), color = MaterialTheme.colorScheme.error)
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text(stringResource(R.string.model_remove)) },
        text = { Text(stringResource(R.string.model_remove_message, modelDescription(spec))) },
        confirmButton = {
            TextButton(enabled = !inUse, onClick = { confirming = false; engine.removeModel(spec) }) {
                Text(stringResource(R.string.delete_subtitles_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { confirming = false }) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
