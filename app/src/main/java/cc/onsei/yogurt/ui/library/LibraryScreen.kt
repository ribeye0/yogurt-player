package cc.onsei.yogurt.ui.library

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.InputChip
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected as selectionState
import cc.onsei.yogurt.data.db.CollectionOption
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import cc.onsei.yogurt.data.repository.hasCurrentMetadata
import cc.onsei.yogurt.data.repository.rjId
import cc.onsei.yogurt.dlsite.productLocale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.onsei.yogurt.ui.theme.AlbumPlaceholder
import cc.onsei.yogurt.ui.settings.ScanFolderExample
import cc.onsei.yogurt.ui.settings.DirectorySettingsModel
import cc.onsei.yogurt.ui.settings.rememberAddScanDirectory
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.DistributionUpdates
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import coil.compose.AsyncImage

/**
 * Salt Player-inspired Media Library Screen.
 *
 * Implements Salt Player's 4-dimensional classification system:
 * 1. 作品 (Albums / Works): Doujin audio works aggregated with squircle covers.
 * 2. 音軌 (Tracks / Songs): Flat list of all tracks across the library for direct listening.
 * 3. 社團 (Artists / Circles): Grouped by maker/circle or CV with track & album counts.
 * 4. 資料夾 (Folders): Grouped by local directory hierarchy.
 *
 * Plus SaltUI sub-filters (全部/收藏), 6-way sorting, and tactile micro-flat aesthetics.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibraryScreen(
    onWorkClick: (String) -> Unit = {},
    viewModel: LibraryViewModel = viewModel(),
    directories: DirectorySettingsModel = viewModel(),
    visible: Boolean = true,
    playing: Boolean = false,
    updates: DistributionUpdates? = null,
) {
    val haptic = LocalHapticFeedback.current
    val uiState by viewModel.uiState.collectAsState(context = Dispatchers.Main.immediate)
    val context = LocalContext.current
    val searchInput by viewModel.searchInput.collectAsState(context = Dispatchers.Main.immediate)
    var editingSearch by rememberSaveable { mutableStateOf(false) }
    val showingHistory by viewModel.showingHistory.collectAsState(context = Dispatchers.Main.immediate)
    val isSearchActive = !showingHistory && (editingSearch || searchInput.isNotEmpty())
    fun closeSearch() {
        viewModel.onSearchQueryChanged("")
        editingSearch = false
    }
    BackHandler(enabled = showingHistory, onBack = viewModel::closeHistory)
    BackHandler(enabled = isSearchActive) { closeSearch() }

    val scope = rememberCoroutineScope()
    val collection = uiState.activeCollection?.takeIf { !showingHistory && uiState.selectedFilter == LibraryFilter.Favorites }
    val selectedIds by viewModel.selectedWorkIds.collectAsState(context = Dispatchers.Main.immediate)
    val selected = remember(selectedIds, uiState.filteredWorks) {
        if (selectedIds.isEmpty()) emptySet() else selectedIds.intersect(uiState.filteredWorks.map { it.id }.toSet())
    }
    val selecting = selected.isNotEmpty() && uiState.currentTab == LibraryCategoryTab.Works
    var scrolling by remember(visible, showingHistory) { mutableStateOf(false) }
    val scrollObserver = remember(visible, showingHistory) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                scrolling = true
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                scrolling = false
                return Velocity.Zero
            }
        }
    }
    val updateBadge = updates?.rememberLibraryBadge(
        visible = visible && !showingHistory,
        busy = playing || selecting || scrolling || isSearchActive || directories.refreshingByPull,
    )
    var choosingTarget by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    fun finishSelection() {
        viewModel.selectWorks(emptySet())
        choosingTarget = false
        removing = false
    }
    BackHandler(enabled = selecting) { finishSelection() }
    if (selecting && choosingTarget) {
        val options = remember(uiState.collections, selected) {
            uiState.collections.map { CollectionOption(it.collection, it.workIds.containsAll(selected)) }
        }
        CollectionPicker(options, viewModel.favorites, selected,
            if (collection == null) R.string.collection_add else R.string.collection_copy,
            onDismiss = { choosingTarget = false }, sourceId = collection?.collection?.id, onAdded = ::finishSelection)
    }
    if (selecting && removing && collection != null) {
        AlertDialog(onDismissRequest = { removing = false }, title = { Text(stringResource(R.string.collection_remove)) },
            text = { Text(pluralStringResource(R.plurals.collection_remove_hint, selected.size, selected.size,
                collection.collection.name ?: stringResource(R.string.collection_original))) },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    viewModel.favorites.setMembership(collection.collection.id, selected, false)
                    finishSelection()
                }
            }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(android.R.string.cancel)) } })
    }

    val locale = productLocale(LocalConfiguration.current.locales[0])
    val requested = remember(locale) { mutableSetOf<Pair<String, String>>() }
    fun requestMissing(work: Work) {
        val rj = work.rjId ?: return
        if (!work.hasCurrentMetadata(locale) && requested.add(work.id to rj)) viewModel.requestMetadata(work)
    }

    // A metadata query can hide works that have never been opened. Include them in cache backfill.
    LaunchedEffect(searchInput.isNotBlank(), uiState.works, locale) {
        if (searchInput.isNotBlank()) uiState.works.forEach(::requestMissing)
    }
    var showSortSheet by remember { mutableStateOf(false) }

    val addScanDirectory = rememberAddScanDirectory(directories)
    val importArchive = rememberImportWorkArchive()

    LibraryCollectionDrawer(uiState.collections, collection?.collection?.id,
        allWorksSelected = !showingHistory && uiState.currentTab == LibraryCategoryTab.Works && uiState.selectedFilter == LibraryFilter.All &&
            searchInput.isBlank() && uiState.selectedCircleFilter == null && uiState.selectedFolderFilter == null,
        historySelected = showingHistory, onHistory = viewModel::showHistory, enableSwipe = !selecting,
        favorites = viewModel.favorites, navigate = { id ->
            editingSearch = false
            viewModel.browseCollection(id)
        }) { menuButton ->
        if (showingHistory) {
            val works by viewModel.recentlyPlayed.collectAsState(initial = null, context = Dispatchers.Main.immediate)
            RecentWorksScreen(works, menuButton, onWorkClick)
            return@LibraryCollectionDrawer
        }
        Scaffold(
            modifier = if (updates != null) Modifier.nestedScroll(scrollObserver) else Modifier,
            topBar = {
                if (selecting) {
                    TopAppBar(title = { Text(stringResource(R.string.collection_selected, selected.size)) },
                        navigationIcon = {
                            IconButton(onClick = ::finishSelection) { Icon(Icons.Default.Close, stringResource(R.string.collection_exit_selection)) }
                        }, actions = {
                            IconButton(onClick = { viewModel.selectWorks(uiState.filteredWorks.mapTo(mutableSetOf()) { it.id }) }) {
                                Icon(Icons.Default.SelectAll, stringResource(R.string.batch_select_all))
                            }
                            IconButton(onClick = { choosingTarget = true }) {
                                if (collection == null) Icon(Icons.AutoMirrored.Filled.PlaylistAdd, stringResource(R.string.collection_add))
                                else Icon(Icons.Default.ContentCopy, stringResource(R.string.collection_copy))
                            }
                            if (collection != null) IconButton(onClick = { removing = true }) {
                                Icon(Icons.Default.RemoveCircleOutline, stringResource(R.string.collection_remove))
                            }
                            WorkDeletionMenu { viewModel.askToDelete(uiState.filteredWorks.filter { it.id in selected }) }
                        })
                } else if (isSearchActive) {
                    TopAppBar(
                        navigationIcon = menuButton,
                        title = {
                            TextField(
                                value = searchInput,
                                onValueChange = { viewModel.onSearchQueryChanged(it) },
                                placeholder = { Text(stringResource(R.string.library_search_hint), maxLines = 1) },
                                singleLine = true,
                                colors = TextFieldDefaults.colors(
                                    focusedContainerColor = Color.Transparent,
                                    unfocusedContainerColor = Color.Transparent,
                                    focusedIndicatorColor = Color.Transparent,
                                    unfocusedIndicatorColor = Color.Transparent,
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        actions = {
                            IconButton(onClick = {
                                closeSearch()
                            }) {
                                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.search_close))
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                        )
                    )
                } else {
                    TopAppBar(
                        navigationIcon = menuButton,
                        title = {
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = stringResource(R.string.nav_library),
                                        modifier = Modifier.weight(1f, fill = false),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    updateBadge?.invoke()
                                }
                                Text(
                                    text = stringResource(R.string.library_summary, uiState.totalWorkCount, uiState.totalTrackCount),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        actions = {
                            // Search Button
                            IconButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                editingSearch = true
                            }) {
                                Icon(
                                    Icons.Default.Search,
                                    contentDescription = stringResource(R.string.search),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Box {
                                var showImportMenu by remember { mutableStateOf(false) }
                                IconButton(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showImportMenu = true
                                }) {
                                    Icon(
                                        Icons.Default.MoveToInbox,
                                        contentDescription = stringResource(R.string.import_work),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                DropdownMenu(expanded = showImportMenu, onDismissRequest = { showImportMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.import_from_folder)) },
                                        leadingIcon = { Icon(Icons.Default.CreateNewFolder, null) },
                                        enabled = !directories.scanning,
                                        onClick = {
                                            showImportMenu = false
                                            addScanDirectory()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.import_from_zip)) },
                                        leadingIcon = { Icon(Icons.Default.FolderZip, null) },
                                        onClick = {
                                            showImportMenu = false
                                            importArchive()
                                        },
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                        )
                    )
                }
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (selecting && selected.size == 1) {
                    val location = remember(selected, uiState.filteredWorks) {
                        uiState.filteredWorks.firstOrNull { it.id == selected.single() }?.localPath
                    }
                    if (!location.isNullOrBlank()) CopyWorkPathButton(location)
                }
                if (!selecting) {
                    // Salt Player Primary Category Tabs Bar (作品 / 音軌 / 社團 / 資料夾)
                    LibraryCategoryTabs(
                        currentTab = uiState.currentTab,
                        workCount = uiState.filteredWorks.size,
                        trackCount = when {
                            uiState.currentTab == LibraryCategoryTab.Tracks -> uiState.trackItems.size
                            searchInput.isBlank() -> uiState.totalTrackCount
                            else -> null
                        },
                        circleCount = uiState.circleGroups.size,
                        folderCount = uiState.folderGroups.size,
                        onTabSelect = { tab ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.setTab(tab)
                        }
                    )

                    if (uiState.filters.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            uiState.filters.forEach { filter ->
                                val label = remember(filter, uiState.metadata, locale) {
                                    filter.displayToken(uiState.metadata.values, locale)
                                }
                                SearchConditionChip(label, filter.excluded,
                                    onToggle = { viewModel.toggleFilter(filter) },
                                    onRemove = { viewModel.remove(filter) })
                            }
                        }
                    }

                    uiState.selectedCircleFilter?.let { circle ->
                        GroupFilterChip(stringResource(R.string.work_circle, circle.ifEmpty { stringResource(R.string.unknown_circle) })) { viewModel.setCircleFilter(null) }
                    }
                    uiState.selectedFolderFilter?.let { folder ->
                        GroupFilterChip(stringResource(R.string.library_folder_filter, if (folder.isEmpty()) stringResource(R.string.local_storage) else uiState.selectedFolderName ?: folder)) {
                            viewModel.setFolderFilter(null)
                        }
                    }

                    // Sub-Filters Row: 全部 / 收藏 (shown for Works & Tracks)
                    if (uiState.currentTab == LibraryCategoryTab.Works || uiState.currentTab == LibraryCategoryTab.Tracks) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LibraryFilter.entries.forEach { filter ->
                                val selected = filter == uiState.selectedFilter
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.setFilter(filter)
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(filter.label),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    shape = RoundedCornerShape(20.dp),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    ),
                                    border = FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = selected,
                                        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            // Current sort order chip hint
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                modifier = Modifier.clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showSortSheet = true
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = if (uiState.currentTab == LibraryCategoryTab.Tracks) stringResource(uiState.trackSortOrder.label)
                                            else stringResource(uiState.sortOrder.label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (uiState.selectedFilter == LibraryFilter.Favorites &&
                        uiState.currentTab in listOf(LibraryCategoryTab.Works, LibraryCategoryTab.Tracks)) {
                        CollectionBar(uiState.collections, collection, viewModel.favorites, viewModel::openCollection)
                    }
                }

                PullToRefreshBox(
                    isRefreshing = directories.refreshingByPull,
                    onRefresh = { directories.checkForNewWorks(userRequested = true) },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    if (uiState.works.isEmpty()) {
                        EmptyLibrary(
                            onAddScanDirectory = addScanDirectory,
                            onImportArchive = importArchive,
                            enabled = !directories.scanning,
                        )
                    } else {
                        when (uiState.currentTab) {
                            LibraryCategoryTab.Works -> {
                                WorksGridView(
                                    works = uiState.filteredWorks,
                                    metadata = uiState.metadata,
                                    onFilter = viewModel::include,
                                    locale = locale,
                                    requestMetadata = ::requestMissing,
                                    onWorkClick = { if (selecting) viewModel.toggleWorkSelection(it) else onWorkClick(it) },
                                    selected = selected,
                                    defaultFavorites = uiState.defaultFavorites,
                                    onLongClick = viewModel::toggleWorkSelection,
                                    onToggleFavorite = { work ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.toggleFavorite(work)
                                    }
                                )
                            }
                            LibraryCategoryTab.Tracks -> {
                                TracksListView(
                                    trackItems = uiState.trackItems,
                                    onTrackClick = { item ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.playTrack(context, item.track)
                                    }
                                )
                            }
                            LibraryCategoryTab.Circles -> {
                                CirclesListView(
                                    circleGroups = uiState.circleGroups,
                                    onCircleClick = { group ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.setCircleFilter(group.name)
                                    }
                                )
                            }
                            LibraryCategoryTab.Folders -> {
                                FoldersListView(
                                    folderGroups = uiState.folderGroups,
                                    onFolderClick = { group ->
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        viewModel.setFolderFilter(group.folderPath)
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // SaltUI Sort Order BottomSheet
            if (showSortSheet) {
                val dismiss = { showSortSheet = false }
                val finish = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    dismiss()
                }
                if (uiState.currentTab == LibraryCategoryTab.Tracks) {
                    SortOrderBottomSheet(TrackSortOrder.entries, uiState.trackSortOrder, { stringResource(it.label) },
                        { viewModel.setTrackSortOrder(it); finish() }, dismiss)
                } else {
                    SortOrderBottomSheet(LibrarySortOrder.entries, uiState.sortOrder, { stringResource(it.label) },
                        { viewModel.setSortOrder(it); finish() }, dismiss)
                }
            }
        }
    }
}

@Composable
private fun SearchConditionChip(label: String, excluded: Boolean, onToggle: () -> Unit, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val action = stringResource(if (excluded) R.string.search_include_condition else R.string.search_exclude_condition, label)
    Surface(shape = CircleShape, color = if (excluded) colors.errorContainer else colors.secondaryContainer) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.clickable(role = Role.Button, onClickLabel = action, onClick = onToggle)
                .heightIn(min = 48.dp).padding(start = 14.dp, end = 6.dp), contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelLarge)
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, stringResource(R.string.search_remove_condition, label), Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun GroupFilterChip(label: String, onRemove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = onRemove,
        modifier = Modifier.padding(horizontal = 16.dp),
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            Icon(Icons.Default.Close, stringResource(R.string.library_remove_filter), Modifier.size(16.dp))
        },
    )
}

@Composable
private fun LibraryCategoryTabs(
    currentTab: LibraryCategoryTab,
    workCount: Int,
    trackCount: Int?,
    circleCount: Int,
    folderCount: Int,
    onTabSelect: (LibraryCategoryTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tabWidth = maxWidth / LibraryCategoryTab.entries.size
            Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.Start) {
                LibraryCategoryTab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val count = when (tab) {
                        LibraryCategoryTab.Works -> workCount
                        LibraryCategoryTab.Tracks -> trackCount
                        LibraryCategoryTab.Circles -> circleCount
                        LibraryCategoryTab.Folders -> folderCount
                    }
                    Box(
                        modifier = Modifier
                            .widthIn(min = tabWidth)
                            .heightIn(min = 48.dp)
                            .selectable(selected, role = Role.Tab, onClick = { onTabSelect(tab) }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(tab.label),
                                modifier = Modifier.alignByBaseline(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                            )
                            if (count != null && count > 0) {
                                Text(
                                    text = count.toString(),
                                    modifier = Modifier.alignByBaseline(),
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Normal,
                                    color = if (selected) colors.primary else colors.onSurfaceVariant,
                                )
                            }
                        }
                        if (selected) Spacer(Modifier.align(Alignment.BottomCenter).width(24.dp).height(3.dp)
                            .background(colors.primary, CircleShape))
                    }
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
    }
}

/**
 * 1. Works View (Albums): Squircle Card Grid
 */
