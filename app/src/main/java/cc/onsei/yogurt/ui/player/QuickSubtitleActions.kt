package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.translation.*
import cc.onsei.yogurt.ui.downloads.modelLabel
import cc.onsei.yogurt.ui.downloads.rememberDownloadNotificationRequest

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickSubtitleActions(engine: OfflineTranslation, work: Work, track: Track, showProgress: (SubtitleTask) -> Unit) {
    var confirm by rememberSaveable(track.fileUri) { mutableStateOf<SubtitleTask?>(null) }
    val requestNotifications = rememberDownloadNotificationRequest()
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (task in listOf(SubtitleTask.JAPANESE, SubtitleTask.CHINESE)) {
            Button(onClick = {
                if (engine.modelFor(task).state.value.ready) {
                    engine.requestSubtitles(work, track, task, null)
                    showProgress(task)
                    requestNotifications()
                } else confirm = task
            }) { Text(stringResource(if (task == SubtitleTask.JAPANESE) R.string.asr_generate else R.string.translation_generate)) }
        }
    }
    confirm?.let { task ->
        val spec = subtitleModelFor(task, engine).spec
        var mirror by rememberSaveable(task) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { confirm = null }, title = { Text(stringResource(R.string.quick_download)) },
            text = { Column {
                Text(stringResource(R.string.quick_model, modelLabel(spec), spec.bytes / 1048576.0, track.title))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!mirror, { mirror = false }, { Text("Hugging Face") })
                    FilterChip(mirror, { mirror = true }, { Text("ModelScope") })
                }
            } },
            confirmButton = { TextButton({
                confirm = null
                engine.requestSubtitles(work, track, task, if (mirror) spec.modelScopeUrl else spec.huggingFaceUrl)
                requestNotifications()
            }) { Text(stringResource(R.string.translation_download)) } },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}
