package cc.onsei.yogurt.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.CollectionOption
import cc.onsei.yogurt.data.db.FavoriteCollection
import cc.onsei.yogurt.data.db.FavoriteDao
import cc.onsei.yogurt.data.db.FavoriteGroup
import kotlinx.coroutines.launch

@Composable
private fun FavoriteCollection.label() = name ?: stringResource(R.string.collection_original)

@Composable
internal fun LibraryCollectionDrawer(
    groups: List<FavoriteGroup>, activeId: Long?, allWorksSelected: Boolean, favorites: FavoriteDao,
    historySelected: Boolean, onHistory: () -> Unit, enableSwipe: Boolean,
    navigate: (Long?) -> Unit, content: @Composable (menuButton: @Composable () -> Unit) -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val listState = rememberLazyListState()
    val drawerWidth = (LocalConfiguration.current.screenWidthDp.dp - 56.dp).coerceIn(0.dp, DrawerDefaults.MaximumDrawerWidth)
    val widthPx = with(LocalDensity.current) { drawerWidth.roundToPx() }
    val drawerVisible by remember(drawer, widthPx) {
        derivedStateOf { drawer.isOpen || drawer.targetValue == DrawerValue.Open || drawer.currentOffset > -widthPx }
    }
    var managing by rememberSaveable { mutableStateOf(false) }
    var pendingDefaultId by rememberSaveable { mutableStateOf<Long?>(null) }
    fun close() { scope.launch { drawer.close() } }
    fun openDestination(id: Long?) {
        navigate(id)
        close()
    }

    ModalNavigationDrawer(drawerState = drawer, gesturesEnabled = enableSwipe || drawer.isOpen, drawerContent = {
        ModalDrawerSheet(modifier = Modifier.width(drawerWidth)) {
            if (drawerVisible) {
                LazyColumn(state = listState, modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                    item {
                        NavigationDrawerItem(
                            label = { Text(stringResource(R.string.collection_all_works)) },
                            selected = allWorksSelected, onClick = { openDestination(null) },
                            icon = { Icon(Icons.Default.Album, null) })
                        NavigationDrawerItem(
                            label = { Text(stringResource(R.string.library_recent)) },
                            selected = historySelected, onClick = { onHistory(); close() },
                            icon = { Icon(Icons.Default.History, null) })
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text(stringResource(R.string.library_favorites), Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.collection_long_press_hint),
                            Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    items(groups, key = { it.collection.id }) { group ->
                        DrawerCollectionItem(group, activeId == group.collection.id,
                            onOpen = { openDestination(group.collection.id) },
                            onSetDefault = { pendingDefaultId = group.collection.id })
                    }
                }
                NavigationDrawerItem(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    label = { Text(stringResource(R.string.collection_manage)) }, selected = false,
                    icon = { Icon(Icons.Default.Settings, null) },
                    onClick = { scope.launch { drawer.close(); managing = true } })
            }
        }
    }) {
        content {
            IconButton(onClick = { focus.clearFocus(); scope.launch { drawer.open() } }) {
                Icon(Icons.Default.Menu, stringResource(R.string.collection_menu))
            }
        }
    }
    BackHandler(enabled = drawer.isOpen) { close() }
    groups.firstOrNull { it.collection.id == pendingDefaultId }?.collection?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDefaultId = null },
            title = { Text(stringResource(R.string.collection_confirm_default, target.label())) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDefaultId = null
                    scope.launch { favorites.setDefault(target.id) }
                }) { Text(stringResource(R.string.collection_set_default)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDefaultId = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    if (managing) ManageCollections(groups, favorites) { managing = false }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerCollectionItem(group: FavoriteGroup, active: Boolean, onOpen: () -> Unit, onSetDefault: () -> Unit) {
    val collection = group.collection
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.extraLarge,
        color = if (active) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        contentColor = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant) {
        Row(Modifier.fillMaxWidth().semantics { selected = active }
            .combinedClickable(onClick = onOpen, onLongClickLabel = stringResource(R.string.collection_set_default),
                onLongClick = onSetDefault)
            .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Folder, null)
            Column(Modifier.weight(1f)) {
                Text(collection.label(), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (collection.isDefault) Text(stringResource(R.string.collection_default),
                    style = MaterialTheme.typography.labelSmall)
            }
            Text(group.workIds.size.toString(), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun CollectionBar(groups: List<FavoriteGroup>, active: FavoriteGroup?, favorites: FavoriteDao, open: (Long) -> Unit) {
    var browsing by rememberSaveable { mutableStateOf(false) }
    var managing by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { browsing = true }, modifier = Modifier.weight(1f)) {
            Icon(Icons.Default.Folder, null)
            Spacer(Modifier.width(8.dp))
            Text(active?.collection?.label().orEmpty(), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, null)
        }
        IconButton(onClick = { managing = true }) {
            Icon(Icons.Default.Settings, stringResource(R.string.collection_manage))
        }
    }
    if (browsing) {
        AlertDialog(onDismissRequest = { browsing = false }, title = { Text(stringResource(R.string.library_favorites)) },
            text = {
                LazyColumn {
                    items(groups, key = { it.collection.id }) { group ->
                        CollectionRow(group.collection, { open(group.collection.id); browsing = false }) {
                            if (active?.collection?.id == group.collection.id) Icon(Icons.Default.Check, null)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { browsing = false }) { Text(stringResource(android.R.string.cancel)) } })
    }
    if (managing) ManageCollections(groups, favorites) { managing = false }
}

@Composable
private fun CollectionRow(collection: FavoriteCollection, onClick: () -> Unit, checked: Boolean? = null,
                          enabled: Boolean = true, trailing: @Composable () -> Unit) {
    val action = if (checked == null) Modifier.clickable(enabled = enabled, onClick = onClick)
        else Modifier.toggleable(checked, role = Role.Checkbox, onValueChange = { onClick() })
    Row(Modifier.fillMaxWidth().then(action).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(collection.label(), color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (collection.isDefault) Text(stringResource(R.string.collection_default), style = MaterialTheme.typography.labelSmall)
        }
        trailing()
    }
}

/** Details edit one work's memberships. Batch actions only add to a chosen destination. */
@Composable
internal fun CollectionPicker(
    options: List<CollectionOption>, favorites: FavoriteDao, workIds: Set<String>, title: Int,
    onDismiss: () -> Unit, sourceId: Long? = null, editMemberships: Boolean = false,
    onAdded: () -> Unit = onDismiss,
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(title)) },
        text = {
            Column {
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(options.filter { it.collection.id != sourceId }, key = { it.collection.id }) { (collection, included) ->
                        CollectionRow(collection, {
                            scope.launch {
                                favorites.setMembership(collection.id, workIds, !editMemberships || !included)
                                if (!editMemberships) onAdded()
                            }
                        }, checked = included.takeIf { editMemberships }, enabled = editMemberships || !included) {
                            if (editMemberships) Checkbox(checked = included, onCheckedChange = null)
                            else if (included) Icon(Icons.Default.Check, stringResource(R.string.collection_included))
                        }
                    }
                }
                TextButton(onClick = { creating = true }) { Text(stringResource(R.string.collection_create)) }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(if (editMemberships) android.R.string.ok else android.R.string.cancel)) }
        })
    if (creating) CollectionNameDialog(null, options.map { it.collection }, favorites) { creating = false }
}

