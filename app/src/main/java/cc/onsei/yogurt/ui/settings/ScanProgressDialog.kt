package cc.onsei.yogurt.ui.settings

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.ScanReviewItem
import cc.onsei.yogurt.data.repository.folderLabel

@Composable
internal fun ScanProgressDialog(model: DirectorySettingsModel) {
    val progress by model.progress.collectAsState()
    val context = LocalContext.current
    val review = model.review
    val selected = remember(review) { mutableStateMapOf<ScanReviewItem, Boolean>() }
    var reviewing by remember(review) { mutableStateOf(false) }
    AlertDialog(onDismissRequest = { model.dialogOpen = false },
        title = { Text(stringResource(R.string.library_rescan)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (model.scanning) {
                    val current = progress
                    if (current == null) {
                        Text(stringResource(R.string.scan_reconciling))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        Text(stringResource(R.string.scan_current_root, current.rootIndex, current.rootCount, current.rootName))
                        if (current.total > 0) {
                            LinearProgressIndicator(progress = { current.completed.toFloat() / current.total }, modifier = Modifier.fillMaxWidth())
                            Text(pluralStringResource(R.plurals.scan_folder_count, current.total, current.completed, current.total))
                            current.workName?.let { Text(it, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        } else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                } else {
                    Text(model.result?.message(context) ?: stringResource(R.string.folder_access_failed))
                    if (review.isNotEmpty()) {
                        if (!reviewing) TextButton(onClick = { reviewing = true }) {
                            Text(stringResource(R.string.scan_review, review.size))
                        } else {
                            Text(stringResource(R.string.scan_review_hint))
                            val allSelected = selected.size == review.size
                            Row(Modifier.fillMaxWidth().toggleable(allSelected, role = Role.Checkbox) { check ->
                                selected.clear()
                                if (check) review.forEach { selected[it] = true }
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(allSelected, onCheckedChange = null)
                                Text(stringResource(R.string.batch_select_all), Modifier.padding(start = 8.dp))
                            }
                            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                                items(review, key = { it.id }) { item ->
                                    val checked = selected.containsKey(item)
                                    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                                        if (it) selected[item] = true else selected.remove(item)
                                    }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked, onCheckedChange = null)
                                        Column(Modifier.padding(start = 8.dp)) {
                                            Text(item.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(folderLabel(context, Uri.parse(item.source)), style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (!model.scanning && selected.isNotEmpty()) TextButton(onClick = { model.removeReviewed(selected.keys.toSet()) }) {
                Text(stringResource(R.string.scan_remove_selected, selected.size))
            }
        },
        confirmButton = {
            TextButton(onClick = { model.dialogOpen = false }) {
                Text(stringResource(if (model.scanning) R.string.scan_hide else android.R.string.ok))
            }
        })
}
