package cc.onsei.yogurt.ui.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.ui.player.subtitleModelFor
import cc.onsei.yogurt.ui.settings.BackgroundCheckSheet
import cc.onsei.yogurt.ui.settings.messageId
import cc.onsei.yogurt.translation.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BatchJobCard(engine: OfflineTranslation, job: SubtitleBatchStatus, open: (String, Long?) -> Unit) {
    val model = subtitleModelFor(job.task, engine).state.collectAsState().value
    val single by engine.state.collectAsState()
    val language = stringResource(if (job.task == SubtitleTask.JAPANESE) R.string.subtitle_japanese else R.string.subtitle_chinese)
    var checkBackground by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    if (checkBackground) BackgroundCheckSheet(job.interruption) { checkBackground = false }
    var confirm by remember(job.workId, job.task) { mutableStateOf(false) }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text(stringResource(R.string.batch_discard)) },
        text = { Text(job.workTitle) }, confirmButton = { TextButton({ confirm = false; engine.batch.discard() }) { Text(stringResource(R.string.batch_discard)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(stringResource(android.R.string.cancel)) } })
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(job.workTitle, style = MaterialTheme.typography.titleMedium)
            Text(when {
                job.waitingModel != null -> stringResource(R.string.subtitle_after_download) + " · " + language + " · " + job.currentTitle
                job.running -> pluralStringResource(R.plurals.batch_progress, job.total, language, job.processed, job.total, job.currentTitle)
                job.phase == BatchPhase.FINISHED -> pluralStringResource(R.plurals.batch_finished, job.total, language, job.processed - job.failures.size, job.total)
                job.phase == BatchPhase.START_FAILED && job.interruption == null -> stringResource(R.string.batch_start_error)
                else -> pluralStringResource(R.plurals.batch_paused, job.total, language, job.processed, job.total)
            })
            job.interruption?.let { Text(stringResource(it.messageId())) }
            val showWindows = job.waitingModel == null && (job.running || job.phase == BatchPhase.PAUSED)
            if (job.waitingModel == null && (job.total > 1 || !showWindows)) {
                val count = if (job.phase == BatchPhase.FINISHED) job.processed - job.failures.size else job.processed
                JobProgress(count, job.total, running = false)
            }
            if (showWindows) {
                if (job.windowsTotal > 0) Text(pluralStringResource(R.plurals.translation_progress, job.windowsTotal, job.windowsDone, job.windowsTotal))
                JobProgress(job.windowsDone, job.windowsTotal, job.running)
            }
            if (job.failures.isNotEmpty()) Text(stringResource(R.string.batch_failures, job.failures.joinToString()))
            if (job.exportPending.isNotEmpty()) Text(stringResource(R.string.batch_export_pending, job.exportPending.joinToString()))
            FlowRow {
                if (job.running || job.resumable) {
                    TextButton({ checkBackground = true }) { Text(stringResource(R.string.bg_check)) }
                }
                TextButton({ open(job.workId, job.currentTrackId) }) { Text(stringResource(R.string.player_show_track_folder)) }
                if (job.running) TextButton(engine.batch::pause) { Text(stringResource(R.string.translation_stop)) }
                else {
                    if (job.resumable) TextButton({ engine.batch.resume() }, enabled = !single.running && (!job.needsModel || model.ready)) {
                        Text(stringResource(if (job.total == 1) R.string.translation_resume else R.string.batch_resume))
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

/** Keep the prompt above the mini player. No work names or audio titles on the library. */
@Composable
internal fun SubtitleRecoveryNotice(
    engine: OfflineTranslation, visible: Boolean, viewingJobs: Boolean, openJobs: () -> Unit,
) {
    val batch = engine.batch
    val pending by remember(batch) {
        batch.state.map { job -> job.takeIf { it.showRecovery && it.resumable } }.distinctUntilChanged()
    }.collectAsState(initial = null)
    val job = pending ?: return
    if (viewingJobs) {
        LaunchedEffect(job) { batch.dismissRecovery() }
        return
    }
    if (!visible) return
    val model by subtitleModelFor(job.task, engine).state.collectAsState()
    val canResume = !job.needsModel || model.ready
    Snackbar(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        action = {
            TextButton(onClick = {
                if (canResume) batch.resume() else openJobs()
            }) {
                Text(stringResource(if (canResume) R.string.translation_resume else R.string.subtitle_jobs),
                    color = MaterialTheme.colorScheme.inversePrimary)
            }
        },
        dismissAction = {
            IconButton(onClick = batch::dismissRecovery) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.bg_dismiss))
            }
        },
    ) {
        Text(stringResource(if (job.interruption == SubtitleInterruption.START_DENIED)
            R.string.bg_not_started else R.string.bg_interrupted))
    }
}