@Composable
private fun WorksGridView(
    works: List<Work>,
    metadata: Map<String, WorkCardMetadata>,
    onFilter: (WorkFilter) -> Unit,
    locale: String,
    requestMetadata: (Work) -> Unit,
    onWorkClick: (String) -> Unit,
    selected: Set<String>,
    defaultFavorites: Set<String>,
    onLongClick: (String) -> Unit,
    onToggleFavorite: (Work) -> Unit,
) {
    if (works.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.no_matching_works), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val tagRows by YogurtApplication.instance.preferencesRepository.cardTagRows.collectAsState(initial = 4)
    val grid = rememberLazyStaggeredGridState()
    // Stable item keys normally keep the old first card in place when a scan
    // prepends works. At the top, keep new arrivals and pull-to-refresh in reach.
    DisposableEffect(grid, works.first().id) {
        if (grid.layoutInfo.visibleItemsInfo.isNotEmpty() && !grid.canScrollBackward && !grid.isScrollInProgress) {
            grid.requestScrollToItem(0)
        }
        onDispose {}
    }
    LazyVerticalStaggeredGrid(
        state = grid,
        columns = StaggeredGridCells.Adaptive(minSize = 145.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalItemSpacing = 10.dp,
        modifier = Modifier.fillMaxSize()
    ) {
        items(works, key = { it.id }) { work ->
            LaunchedEffect(work.id, work.rjId, locale) { requestMetadata(work) }
            WorkCard(
                metadata = metadata[work.id],
                tagRows = tagRows,
                locale = locale,
                onFilter = onFilter,
                work = work,
                selected = if (selected.isEmpty()) null else work.id in selected,
                inDefault = work.id in defaultFavorites,
                onClick = { onWorkClick(work.id) },
                onLongClick = { onLongClick(work.id) },
                onToggleFavorite = { onToggleFavorite(work) }
            )
        }
    }
}

/**
 * 2. Tracks View (Flat Song List in SaltUI RoundedCard)
 */
@Composable
private fun TracksListView(
    trackItems: List<TrackItemUi>,
    onTrackClick: (TrackItemUi) -> Unit,
) {
    if (trackItems.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.no_matching_tracks), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    trackItems.forEachIndexed { index, item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTrackClick(item) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Cover Thumbnail
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                if (item.work?.coverUri != null) {
                                    AsyncImage(
                                        model = item.work.coverUri,
                                        contentDescription = null,
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.Audiotrack,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = item.track.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (item.formatText != null) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            shape = RoundedCornerShape(4.dp),
                                        ) {
                                            Text(
                                                text = item.formatText,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(2.dp))

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = item.work?.title ?: stringResource(R.string.unknown_work),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (item.track.subtitleUri != null) {
                                        Icon(
                                            Icons.Default.Subtitles,
                                            contentDescription = stringResource(R.string.work_file_subtitles),
                                            modifier = Modifier.size(14.dp),
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = stringResource(R.string.player_play),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        if (index < trackItems.size - 1) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 68.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                thickness = Dp.Hairline
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 3. Circles View (Grouped by Doujin Circle / Artist)
 */
@Composable
private fun CirclesListView(
    circleGroups: List<CircleGroup>,
    onCircleClick: (CircleGroup) -> Unit,
) {
    if (circleGroups.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.no_matching_circles), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    circleGroups.forEachIndexed { index, group ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onCircleClick(group) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Circle Avatar / Cover Squircle
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                if (group.coverUri != null) {
                                    AsyncImage(
                                        model = group.coverUri,
                                        contentDescription = group.name.ifEmpty { stringResource(R.string.unknown_circle) },
                                        modifier = Modifier.fillMaxSize(),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Icon(
                                        Icons.Default.Groups,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = group.name.ifEmpty { stringResource(R.string.unknown_circle) },
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.library_summary, group.works.size, group.trackCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (index < circleGroups.size - 1) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 74.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                thickness = Dp.Hairline
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 4. Folders View (Grouped by Local Directory Hierarchy)
 */
@Composable
private fun FoldersListView(
    folderGroups: List<FolderGroup>,
    onFolderClick: (FolderGroup) -> Unit,
) {
    if (folderGroups.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.no_matching_folders), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    folderGroups.forEachIndexed { index, group ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onFolderClick(group) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Folder,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (group.folderPath.isEmpty()) stringResource(R.string.local_storage) else group.folderName,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = stringResource(R.string.library_summary, group.works.size, group.trackCount),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (index < folderGroups.size - 1) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 74.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                thickness = Dp.Hairline
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * SaltUI-style WorkCard:
 * Squircle corners, subtle stroke, floating RJ pill, clean typography, favorite toggle button.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun WorkCard(
    tagRows: Int,
    work: Work,
    metadata: WorkCardMetadata?,
    locale: String,
    onFilter: (WorkFilter) -> Unit,
    selected: Boolean?,
    inDefault: Boolean,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .semantics { if (selected != null) selectionState = selected },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = if (selected == true) 2.dp else Dp.Hairline,
            color = if (selected == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column {
            // Cover Image with floating badge and favorite heart (DLsite standard 4:3 landscape ratio)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (work.coverUri != null) {
                    AsyncImage(
                        model = work.coverUri,
                        contentDescription = work.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    AlbumPlaceholder()
                }

                // Floating DLsite RJ Badge
                if (work.dlsiteWorkId != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                    ) {
                        Text(
                            text = work.dlsiteWorkId,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }

                // Floating Favorite Heart Button
                if (selected != null) {
                    Surface(Modifier.align(Alignment.TopEnd).padding(6.dp), shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface) {
                        androidx.compose.material3.Checkbox(selected, onCheckedChange = null, modifier = Modifier.padding(4.dp))
                    }
                } else Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(32.dp)
                        .clickable(onClick = onToggleFavorite)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (inDefault) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                            contentDescription = stringResource(if (inDefault) R.string.collection_heart_remove else R.string.collection_heart_add),
                            tint = if (inDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Title & Circle details
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    text = work.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                work.circleName?.takeIf { it.isNotBlank() }?.let { circle ->
                    WorkCreditRow(stringResource(R.string.work_circle_label), listOf(circle), if (selected != null) null else { name ->
                        onFilter(WorkFilter(SearchField.Circle, name))
                    })
                }
                if (metadata != null) {
                    if (metadata.voices.isNotEmpty()) {
                        WorkCreditRow(stringResource(R.string.work_voices), metadata.voices, if (selected != null) null else { name ->
                            onFilter(WorkFilter(SearchField.Va, name))
                        })
                    }
                    if (tagRows > 0 && metadata.tags.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        GenreChips(
                            metadata.tags, locale,
                            labelStyle = MaterialTheme.typography.labelSmall,
                            horizontalPadding = 5.dp,
                            rowLimit = tagRows,
                            onClick = if (selected != null) null else { tag ->
                                onFilter(tag.asFilter())
                            },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkCreditRow(label: String, names: List<String>, onNameClick: ((String) -> Unit)?) {
    FlowRow(modifier = Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Modifier.alignByBaseline().padding(vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        names.forEach { name ->
            Text(name, Modifier.alignByBaseline().then(if (onNameClick == null) Modifier else Modifier.clickable { onNameClick(name) }).padding(vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/**
 * SaltUI Sort Order Modal Bottom Sheet
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SortOrderBottomSheet(
    orders: List<T>,
    currentOrder: T,
    label: @Composable (T) -> String,
    onSelectOrder: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 16.dp)
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.Sort,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.sort_by),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    orders.forEachIndexed { index, order ->
                        val selected = order == currentOrder
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectOrder(order) }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = label(order),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            if (selected) {
                                Icon(
                                    Icons.Default.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        if (index < orders.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                thickness = Dp.Hairline
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibrary(
    onAddScanDirectory: () -> Unit,
    onImportArchive: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(28.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = CircleShape,
                    modifier = Modifier.size(64.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.Album,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = stringResource(R.string.empty_library_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.work_directory_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onAddScanDirectory,
                    enabled = enabled,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.add_work_directory))
                }
                TextButton(onClick = onImportArchive) { Text(stringResource(R.string.import_work_zip)) }
                ScanFolderExample()
            }
        }
    }
}
