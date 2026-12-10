package cc.onsei.yogurt.ui.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.translation.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchJobCard(engine: OfflineTranslation, job: SubtitleBatchStatus, open: (String, Long?) -> Unit) {
    val model = cc.onsei.yogurt.ui.player.subtitleModelFor(job.task, engine).state.collectAsState().value
    val single by engine.state.collectAsState()
    val language = stringResource(if (job.task == SubtitleTask.JAPANESE) R.string.subtitle_japanese else R.string.subtitle_chinese)
    var confirm by remember(job.workId, job.task) { mutableStateOf(false) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(stringResource(R.string.batch_discard)) },
        text = { Text(job.workTitle) }, confirmButton = { TextButton({ confirm = false; engine.batch.discard() }) { Text(stringResource(R.string.batch_discard)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(android.R.string.cancel)) } })
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(job.workTitle, style = MaterialTheme.typography.titleMedium)
            Text(when {
                job.waitingModel != null -> stringResource(R.string.subtitle_after_download) + " · " + language + " · " + job.currentTitle
                job.running -> stringResource(R.string.batch_progress, language, job.processed, job.total, job.currentTitle)
                job.phase == BatchPhase.FINISHED -> stringResource(R.string.batch_finished, language, job.processed - job.failures.size, job.total)
                job.phase == BatchPhase.START_FAILED -> stringResource(R.string.batch_start_error)
                else -> stringResource(R.string.batch_paused, language, job.processed, job.total)
            })
            val showWindows = job.waitingModel == null && (job.running || job.phase == BatchPhase.PAUSED)
            if (job.waitingModel == null && (job.total > 1 || !showWindows)) {
                val count = if (job.phase == BatchPhase.FINISHED) job.processed - job.failures.size else job.processed
                JobProgress(count, job.total, running = false)
            }
            if (showWindows) {
                if (job.windowsTotal > 0) Text(stringResource(R.string.translation_progress, job.windowsDone, job.windowsTotal))
                JobProgress(job.windowsDone, job.windowsTotal, job.running)
            }
            if (job.failures.isNotEmpty()) Text(stringResource(R.string.batch_failures, job.failures.joinToString()))
            if (job.exportPending.isNotEmpty()) Text(stringResource(R.string.batch_export_pending, job.exportPending.joinToString()))
            FlowRow {
                TextButton({ open(job.workId, job.currentTrackId) }) { Text(stringResource(R.string.player_show_track_folder)) }
                if (job.running) TextButton(engine.batch::pause) { Text(stringResource(R.string.translation_stop)) }
                else {
                    if (job.resumable) TextButton({ engine.batch.resume() }, enabled = !single.running && (!job.needsModel || model.ready)) {
                        Text(stringResource(R.string.batch_resume))
                    }
                    TextButton({ if (job.resumable) confirm = true else engine.batch.discard() }) {
                        Text(stringResource(if (job.resumable) R.string.batch_discard else android.R.string.ok))
                    }
                }
            }
        }
    }
}

@Composable
private fun JobProgress(completed: Int, total: Int, running: Boolean) {
    val modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    if (total > 0) {
        LinearProgressIndicator(progress = { completed.coerceIn(0, total).toFloat() / total }, modifier = modifier)
    } else if (running) {
        LinearProgressIndicator(modifier = modifier)
    }
}