@Composable
private fun ManageCollections(groups: List<FavoriteGroup>, favorites: FavoriteDao, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.collection_manage)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Favorite, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.collection_choose_default), style = MaterialTheme.typography.titleSmall)
                }
                Text(stringResource(R.string.collection_default_hint), Modifier.padding(top = 4.dp, bottom = 12.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyColumn(Modifier.weight(1f, fill = false).selectableGroup()) {
                    items(groups, key = { it.collection.id }) { group ->
                        val collection = group.collection
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).selectable(collection.isDefault, role = Role.RadioButton,
                                onClick = { scope.launch { favorites.setDefault(collection.id) } })
                                .heightIn(min = 52.dp).padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                RadioButton(collection.isDefault, onClick = null)
                                Column {
                                    Text(collection.label(), style = MaterialTheme.typography.bodyLarge)
                                    if (collection.isDefault) Text(stringResource(R.string.collection_default),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { menu = true }) {
                                    Icon(Icons.Default.MoreVert, stringResource(R.string.collection_actions, collection.label()))
                                }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.collection_rename)) },
                                        onClick = { menu = false; editing = collection.id })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.collection_delete)) }, enabled = groups.size > 1,
                                        onClick = { menu = false; deleting = collection.id })
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { editing = 0 }) { Text(stringResource(R.string.collection_create)) }
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) } })
    editing?.let { id ->
        CollectionNameDialog(groups.firstOrNull { it.collection.id == id }?.collection, groups.map { it.collection }, favorites) { editing = null }
    }
    groups.firstOrNull { it.collection.id == deleting }?.collection?.let { target ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.collection_delete)) },
            text = { Text(stringResource(R.string.collection_delete_hint, target.label())) },
            confirmButton = { TextButton(onClick = { scope.launch { favorites.delete(target.id); deleting = null } }) {
                Text(stringResource(R.string.collection_delete))
            } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(android.R.string.cancel)) } })
    }
}

@Composable
private fun CollectionNameDialog(existing: FavoriteCollection?, collections: List<FavoriteCollection>, favorites: FavoriteDao, dismiss: () -> Unit) {
    val originalName = stringResource(R.string.collection_original)
    var name by rememberSaveable { mutableStateOf(existing?.let { it.name ?: originalName }.orEmpty()) }
    var conflict by remember { mutableStateOf(false) }
    val duplicate = conflict || collections.any { it.id != existing?.id && (it.name ?: originalName).equals(name.trim(), true) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(if (existing == null) R.string.collection_create else R.string.collection_rename)) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it; conflict = false }, singleLine = true,
            label = { Text(stringResource(R.string.collection_name)) }, isError = duplicate,
            supportingText = if (duplicate) ({ Text(stringResource(R.string.collection_duplicate)) }) else null) },
        confirmButton = { TextButton(enabled = name.isNotBlank() && !duplicate, onClick = {
            scope.launch {
                val saved = if (existing == null) favorites.create(name) > 0 else favorites.rename(existing.id, name)
                if (saved) dismiss() else conflict = true
            }
        }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } })
}
