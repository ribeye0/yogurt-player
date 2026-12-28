package cc.onsei.yogurt.ui.dlsiteplay

import cc.onsei.yogurt.ui.downloads.rememberStartDownload
import cc.onsei.yogurt.ui.library.SourceChangeDialog
import android.annotation.SuppressLint
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.widget.FrameLayout
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.viewinterop.AndroidView
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.R
import cc.onsei.yogurt.download.DownloadStatus
import cc.onsei.yogurt.download.DownloadManager
import kotlinx.coroutines.launch

/**
 * DLsite Play integration screen.
 *
 * Retains playback and navigation on short tab switches. After a renderer exit,
 * let the user retry explicitly to avoid repeatedly loading a broken page.
 *
 * Displays rich work metadata in the top download bar including the DLsite RJ ID and archive file size.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DLsitePlayScreen(onExit: () -> Unit) {
    val web = YogurtApplication.instance.dlsiteWeb
    val losses by web.rendererLosses.collectAsState()
    var acknowledged by remember { mutableLongStateOf(losses) }
    val retry = { acknowledged = losses }
    val navigateBack = { web.handleBack(onAtHome = onExit) }
    BackHandler(onBack = navigateBack)

    val currentWorkId by web.currentWorkId.collectAsState()
    val currentTitle by web.currentTitle.collectAsState()
    val detectedSize by web.detectedSize.collectAsState()

    val downloadManager = YogurtApplication.instance.downloadManager
    val startDownload = rememberStartDownload()
    val downloadTasks by downloadManager.tasks.collectAsState()
    val currentTask = downloadTasks.find { it.workId == currentWorkId }

    var probedSizeBytes by remember { mutableStateOf<Long?>(null) }
    val stoppedMessage = stringResource(R.string.dlsite_stopped)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val status = currentTask?.status
    val canEnqueue = status == null || status == DownloadStatus.Failed || status == DownloadStatus.Paused

    var confirmSource by remember(currentWorkId, currentTask?.conflictingSource) { mutableStateOf(false) }
    val oldSource = currentTask?.conflictingSource
    if (confirmSource && currentTask != null && oldSource != null) {
        SourceChangeDialog(currentTask.workId, oldSource,
            stringResource(R.string.downloaded_source), onKeep = { confirmSource = false },
            onReplace = { confirmSource = false; startDownload(currentTask.workId, currentTask.title, oldSource) })
    }

    // Probe file size when currentWorkId changes
    LaunchedEffect(currentWorkId) {
        probedSizeBytes = null
        currentWorkId?.let { id ->
            val size = downloadManager.probeFileSize(id)
            probedSizeBytes = size
        }
    }

    // Determine effective file size string
    val effectiveFileSize = remember(currentTask, probedSizeBytes, detectedSize) {
        if (currentTask != null && currentTask.totalBytes > 0L) {
            DownloadManager.formatFileSize(currentTask.totalBytes)
        } else if (probedSizeBytes != null && probedSizeBytes!! > 0L) {
            DownloadManager.formatFileSize(probedSizeBytes!!)
        } else if (!detectedSize.isNullOrBlank()) {
            detectedSize
        } else {
            null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (currentWorkId != null) {
                        IconButton(onClick = navigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.navigate_back),
                            )
                        }
                    }
                },
                title = {
                    if (currentWorkId != null) {
                        FilledTonalButton(
                            enabled = canEnqueue,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                            onClick = {
                                currentWorkId?.let { id ->
                                    val title = (currentTitle ?: "")
                                        .replace(" - DLsite Play", "")
                                        .replace(" | DLsite Play", "")
                                        .trim()
                                        .takeIf { it.isNotBlank() && !it.contains("DLsite") }
                                    if (oldSource == null) startDownload(id, title, null) else confirmSource = true
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                Icons.Default.Download,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(verticalArrangement = Arrangement.Center) {
                                Text(
                                    text = stringResource(when (status) {
                                        DownloadStatus.Completed -> R.string.dl_work_done
                                        DownloadStatus.Failed, DownloadStatus.Paused -> R.string.dl_work_retry
                                        DownloadStatus.Queued, DownloadStatus.Downloading, DownloadStatus.Unpacking -> R.string.dl_work_active
                                        null -> R.string.dl_work_start
                                    }, currentWorkId.orEmpty()),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!effectiveFileSize.isNullOrBlank()) {
                                    Text(
                                        text = effectiveFileSize,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.nav_dlsite_play),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                },
                actions = {
                    // Abort / Stop button
                    IconButton(
                        onClick = {
                            web.stopAndReset()
                            scope.launch {
                                snackbarHostState.showSnackbar(stoppedMessage)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.StopCircle,
                            contentDescription = stringResource(R.string.dlsite_stop),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                    // Reload button
                    IconButton(onClick = { if (losses != acknowledged) retry() else web.reload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.dlsite_reload))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (losses != acknowledged) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.dlsite_page_closed))
                    FilledTonalButton(onClick = retry) { Text(stringResource(R.string.dl_retry)) }
                }
            } else key(losses) {
                AndroidView(
                    factory = { FrameLayout(it).also(web::attach) },
                    onRelease = web::detach,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
