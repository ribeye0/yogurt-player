package cc.onsei.yogurt.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.ui.theme.AlbumPlaceholder
import coil.compose.AsyncImage
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RecentWorksScreen(works: List<Work>?, menu: @Composable () -> Unit, open: (String) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = remember(locale) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale) }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.library_recent)) }, navigationIcon = menu) }) { padding ->
        if (works == null) return@Scaffold
        if (works.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.recent_works_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(works, key = { it.id }) { work ->
                    ListItem(modifier = Modifier.clickable { open(work.id) },
                        headlineContent = { Text(work.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { work.lastPlayedAt?.let { Text(dateFormat.format(Date(it))) } },
                        leadingContent = {
                            Box(Modifier.size(width = 72.dp, height = 54.dp).clip(MaterialTheme.shapes.small)) {
                                if (work.coverUri == null) AlbumPlaceholder()
                                else AsyncImage(work.coverUri, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        })
                }
            }
        }
    }
}
