package cc.onsei.yogurt.ui.downloads

import cc.onsei.yogurt.ui.library.SourceChangeDialog
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.R
import androidx.compose.ui.platform.LocalContext
import cc.onsei.yogurt.translation.ModelStatus
import cc.onsei.yogurt.translation.TranslationModel
import cc.onsei.yogurt.translation.ModelDownloadPhase
import cc.onsei.yogurt.translation.SubtitleModelSpec
import cc.onsei.yogurt.download.DownloadService
import cc.onsei.yogurt.download.DownloadStatus
import cc.onsei.yogurt.download.DownloadIssue
import cc.onsei.yogurt.download.DownloadTask

private sealed interface DownloadEntry {
    val key: String
    val addedAt: Long

    class Work(val task: DownloadTask) : DownloadEntry {
        override val key = task.workId
        override val addedAt = task.addedAt
    }

    class Model(val model: TranslationModel, val state: ModelStatus) : DownloadEntry {
        override val key = "model-${model.spec.name}"
        override val addedAt = model.downloadAddedAt
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(onShowDirectory: (String, Long?) -> Unit = { _, _ -> }) {
    val downloadManager = YogurtApplication.instance.downloadManager
    val startDownload = rememberStartDownload()
    val tasks by downloadManager.tasks.collectAsState()

    val subtitles = YogurtApplication.instance.subtitles
    val batch by subtitles.batch.state.collectAsState()
    val hasBatch = batch.workId.isNotBlank()
    val models = SubtitleModelSpec.entries.mapNotNull { spec ->
        val model = subtitles.modelFor(spec)
        val state by model.state.collectAsState()
        if (state.download == null) null else DownloadEntry.Model(model, state)
    }
    // Room restores works in insertion order. Reverse it for ties and pre-v22 records.
    val downloads = (tasks.asReversed().map { DownloadEntry.Work(it) } + models)
        .sortedByDescending { it.addedAt }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_downloads)) },
            )
        },
    ) { innerPadding ->
        if (downloads.isEmpty() && !hasBatch) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "📥",
                        style = MaterialTheme.typography.displayLarge,
                    )
                    Text(
                        text = stringResource(R.string.no_downloads),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text(
                        text = stringResource(R.string.no_downloads_message),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp, start = 32.dp, end = 32.dp),
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (hasBatch) item { Text(stringResource(R.string.subtitle_jobs), style = MaterialTheme.typography.titleMedium) }
                if (hasBatch) item { BatchJobCard(subtitles, batch, onShowDirectory) }
                items(downloads, key = { it.key }) { entry ->
                    when (entry) {
                        is DownloadEntry.Model -> ModelTransferCard(entry.model, entry.state)
                        is DownloadEntry.Work -> DownloadTaskCard(entry.task, startDownload)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    startDownload: (String, String?, String?) -> Unit,
) {
    val context = LocalContext.current
    val old = task.conflictingSource
    var confirming by remember(old) { mutableStateOf(false) }
    if (confirming && old != null) {
        SourceChangeDialog(task.workId, old, stringResource(R.string.downloaded_source),
            onKeep = { confirming = false },
            onReplace = { confirming = false; startDownload(task.workId, task.title, old) })
    }
    val detail = when (task.status) {
        DownloadStatus.Downloading -> "${(task.progress * 100).toInt()}% · ${task.speedText}"
        DownloadStatus.Unpacking -> stringResource(R.string.dl_notification_importing)
        DownloadStatus.Completed -> stringResource(R.string.dl_done)
        DownloadStatus.Failed -> if (task.conflictingSource != null) stringResource(R.string.source_change, task.workId)
            else stringResource(issueLabel(task.issue))
        DownloadStatus.Paused -> stringResource(if (task.issue == DownloadIssue.Wifi) R.string.dl_wifi else R.string.dl_restart)
        DownloadStatus.Queued -> stringResource(R.string.dl_waiting)
    }
    DownloadEntryCard(task.workId, task.title, task.status, task.progress, detail) {
        if (task.status == DownloadStatus.Downloading) {
            DownloadAction(Icons.Default.Pause, R.string.player_pause) { DownloadService.pause(context, task.workId) }
        } else if (task.status == DownloadStatus.Paused || task.status == DownloadStatus.Failed) {
            DownloadAction(Icons.Default.PlayArrow, R.string.dl_retry) {
                if (old == null) startDownload(task.workId, task.title, null) else confirming = true
            }
        }
        val closeLabel = if (task.status == DownloadStatus.Completed) R.string.remove_download_record else android.R.string.cancel
        DownloadAction(Icons.Default.Close, closeLabel) { DownloadService.cancel(context, task.workId) }
    }
}

@Composable
private fun ModelTransferCard(model: TranslationModel, state: ModelStatus) {
    val phase = state.download ?: return
    val status = when (phase) {
        ModelDownloadPhase.Queued -> DownloadStatus.Queued
        ModelDownloadPhase.Downloading -> DownloadStatus.Downloading
        ModelDownloadPhase.Verifying -> DownloadStatus.Unpacking
        ModelDownloadPhase.Paused -> DownloadStatus.Paused
        ModelDownloadPhase.Failed -> DownloadStatus.Failed
        ModelDownloadPhase.Installed -> DownloadStatus.Completed
    }
    val percent = if (phase == ModelDownloadPhase.Installed) 100 else state.percent ?: 0
    val detail = when {
        phase == ModelDownloadPhase.Installed -> stringResource(R.string.model_installed)
        state.wifiRequired -> "$percent% · ${stringResource(R.string.dl_wifi)}"
        phase == ModelDownloadPhase.Failed -> "$percent% · ${stringResource(R.string.translation_model_error)}"
        else -> "$percent%"
    }
    val requestNotifications = rememberDownloadNotificationRequest()
    DownloadEntryCard(
        label = stringResource(R.string.model_downloads),
        title = modelDescription(model.spec),
        status = status,
        progress = percent / 100f,
        detail = detail,
        badgeLabel = if (phase == ModelDownloadPhase.Verifying) stringResource(R.string.model_verifying) else null,
    ) {
        when (phase) {
            ModelDownloadPhase.Downloading, ModelDownloadPhase.Queued ->
                DownloadAction(Icons.Default.Pause, R.string.player_pause, model::pause)
            ModelDownloadPhase.Paused, ModelDownloadPhase.Failed -> {
                DownloadAction(Icons.Default.PlayArrow, R.string.model_resume) { model.resume(); requestNotifications() }
                DownloadAction(Icons.Default.Close, R.string.update_cancel, model::discard)
            }
            ModelDownloadPhase.Installed ->
                DownloadAction(Icons.Default.Close, R.string.remove_download_record, model::dismissCompletedDownload)
            ModelDownloadPhase.Verifying -> Unit
        }
    }
}

@Composable
private fun DownloadAction(icon: ImageVector, label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(icon, contentDescription = stringResource(label), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun DownloadEntryCard(
    label: String,
    title: String,
    status: DownloadStatus,
    progress: Float,
    detail: String,
    badgeLabel: String? = null,
    actions: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                StatusBadge(status, badgeLabel)
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Progress bar
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                color = if (status == DownloadStatus.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface,
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Speed & control row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = detail,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row { actions() }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: DownloadStatus, labelOverride: String?) {
    val (label, containerColor, contentColor) = when (status) {
        DownloadStatus.Downloading -> Triple(stringResource(R.string.dl_downloading), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        DownloadStatus.Unpacking -> Triple(stringResource(R.string.dl_unpacking), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
        DownloadStatus.Completed -> Triple(stringResource(R.string.dl_completed), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
        DownloadStatus.Paused -> Triple(stringResource(R.string.dl_paused), MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurfaceVariant)
        DownloadStatus.Queued -> Triple(stringResource(R.string.dl_queued), MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurfaceVariant)
        DownloadStatus.Failed -> Triple(stringResource(R.string.dl_failed), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
    }

    SuggestionChip(
        onClick = {},
        label = { Text(labelOverride ?: label, style = MaterialTheme.typography.labelSmall) },
        colors = SuggestionChipDefaults.suggestionChipColors(
            containerColor = containerColor,
            labelColor = contentColor,
        ),
        border = null,
        modifier = Modifier.height(24.dp)
    )
}

private fun issueLabel(issue: DownloadIssue?) = when (issue) {
    DownloadIssue.Background -> R.string.dl_notification_start_denied
    DownloadIssue.Wifi -> R.string.dl_wifi
    DownloadIssue.Login -> R.string.dl_login
    DownloadIssue.Redirect -> R.string.dl_redirect
    DownloadIssue.Split -> R.string.dl_split
    DownloadIssue.Archive -> R.string.dl_archive
    DownloadIssue.Storage -> R.string.dl_storage
    DownloadIssue.Conflict -> R.string.dl_conflict
    DownloadIssue.Import -> R.string.dl_import
    else -> R.string.dl_transfer
}
