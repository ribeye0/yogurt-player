package cc.onsei.yogurt.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.subtitle.Cue
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TranscriptSearch(cues: List<Cue>, onClose: () -> Unit, onCueClick: (Cue) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val term = query.trim()
    var results by remember(cues, term) { mutableStateOf<List<Cue>?>(null) }
    LaunchedEffect(cues, term) {
        results = if (term.isEmpty()) emptyList() else withContext(Dispatchers.Default) {
            cues.filter { it.text.contains(term, ignoreCase = true) }
        }
    }
    val matches = results.orEmpty()
    val showCount = term.isNotEmpty() && results != null
    BackHandler(onBack = onClose)
    Surface(shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                OutlinedTextField(query, { query = it }, modifier = Modifier.weight(1f), singleLine = true,
                    label = { Text(stringResource(R.string.search_transcript)) })
                TextButton(onClick = onClose) { Text(stringResource(android.R.string.cancel)) }
            }
            if (showCount) Text(stringResource(R.string.cue_matches, matches.size),
                style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(vertical = 4.dp))
            key(term) {
                LazyColumn {
                    items(matches) { cue ->
                        Row(Modifier.fillMaxWidth().clickable { onCueClick(cue) }.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(formatTime((cue.startSeconds * 1000).roundToLong()), color = MaterialTheme.colorScheme.primary)
                            Text(cue.text)
                        }
                    }
                }
            }
        }
    }
}
