package cc.onsei.yogurt.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.launch
import cc.onsei.yogurt.dlsite.WorkIdParser
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.DLSITE_TRANSLATOR
import cc.onsei.yogurt.data.db.WorkDetails
import cc.onsei.yogurt.data.db.voiceRoles
import cc.onsei.yogurt.data.repository.rjId
import cc.onsei.yogurt.data.repository.LookupResult

@Composable
internal fun WorkMetadataSection(details: WorkDetails, locale: String, result: LookupResult?, link: () -> Unit,
    onFilter: (WorkFilter) -> Unit) {
    val work = details.work
    val voices = details.credits.filter { it.role in voiceRoles }.map { it.name }.distinct()
    val translators = details.credits.filter { it.role == DLSITE_TRANSLATOR }.map { it.name }

    val tags = remember(details.tags, details.genres) {
        details.tags.map { LibraryTag(it.name) } + details.genres.map {
            LibraryTag.official(it.genre.genreId, it.genre.name, it.labels, YogurtApplication.instance.genreCatalog)
        }
    }
    val rj = work.rjId
    val video = details.credits.firstOrNull { it.role == "youtube_video" }?.name
    val channel = details.credits.firstOrNull { it.role == "youtube_channel" }?.name
    val canLink = video == null && work.id.startsWith("local_") && (work.dlsiteWorkId == null || rj != null)
    if (video == null && rj == null && voices.isEmpty() && translators.isEmpty() && tags.isEmpty()) {
        if (canLink) TextButton(onClick = link) { Text(stringResource(R.string.work_link_rj)) }
        return
    }

    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        work.dlsiteTitle?.takeIf { it != work.title }?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
        if (video != null && channel != null) {
            Text(buildAnnotatedString {
                withLink(LinkAnnotation.Url("https://www.youtube.com/watch?v=$video")) {
                    append(stringResource(R.string.work_youtube_source, channel))
                }
            }, style = MaterialTheme.typography.bodyMedium)
            for (credit in details.credits) {
                val label = when (credit.role) {
                    "scenario" -> R.string.work_script_by
                    "illustrator" -> R.string.work_illustrated_by
                    else -> continue
                }
                Text(stringResource(label, credit.name), style = MaterialTheme.typography.bodyMedium)
            }
        }
        CreditNames(stringResource(R.string.work_voices), voices) { onFilter(WorkFilter(SearchField.Va, it)) }
        CreditNames(stringResource(R.string.work_translator), translators) { onFilter(WorkFilter(SearchField.Translator, it)) }
        if (tags.isNotEmpty()) {
            Text(stringResource(R.string.work_genres), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            GenreChips(tags, locale) { onFilter(it.asFilter()) }
        }
        val message = when (result) {
            LookupResult.OriginalUnavailable -> R.string.work_original_unavailable
            LookupResult.NotFound -> R.string.work_not_found
            LookupResult.Unavailable -> R.string.work_metadata_failed
            else -> null
        }
        if (message != null) {
            Text(stringResource(message),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val loading = rj != null && result == null
        if (canLink || loading) {
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                if (canLink) TextButton(onClick = link) { Text(stringResource(R.string.work_link_rj)) }
                if (loading) CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun CreditNames(label: String, names: List<String>, onClick: (String) -> Unit) {
    if (names.isEmpty()) return
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val linkStyle = TextLinkStyles(
        style = SpanStyle(color = LocalContentColor.current, textDecoration = TextDecoration.None),
    )
    val credits = buildAnnotatedString {
        names.forEachIndexed { index, name ->
            if (index > 0) append(" · ")
            withLink(LinkAnnotation.Clickable(name, linkStyle) { onClick(name) }) { append(name) }
        }
    }
    Text(credits, style = MaterialTheme.typography.bodyMedium)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GenreChips(
    tags: List<LibraryTag>,
    locale: String,
    labelStyle: TextStyle = MaterialTheme.typography.labelMedium,
    horizontalPadding: Dp = 8.dp,
    rowLimit: Int = Int.MAX_VALUE,
    onClick: ((LibraryTag) -> Unit)? = null,
) {
    if (rowLimit == 0) return
    val compact = rowLimit != Int.MAX_VALUE
    val labels = remember(tags, locale) { tags.groupBy { it.label(locale) } }
    var expanded by rememberSaveable(rowLimit) { mutableStateOf(false) }
    val tagChip: @Composable (LibraryTag) -> Unit = { tag ->
        val label = tag.label(locale)
        val name = if (tag.id != null && labels.getValue(label).size > 1) "$label (#${tag.id})" else label
        Surface(modifier = if (onClick != null) Modifier.clickable { onClick(tag) } else Modifier,
            shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            Text(name, Modifier.padding(horizontal = horizontalPadding, vertical = 3.dp), style = labelStyle,
                maxLines = if (compact && !expanded) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
        }
    }
    val horizontal = Arrangement.spacedBy(6.dp)
    val vertical = Arrangement.spacedBy(4.dp)
    if (compact && !expanded) {
        ContextualFlowRow(itemCount = tags.size, maxLines = rowLimit, horizontalArrangement = horizontal,
            verticalArrangement = vertical, overflow = ContextualFlowRowOverflow.expandIndicator {
                val remaining = totalItemCount - shownItemCount
                TagDisclosure("+$remaining", pluralStringResource(R.plurals.library_more_tags, remaining, remaining), labelStyle,
                    if (onClick == null) null else ({ expanded = true }))
            }) { index -> tagChip(tags[index]) }
    } else {
        FlowRow(horizontalArrangement = horizontal, verticalArrangement = vertical) {
            tags.forEach { tagChip(it) }
            if (compact) {
                val label = stringResource(R.string.library_fewer_tags)
                TagDisclosure(label, label, labelStyle, if (onClick == null) null else ({ expanded = false }))
            }
        }
    }
}

@Composable
private fun TagDisclosure(text: String, description: String, style: TextStyle, onClick: (() -> Unit)?) {
    val action = if (onClick == null) Modifier else Modifier.clickable(onClick = onClick)
    Surface(modifier = action.semantics { contentDescription = description }, shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(text, Modifier.padding(horizontal = 6.dp, vertical = 3.dp), style = style)
    }
}

@Composable
internal fun LinkRjDialog(current: String?, onDismiss: () -> Unit, lookup: suspend (String) -> LookupResult) {
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(current.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<LookupResult?>(null) }
    val id = WorkIdParser.parse(text.trim())?.takeIf { it.startsWith("RJ") }
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.work_link_rj)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = text, onValueChange = { text = it; error = null },
                    singleLine = true, enabled = !busy, label = { Text(stringResource(R.string.work_rj_number)) },
                    placeholder = { Text("RJ01729385") })
                if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (error != null) Text(stringResource(if (error == LookupResult.NotFound) R.string.work_not_found
                    else R.string.work_metadata_failed), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = id != null && !busy, onClick = {
                if (id != null) {
                    busy = true
                    scope.launch {
                        val result = lookup(id)
                        busy = false
                        if (result == LookupResult.Ready || result == LookupResult.OriginalUnavailable) onDismiss() else error = result
                    }
                }
            }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } })
}
