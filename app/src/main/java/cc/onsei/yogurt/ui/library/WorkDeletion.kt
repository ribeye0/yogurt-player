package cc.onsei.yogurt.ui.library

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.coversDeletionParent
import cc.onsei.yogurt.data.repository.workPathForCopy

internal sealed interface WorkDeletion {
    data object StorageError : WorkDeletion
    data class Confirm(val works: List<Work>, val interrupted: Boolean = false, val paths: Map<String, String> = emptyMap()) : WorkDeletion
    data class Running(val index: Int, val total: Int, val title: String) : WorkDeletion
    data class Result(val deleted: Set<String>, val failures: List<Pair<Work, Int>>) : WorkDeletion
}

@Composable
internal fun WorkDeletionMenu(onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.delete_local_more)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.delete_local_action), color = MaterialTheme.colorScheme.error) },
                onClick = { open = false; onClick() })
        }
    }
}

@Composable
internal fun WorkDeletionDialog(state: WorkDeletion?, confirm: () -> Unit, retry: () -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    when (state) {
        null -> Unit
        WorkDeletion.StorageError -> AlertDialog(onDismissRequest = dismiss,
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } }, title = { Text(stringResource(R.string.delete_local_journal_error)) },
            confirmButton = { TextButton(onClick = retry) { Text(stringResource(R.string.delete_local_retry)) } })
        is WorkDeletion.Confirm -> {
            val player = YogurtApplication.instance.playbackManager.playerState
            val playing by remember(player) { player.map {
                if (it.isPlaying) it.currentWork?.id else null
            }.distinctUntilChanged() }.collectAsState(initial = player.value.run { if (isPlaying) currentWork?.id else null })
            val willStop = state.works.any { it.id == playing }
            AlertDialog(onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.delete_local_confirm, state.works.size)) },
                text = {
                    LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (state.interrupted) item { Text(stringResource(R.string.delete_local_interrupted)) }
                        item { Text(stringResource(R.string.delete_local_warning)) }
                        items(state.works, key = { it.id }) { work ->
                            Column {
                                Text(work.title, style = MaterialTheme.typography.titleSmall)
                                Text(state.paths[work.id] ?: work.localPath?.let { remember(it) { workPathForCopy(context, it) } }
                                    ?: stringResource(R.string.delete_local_unsafe), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = confirm) { Text(stringResource(if (willStop) R.string.delete_local_stop else R.string.delete_local_files), color = MaterialTheme.colorScheme.error) } },
                dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } })
        }
        is WorkDeletion.Running -> AlertDialog(onDismissRequest = {}, confirmButton = {},
            title = { Text(stringResource(R.string.delete_local_progress, state.index, state.total)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(progress = { (state.index - 1).toFloat() / state.total })
                Text(state.title)
            } })
        is WorkDeletion.Result -> AlertDialog(onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.delete_local_result, state.deleted.size, state.failures.size)) },
            text = if (state.failures.isEmpty()) null else ({
                LazyColumn(Modifier.heightIn(max = 400.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.failures) { (work, reason) ->
                        Column {
                            Text(work.title)
                            Text(stringResource(reason), style = MaterialTheme.typography.bodySmall)
                            work.localPath?.let { path ->
                                CopyWorkPathButton(path)
                                if (reason == R.string.delete_local_access) RestoreDeletionAccess(path)
                            }
                        }
                    }
                }
            }),
            dismissButton = if (state.failures.isEmpty()) null else ({
                TextButton(onClick = retry) { Text(stringResource(R.string.delete_local_retry)) }
            }),
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) } })
    }
}

@Composable
private fun RestoreDeletionAccess(location: String) {
    val context = LocalContext.current
    val source = Uri.parse(location)
    if (!DocumentsContract.isTreeUri(source)) return
    val original = DocumentsContract.buildTreeDocumentUri(source.authority, DocumentsContract.getTreeDocumentId(source))
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        if (picked != null) {
            val message = try {
                if (coversDeletionParent(context, picked, source) ||
                    (picked == original && cc.onsei.yogurt.data.repository.documentId(source) != DocumentsContract.getTreeDocumentId(source))) {
                    context.contentResolver.takePersistableUriPermission(picked,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    R.string.delete_local_access_restored
                } else R.string.delete_local_wrong_folder
            } catch (_: Exception) { R.string.delete_local_access }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }
    TextButton(onClick = { picker.launch(original) }) { Text(stringResource(R.string.delete_local_regrant)) }
}
