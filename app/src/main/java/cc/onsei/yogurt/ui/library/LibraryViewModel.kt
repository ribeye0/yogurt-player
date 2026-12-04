package cc.onsei.yogurt.ui.library

import cc.onsei.yogurt.data.repository.NoSupportedAudio
import cc.onsei.yogurt.data.db.FavoriteGroup
import androidx.annotation.StringRes
import cc.onsei.yogurt.data.repository.libraryFolder
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.LibrarySourceConflict
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.MetadataNameKind
import cc.onsei.yogurt.data.db.CardMetadataName
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.playback.PlaybackManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LibraryCategoryTab(@StringRes val label: Int) {
    Works(R.string.library_works),
    Tracks(R.string.library_tracks),
    Circles(R.string.library_circles),
    Folders(R.string.library_folders),
}

enum class LibraryFilter(@StringRes val label: Int) {
    All(R.string.library_all),
    Favorites(R.string.library_favorites),
}

enum class LibrarySortOrder(@StringRes val label: Int) {
    DateAddedDesc(R.string.sort_added_desc),
    DateAddedAsc(R.string.sort_added_asc),
    TitleAsc(R.string.sort_title_asc),
    TitleDesc(R.string.sort_title_desc),
    TrackCountDesc(R.string.sort_tracks),
    RecentlyPlayed(R.string.sort_recent),
}

internal enum class TrackSortOrder(@StringRes val label: Int) {
    WorkAndNumber(R.string.track_sort_work), TitleAsc(R.string.track_sort_asc), TitleDesc(R.string.track_sort_desc);

    fun comparator(): Comparator<TrackItemUi> {
        val names = naturalNameOrder()
        val byWork = compareBy<TrackItemUi, String>(names) { it.work?.title.orEmpty() }
            .thenBy { it.track.workId }.thenBy { it.track.trackNumber }.thenBy { it.track.id }
        return when (this) {
            WorkAndNumber -> byWork
            TitleAsc -> compareBy<TrackItemUi, String>(names) { it.track.title }.then(byWork)
            TitleDesc -> compareByDescending<TrackItemUi, String>(names) { it.track.title }.then(byWork)
        }
    }
}

data class TrackItemUi(
    val track: Track,
    val work: Work?,
    val formatText: String? = null,
)

internal data class WorkCardMetadata(
    val voices: List<String>,
    val tags: List<LibraryTag>,
    val translators: List<String> = emptyList(),
)

data class CircleGroup(
    val name: String,
    val works: List<Work>,
    val trackCount: Int,
    val coverUri: String?,
)

data class FolderGroup(
    val folderPath: String,
    val folderName: String,
    val works: List<Work>,
    val trackCount: Int,
)

internal data class LibraryUiState(
    val currentTab: LibraryCategoryTab = LibraryCategoryTab.Works,
    val selectedFilter: LibraryFilter = LibraryFilter.All,
    val sortOrder: LibrarySortOrder = LibrarySortOrder.DateAddedDesc,
    val trackSortOrder: TrackSortOrder = TrackSortOrder.WorkAndNumber,
    val selectedFolderName: String? = null,
    val selectedCircleFilter: String? = null,
    val selectedFolderFilter: String? = null,
    val filters: List<WorkFilter> = emptyList(),
    val metadata: Map<String, WorkCardMetadata> = emptyMap(),
    val collections: List<FavoriteGroup> = emptyList(),
    val activeCollection: FavoriteGroup? = null,
    val defaultFavorites: Set<String> = emptySet(),
    val works: List<Work> = emptyList(),
    val filteredWorks: List<Work> = emptyList(),
    val trackItems: List<TrackItemUi> = emptyList(),
    val circleGroups: List<CircleGroup> = emptyList(),
    val folderGroups: List<FolderGroup> = emptyList(),
    val totalWorkCount: Int = 0,
    val totalTrackCount: Int = 0,
    val isImporting: Boolean = false,
    val importMessage: String? = null,
)

private data class FilterParams(
    val currentTab: LibraryCategoryTab,
    val filter: LibraryFilter,
    val sortOrder: LibrarySortOrder,
    val circleFilter: String?,
    val folderFilter: String?,
    val query: String,
    val trackSortOrder: TrackSortOrder = TrackSortOrder.WorkAndNumber,
)

