package cc.onsei.yogurt.ui.library

import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import cc.onsei.yogurt.R

@Composable
internal fun SourceChangeDialog(id: String, existing: String, incoming: String, onKeep: () -> Unit, onReplace: () -> Unit) {
    fun label(path: String) = if (path.startsWith("content:")) Uri.parse(path).lastPathSegment ?: path else path
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.source_change, id)) },
        text = { Text(stringResource(R.string.source_paths, label(existing), label(incoming))) },
        confirmButton = { TextButton(onClick = onReplace) { Text(stringResource(R.string.source_replace)) } },
        dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.source_keep)) } },
    )
}
