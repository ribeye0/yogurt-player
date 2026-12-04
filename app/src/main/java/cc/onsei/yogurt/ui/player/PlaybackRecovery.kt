package cc.onsei.yogurt.ui.player

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.playback.PlaybackIssue
import cc.onsei.yogurt.playback.PlaybackManager
import cc.onsei.yogurt.translation.persistLibraryAccess
import cc.onsei.yogurt.translation.subtitleTree
import kotlinx.coroutines.launch

@Composable
internal fun PlaybackRecovery(track: Track, issue: PlaybackIssue, player: PlaybackManager) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var failed by remember(track.id, issue) { mutableStateOf(false) }
    var busy by remember(track.id) { mutableStateOf(false) }
    val tree = subtitleTree(Uri.parse(track.fileUri))
    fun rescan() {
        busy = true
        scope.launch {
            try { failed = !player.rescanAndRetry(track) } finally { busy = false }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            if (uri == tree) {
                try {
                    persistLibraryAccess(context, uri)
                    rescan()
                } catch (_: SecurityException) { failed = true }
            } else failed = true
        }
    }
    val needsGrant = issue == PlaybackIssue.ACCESS && tree != null
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            Text(stringResource(when {
                failed -> R.string.play_recovery_failed
                needsGrant -> R.string.play_access
                issue == PlaybackIssue.MISSING -> R.string.play_missing
                issue == PlaybackIssue.DECODER -> R.string.play_decoder
                else -> R.string.play_failed
            }), style = MaterialTheme.typography.bodyMedium)
            TextButton(enabled = !busy, onClick = {
                when {
                    needsGrant -> choose.launch(android.provider.DocumentsContract.buildDocumentUriUsingTree(
                        tree, android.provider.DocumentsContract.getTreeDocumentId(tree)))
                    issue == PlaybackIssue.MISSING -> rescan()
                    else -> player.togglePlayPause()
                }
            }) {
                Text(stringResource(when {
                    needsGrant -> R.string.play_regrant
                    issue == PlaybackIssue.MISSING -> R.string.play_rescan
                    else -> R.string.dl_retry
                }))
            }
        }
    }
}