class LibraryViewModel(
    private val repository: LibraryRepository = YogurtApplication.instance.libraryRepository,
    private val playbackManager: PlaybackManager = YogurtApplication.instance.playbackManager,
) : ViewModel() {

    private val cardMetadata = repository.observeCardNames().map { rows ->
        rows.groupBy(CardMetadataName::workId).mapValues { (_, names) ->
            val byKind = names.groupBy(CardMetadataName::kind)
            val tags = names.mapNotNull { row ->
                when (row.kind) {
                    MetadataNameKind.Tag -> LibraryTag(row.name)
                    MetadataNameKind.DlsiteGenre -> LibraryTag.official(row.genreId, row.name, row.labels,
                        YogurtApplication.instance.genreCatalog)
                    else -> null
                }
            }
            WorkCardMetadata(
                voices = byKind[MetadataNameKind.Voice].orEmpty().map(CardMetadataName::name),
                tags = tags,
                translators = byKind[MetadataNameKind.Translator].orEmpty().map(CardMetadataName::name),
            )
        }
    }.flowOn(Dispatchers.Default)

    internal fun requestMetadata(work: Work) = repository.requestMetadata(work)

    private val _currentTab = MutableStateFlow(LibraryCategoryTab.Works)
    private val _selectedFilter = MutableStateFlow(LibraryFilter.All)
    private val trackSortOrder = MutableStateFlow(TrackSortOrder.WorkAndNumber)
    private val _sortOrder = MutableStateFlow(LibrarySortOrder.DateAddedDesc)
    private val _selectedCircleFilter = MutableStateFlow<String?>(null)
    private val _selectedFolderFilter = MutableStateFlow<String?>(null)
    private val _searchQuery = MutableStateFlow("")
    internal val searchInput = _searchQuery.asStateFlow()
    private val _isImporting = MutableStateFlow(false)
    private val _importMessage = MutableStateFlow<String?>(null)

    private val _categoryAndFilterFlow = combine(
        _currentTab,
        _selectedFilter,
        _sortOrder
    ) { tab, filter, sort ->
        Triple(tab, filter, sort)
    }

    private val _filterParamsFlow = combine(
        _categoryAndFilterFlow,
        _selectedCircleFilter,
        _selectedFolderFilter,
        _searchQuery
    ) { (tab, filter, sort), circle, folder, query ->
        FilterParams(
            currentTab = tab,
            filter = filter,
            sortOrder = sort,
            circleFilter = circle,
            folderFilter = folder,
            query = query.trim(),
        )
    }.combine(trackSortOrder) { params, order -> params.copy(trackSortOrder = order) }

    private data class LibraryTracks(val counts: Map<String, Int>, val rows: List<Track> = emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val libraryTracks = _currentTab.map { it == LibraryCategoryTab.Tracks }.distinctUntilChanged().flatMapLatest { showRows ->
        if (showRows) repository.getAllTracks().map { LibraryTracks(it.groupingBy(Track::workId).eachCount(), it) }
        else repository.trackCounts().distinctUntilChanged().map { counts -> LibraryTracks(counts.associate { it.workId to it.count }) }
    }

    internal val favorites = repository.favorites
    private val selectedCollection = MutableStateFlow<Long?>(null)
    private val selection = MutableStateFlow(emptySet<String>())
    internal val selectedWorkIds = selection.asStateFlow()
    internal fun selectWorks(ids: Set<String>) { selection.value = ids }
    internal fun toggleWorkSelection(id: String) {
        selection.update { ids -> if (id in ids) ids - id else ids + id }
    }

    internal fun openCollection(id: Long) {
        selectWorks(emptySet())
        selectedCollection.value = id
    }

    internal val recentlyPlayed = repository.recentlyPlayed()
    private val historyOpen = MutableStateFlow(false)
    internal val showingHistory = historyOpen.asStateFlow()
    internal fun showHistory() {
        selectWorks(emptySet())
        historyOpen.value = true
    }

    internal fun closeHistory() { historyOpen.value = false }

    internal fun browseCollection(id: Long?) {
        closeHistory()
        selectWorks(emptySet())
        _currentTab.value = LibraryCategoryTab.Works
        _selectedFilter.value = if (id == null) LibraryFilter.All else LibraryFilter.Favorites
        if (id != null) selectedCollection.value = id
        _selectedCircleFilter.value = null
        _selectedFolderFilter.value = null
        _searchQuery.value = ""
    }

    private val collectionFilter = combine(favorites.observe(), selectedCollection) { groups, selected ->
        groups to (groups.firstOrNull { it.collection.id == selected } ?: groups.firstOrNull { it.collection.isDefault })
    }

    internal val uiState: StateFlow<LibraryUiState> = combine(
        combine(repository.getAllWorks(), cardMetadata) { works, names -> works to names },
        libraryTracks,
        combine(_filterParamsFlow, collectionFilter) { params, collections -> params to collections },
        _isImporting,
        _importMessage
    ) { (allWorks, metadata), trackData, filter, isImporting, importMsg ->
        val (params, collections) = filter
        val (groups, activeCollection) = collections
        val counts = trackData.counts
        val worksById = allWorks.associateBy { it.id }
        val folders = allWorks.associate { it.id to it.libraryFolder() }
        val query = LibrarySearch.parse(params.query)
        val matchingWorks = allWorks.filter { work ->
            query.matches(work, metadata[work.id], folders.getValue(work.id).name)
        }

        val eligibleWorks = matchingWorks.filter { work ->
            when (params.filter) {
                LibraryFilter.All -> true
                LibraryFilter.Favorites -> activeCollection?.workIds?.contains(work.id) == true
            }
        }
        fun matchesCircle(work: Work) = params.circleFilter == null ||
            work.circleName.orEmpty().ifBlank { "" } == params.circleFilter
        fun matchesFolder(work: Work) = params.folderFilter == null ||
            folders.getValue(work.id).key == params.folderFilter

        val baseFilteredWorks = eligibleWorks.filter { matchesCircle(it) && matchesFolder(it) }

        val sortedWorks = when (params.sortOrder) {
            LibrarySortOrder.DateAddedDesc -> baseFilteredWorks.sortedByDescending { it.createdAt }
            LibrarySortOrder.DateAddedAsc -> baseFilteredWorks.sortedBy { it.createdAt }
            LibrarySortOrder.TitleAsc -> baseFilteredWorks.sortedBy { it.title.lowercase() }
            LibrarySortOrder.TitleDesc -> baseFilteredWorks.sortedByDescending { it.title.lowercase() }
            LibrarySortOrder.TrackCountDesc -> baseFilteredWorks.sortedByDescending { counts[it.id] ?: 0 }
            LibrarySortOrder.RecentlyPlayed -> baseFilteredWorks.sortedWith(
                compareByDescending<Work> { it.lastPlayedAt ?: 0L }
                    .thenByDescending { it.updatedAt }
            )
        }

        // Build Track Items
        val trackItems = trackData.rows.mapNotNull { track ->
            val work = worksById[track.workId] ?: return@mapNotNull null
            val matchesQuery = query.matches(work, metadata[work.id], track.title)
            val matchesFilter = when (params.filter) {
                LibraryFilter.All -> true
                LibraryFilter.Favorites -> activeCollection?.workIds?.contains(work.id) == true
            }

            if (matchesQuery && matchesFilter && matchesCircle(work) && matchesFolder(work)) {
                TrackItemUi(
                    track = track,
                    work = work,
                    formatText = extractFormatText(track)
                )
            } else null
        }

        // Build Circle Groups
        val circleGroups = eligibleWorks.filter(::matchesFolder)
            .groupBy { it.circleName.orEmpty().ifBlank { "" } }
            .map { (name, worksInCircle) ->
                val totalTracksInCircle = worksInCircle.sumOf { counts[it.id] ?: 0 }
                val cover = worksInCircle.firstOrNull { it.coverUri != null }?.coverUri
                CircleGroup(
                    name = name,
                    works = worksInCircle,
                    trackCount = totalTracksInCircle,
                    coverUri = cover,
                )
            }
            .sortedByDescending { it.works.size }

        // Build Folder Groups
        val folderGroups = eligibleWorks.filter(::matchesCircle)
            .groupBy { folders.getValue(it.id).key }
            .map { (folderKey, worksInFolder) ->
                val totalTracksInFolder = worksInFolder.sumOf { counts[it.id] ?: 0 }
                FolderGroup(
                    folderPath = folderKey,
                    folderName = folders.getValue(worksInFolder.first().id).name,
                    works = worksInFolder,
                    trackCount = totalTracksInFolder,
                )
            }
            .sortedByDescending { it.works.size }

        LibraryUiState(
            currentTab = params.currentTab,
            selectedFilter = params.filter,
            sortOrder = params.sortOrder,
            trackSortOrder = params.trackSortOrder,
            selectedFolderName = params.folderFilter?.let { key -> folders.values.firstOrNull { it.key == key }?.name },
            selectedCircleFilter = params.circleFilter,
            selectedFolderFilter = params.folderFilter,
            filters = query.filters,
            metadata = metadata,
            collections = groups,
            activeCollection = activeCollection,
            defaultFavorites = groups.firstOrNull { it.collection.isDefault }?.workIds.orEmpty(),
            works = allWorks,
            filteredWorks = sortedWorks,
            trackItems = if (trackItems.size < 2) trackItems else trackItems.sortedWith(params.trackSortOrder.comparator()),
            circleGroups = circleGroups,
            folderGroups = folderGroups,
            totalWorkCount = allWorks.size,
            totalTrackCount = counts.values.sum(),
            isImporting = isImporting,
            importMessage = importMsg,
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = LibraryUiState()
    )

    fun setTab(tab: LibraryCategoryTab) {
        selectWorks(emptySet())
        _currentTab.value = tab
    }

    fun setFilter(filter: LibraryFilter) {
        selectWorks(emptySet())
        _selectedFilter.value = filter
    }

    internal fun setTrackSortOrder(order: TrackSortOrder) { trackSortOrder.value = order }

    fun setSortOrder(order: LibrarySortOrder) {
        _sortOrder.value = order
    }

    fun setCircleFilter(circle: String?) {
        _selectedCircleFilter.value = circle
        if (circle != null) {
            _currentTab.value = LibraryCategoryTab.Works
        }
    }

    fun setFolderFilter(folder: String?) {
        _selectedFolderFilter.value = folder
        if (folder != null) {
            _currentTab.value = LibraryCategoryTab.Works
        }
    }

    internal fun showWorksByTranslator(name: String) {
        closeHistory()
        selectWorks(emptySet())
        _currentTab.value = LibraryCategoryTab.Works
        _selectedFilter.value = LibraryFilter.All
        _selectedCircleFilter.value = null
        _selectedFolderFilter.value = null
        _searchQuery.value = WorkFilter(SearchField.Translator, name).token()
    }

    internal fun include(field: SearchField, value: String) {
        val clickedGenre = if (field == SearchField.Genre) {
            val id = value.toIntOrNull()
            uiState.value.metadata.values.asSequence().flatMap { it.tags.asSequence() }.firstOrNull { id != null && it.id == id }
        } else null
        _searchQuery.update { LibrarySearch.include(it, field, value, clickedGenre) }
    }

    internal fun remove(filter: WorkFilter) {
        _searchQuery.update { LibrarySearch.remove(it, filter) }
    }

    fun onSearchQueryChanged(newQuery: String) {
        _searchQuery.value = newQuery
    }

    fun clearImportMessage() {
        _importMessage.value = null
    }

    fun toggleFavorite(work: Work) {
        viewModelScope.launch {
            favorites.toggleDefault(work.id)
        }
    }

    fun playTrack(context: Context, track: Track) {
        viewModelScope.launch {
            playbackManager.playDirectoryTrack(context, repository, track.workId, track.id)
        }
    }

    fun playWork(work: Work) {
        viewModelScope.launch {
            val tracks = repository.getTracksForWork(work.id).first()
            if (tracks.isNotEmpty()) {
                playbackManager.playWork(work, tracks, startIndex = 0)
            }
        }
    }

    fun shuffleAll() {
        viewModelScope.launch {
            val works = repository.getAllWorks().first()
            if (works.isNotEmpty()) {
                val randomWork = works.random()
                val tracks = repository.getTracksForWork(randomWork.id).first()
                if (tracks.isNotEmpty()) {
                    val randomTrackIdx = tracks.indices.random()
                    playbackManager.playWork(randomWork, tracks, startIndex = randomTrackIdx)
                }
            }
        }
    }

    private val _sourceConflict = MutableStateFlow<LibrarySourceConflict?>(null)
    internal val sourceConflict = _sourceConflict.asStateFlow()

    fun dismissSourceConflict() { _sourceConflict.value = null }

    fun importFolder(context: Context, treeUri: Uri, replaceSource: String? = null) {
        dismissSourceConflict()
        viewModelScope.launch {
            _isImporting.value = true
            _importMessage.value = context.getString(R.string.import_scanning)
            val result = repository.importFromFolder(context, treeUri, replaceSource)
            _isImporting.value = false
            val conflict = result.exceptionOrNull() as? LibrarySourceConflict
            if (conflict != null) {
                _importMessage.value = null
                _sourceConflict.value = conflict
            } else if (result.isSuccess) {
                val work = result.getOrNull()
                _importMessage.value = context.getString(R.string.import_success, work?.title.orEmpty())
            } else {
                _importMessage.value = context.getString(when (result.exceptionOrNull()) {
                    is NoSupportedAudio -> R.string.import_no_audio
                    is SecurityException -> R.string.import_access_denied
                    else -> R.string.import_failed
                })
            }
        }
    }
}

private fun extractFormatText(track: Track): String? {
    val ext = track.fileUri.substringAfterLast('.', "").substringBefore('?').uppercase()
    return when (ext) {
        "WAV" -> "WAV"
        "FLAC" -> "FLAC"
        "MP3" -> "MP3"
        "M4A", "AAC" -> "AAC"
        "OGG" -> "OGG"
        "OPUS" -> "Opus"
        else -> ext.takeIf { it.isNotBlank() }
    }
}
