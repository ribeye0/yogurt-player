package cc.onsei.yogurt.ui.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import cc.onsei.yogurt.R
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.Replacement
import cc.onsei.yogurt.subtitle.previewReplacements
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

private class Preview(val matches: List<Replacement>?) {
    val count = matches?.sumOf { it.occurrences } ?: 0
    val hasEmpty = matches?.any { it.all.isBlank() } == true
}

@Composable
internal fun FindReplaceDialog(cues: List<Cue>, editor: ScriptEditor, close: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var replacement by rememberSaveable { mutableStateOf("") }
    var matchCase by rememberSaveable { mutableStateOf(false) }
    val writer = rememberScriptWriter()
    var preview by remember(cues, query, replacement, matchCase) { mutableStateOf<Preview?>(null) }
    // Take immutable inputs before switching threads. Never apply an older preview after a backfill.
    val term = query
    val value = replacement
    val exact = matchCase
    LaunchedEffect(cues, term, value, exact) {
        if (term.isNotEmpty()) {
            delay(120)
            preview = withContext(Dispatchers.Default) {
                Preview(previewReplacements(cues, term, value, exact))
            }
        }
    }
    val current = preview
    val rows = current?.matches.orEmpty()
    val changed = remember(current, cues) { rows.filter { it.all != cues[it.index].text } }
    var confirm by remember(current) { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!writer.saving) close() },
        properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val focus = LocalFocusManager.current
        Surface(Modifier.imePadding().padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(.92f),
            shape = MaterialTheme.shapes.extraLarge, tonalElevation = 4.dp) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.script_find_replace), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(enabled = !writer.saving, onClick = close) {
                        Icon(Icons.Outlined.Close, stringResource(android.R.string.cancel))
                    }
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        OutlinedTextField(query, { if (it.length <= 512) query = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !writer.saving,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                            label = { Text(stringResource(R.string.script_find)) })
                    }
                    item {
                        OutlinedTextField(replacement, { if (it.length <= 512) replacement = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !writer.saving,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                            label = { Text(stringResource(R.string.script_replace_with)) })
                    }
                    item {
                        FilterChip(selected = matchCase, onClick = { matchCase = !matchCase },
                            enabled = !writer.saving, label = { Text(stringResource(R.string.script_case)) })
                        Text(stringResource(if (editor.generated) R.string.script_generated_hint else R.string.script_private_hint),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (current != null) item {
                        when {
                            current.matches == null -> Text(stringResource(R.string.script_too_large), color = MaterialTheme.colorScheme.error)
                            current.hasEmpty -> Text(stringResource(R.string.script_empty), color = MaterialTheme.colorScheme.error)
                            else -> Text(stringResource(R.string.script_matches, current.count, rows.size),
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    items(rows, key = { it.index }) { match ->
                        val cue = cues[match.index]
                        HorizontalDivider()
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(formatTime((cue.startSeconds * 1000).roundToLong()),
                                Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                            TextButton(enabled = !writer.saving && match.first.isNotBlank() && match.first != cue.text,
                                onClick = {
                                    focus.clearFocus()
                                    writer.commit(editor, cues, mapOf(match.index to match.first)) {}
                                }) { Text(stringResource(R.string.script_replace_one)) }
                        }
                        Text(cue.text, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(match.all.ifBlank { stringResource(R.string.script_empty) },
                            color = MaterialTheme.colorScheme.primary)
                    }
                }
                Button(onClick = { focus.clearFocus(); confirm = true },
                    enabled = !writer.saving && current?.hasEmpty == false && changed.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.script_replace_all))
                }
            }
        }
    }
    if (confirm && current != null) AlertDialog(
        onDismissRequest = { if (!writer.saving) confirm = false },
        title = { Text(stringResource(R.string.script_replace_all)) },
        text = { Text(stringResource(R.string.script_confirm_replace, changed.sumOf { it.occurrences }, changed.size)) },
        confirmButton = {
            TextButton(enabled = !writer.saving, onClick = {
                writer.commit(editor, cues, changed.associate { it.index to it.all }) { confirm = false; close() }
            }) { Text(stringResource(R.string.script_replace_all)) }
        },
        dismissButton = {
            TextButton(enabled = !writer.saving, onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
