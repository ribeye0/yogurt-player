package cc.onsei.yogurt.ui.library

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.onsei.yogurt.R
import cc.onsei.yogurt.update.AppUpdater
import cc.onsei.yogurt.update.UpdateRelease
import cc.onsei.yogurt.update.UpdateState
import cc.onsei.yogurt.update.highlights

@Composable
internal fun rememberUpdateBadge(updater: AppUpdater, visible: Boolean, busy: Boolean): (@Composable () -> Unit)? {
    var resumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(updater) {
        resumed = true
        onPauseOrDispose { resumed = false }
    }
    val enabled by updater.automaticChecks.collectAsStateWithLifecycle()
    val seen by updater.seenVersion.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    val active = resumed && visible && enabled
    LaunchedEffect(active) { if (active) updater.checkWhenDue() }

    val release = (state as? UpdateState.Available)?.release ?: return null
    var opened by rememberSaveable(release.version) { mutableStateOf(false) }
    if (opened && visible) {
        UpdateSheet(release,
            dismiss = { opened = false },
            download = {
                opened = false
                if (updater.state.value == UpdateState.Available(release)) updater.download()
            })
    }
    if (!active || seen == release.version) return null
    // Sample activity once per visit and version. Ending a gesture must not reveal a deferred badge.
    val deferred = remember(release.version) { busy }
    if (deferred) return null
    return {
        val label = stringResource(R.string.update_reminder, release.version)
        Box(
            Modifier.padding(start = 8.dp).heightIn(min = 28.dp).clickable {
                updater.acknowledge(release.version)
                opened = true
            },
            contentAlignment = Alignment.Center,
        ) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(release: UpdateRelease, dismiss: () -> Unit, download: () -> Unit) {
    val context = LocalContext.current
    val language = LocalConfiguration.current.locales[0].language
    val notes = remember(language, release.notes) { release.highlights(language) }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Yogurt ${release.version}", style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.update_available, Formatter.formatShortFileSize(context, release.size)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (notes.isNotBlank()) Text(notes, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.update_install_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Button(onClick = download, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.update_download_version, release.version))
            }
            TextButton(onClick = dismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.update_skip)) }
        }
    }
}
