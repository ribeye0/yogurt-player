package cc.onsei.yogurt.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R

@Composable
internal fun ScanFolderExample(modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.scan_folder_example)
    TextButton(onClick = { open = true }, modifier = modifier) {
        Icon(Icons.Outlined.AccountTree, null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(title)
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.scan_folder_example_select))
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        TreeEntry("dldr", "")
                        TreeEntry("RJ01166691", "├")
                        TreeEntry("MP3", "│└")
                        TreeEntry("01.mp3", "│ └", folder = false)
                        TreeEntry("RJ01729385", "├")
                        TreeEntry("01.wav", "│└", folder = false)
                        TreeEntry("others", "└")
                        TreeEntry("RJ01630712", " └")
                        TreeEntry("01.mp3", "  └", folder = false)
                    }
                }
                Text(stringResource(R.string.scan_folder_example_extract))
            }
        },
        confirmButton = {
            TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

// Each character describes the branch drawn at that depth in the row.
@Composable
private fun TreeEntry(name: String, branches: String, folder: Boolean = true) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val indent = 20.dp
    Row(
        modifier = Modifier.fillMaxWidth().drawBehind {
            branches.forEachIndexed { depth, branch ->
                val x = (indent * depth + 9.dp).toPx()
                if (branch != ' ') {
                    val bottom = if (branch == '└') center.y else size.height
                    drawLine(line, Offset(x, 0f), Offset(x, bottom), 1.dp.toPx())
                    if (branch != '│') drawLine(line, Offset(x, center.y), Offset(x + 8.dp.toPx(), center.y), 1.dp.toPx())
                }
            }
        }.padding(start = indent * branches.length).heightIn(min = 30.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(if (folder) Icons.Outlined.Folder else Icons.Outlined.MusicNote, null, Modifier.size(18.dp),
            tint = if (folder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
    }
}
