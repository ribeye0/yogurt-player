package cc.onsei.yogurt.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val FOREGROUND_CHECK_INTERVAL_MS = 3_000L

internal class DirectorySettingsModel : ViewModel() {
    private val app = YogurtApplication.instance
    var scanning by mutableStateOf(false)
        private set
    var result by mutableStateOf<RescanResult?>(null)
        private set

    val progress = MutableStateFlow<ScanProgress?>(null)
    var review by mutableStateOf(emptyList<ScanReviewItem>())
        private set
    var dialogOpen by mutableStateOf(false)
    var fullScan by mutableStateOf(false)
        private set

    fun removeReviewed(items: Set<ScanReviewItem>) {
        if (scanning || items.isEmpty()) return
        scanning = true
        progress.value = null
        viewModelScope.launch {
            try {
                val cleanup = app.workDirectories.reconcile(app.libraryRepository, items)
                review = cleanup.review
                result = result?.let { it.copy(removed = it.removed + cleanup.removed) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(app, R.string.directory_remove_failed, Toast.LENGTH_LONG).show() }
            finally { scanning = false }
        }
    }

    var editingExclusions by mutableStateOf(false)
        private set

    fun setExcluded(folder: Uri, exclude: Boolean) {
        if (editingExclusions) return
        editingExclusions = true
        viewModelScope.launch {
            try {
                if (exclude) withContext(Dispatchers.IO) {
                    app.contentResolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val hidden = app.libraryRepository.setFolderExcluded(app, folder, exclude)
                if (hidden.isNotEmpty()) app.playbackManager.removeExcludedTracks(hidden)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(app, R.string.directory_remove_failed, Toast.LENGTH_LONG).show() }
            finally { editingExclusions = false }
        }
    }

    fun remove(root: String) {
        viewModelScope.launch {
            try {
                app.workDirectories.removeRoot(root, app.libraryRepository)
                result = null
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                Toast.makeText(app, R.string.directory_remove_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    private val scanLock = Mutex()
    private var discoveryJob: Job? = null
    private var pendingPull = false
    private var lastCheckStarted: Long? = null
    private var checkingForWorks = false
    var refreshingByPull by mutableStateOf(false)
        private set

    // Cancel the pending delay when the library leaves the foreground. A pull
    // during the cooldown satisfies the pending foreground check immediately.
    suspend fun checkWhenVisible() {
        val previous = lastCheckStarted
        // An earlier pass might already have visited the folder that changed while away.
        discoveryJob?.join()
        if (previous != null) delay((FOREGROUND_CHECK_INTERVAL_MS - (SystemClock.elapsedRealtime() - previous)).coerceAtLeast(0))
        if (lastCheckStarted == previous) checkForNewWorks()
    }

    private suspend fun refreshPlaybackQueue() {
        val queue = app.playbackManager.playerState.value.tracks
        if (queue.isNotEmpty()) {
            val missing = app.libraryRepository.unavailableTracks(queue.map { it.id })
            app.playbackManager.removeExcludedTracks(missing)
        }
    }

    fun checkForNewWorks(userRequested: Boolean = false) {
        if (userRequested) refreshingByPull = true
        if (checkingForWorks) {
            if (userRequested) pendingPull = true
            return
        }
        checkingForWorks = true
        lastCheckStarted = SystemClock.elapsedRealtime()
        discoveryJob = viewModelScope.launch {
            try {
                val directories = app.workDirectories
                suspend fun discover() = scanLock.withLock {
                    app.libraryRepository.scanRoots(app, directories.roots.first(), directories, onlyNewWorks = true, pullToRefresh = userRequested)
                }
                val first = discover()
                val summary = if (first.pendingWrites) {
                    delay(AUDIO_WRITE_QUIET_MS + 1)
                    val retry = discover()
                    retry.copy(scanned = first.scanned + retry.scanned, failed = retry.failed,
                        unreadableRoots = retry.unreadableRoots)
                } else first
                if (first.removed > 0 || summary.removed > 0) refreshPlaybackQueue()
                if (userRequested && summary.failed > 0) {
                    val message = if (summary.unreadableRoots.isEmpty()) summary.message(app)
                    else app.getString(R.string.discovery_folder_unavailable, summary.unreadableRoots.joinToString("\n"))
                    Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (userRequested) Toast.makeText(app, R.string.folder_access_failed, Toast.LENGTH_LONG).show()
            } finally {
                checkingForWorks = false
                if (pendingPull && viewModelScope.isActive) {
                    pendingPull = false
                    checkForNewWorks(userRequested = true)
                } else refreshingByPull = false
            }
        }
    }

    fun scan(add: Uri? = null) {
        if (scanning) return
        scanning = true
        fullScan = add == null
        dialogOpen = fullScan
        progress.value = null
        review = emptyList()
        result = null
        viewModelScope.launch {
            try {
                scanLock.withLock {
                    val directories = app.workDirectories
                    val cleanup = if (add == null) directories.reconcile(app.libraryRepository) else ScanCleanup()
                    val roots = if (add == null) directories.roots.first() else {
                        directories.addRoot(add)
                        setOf(add.toString())
                    }
                    val summary = app.libraryRepository.scanRoots(app, roots, directories) {
                        if (add == null) progress.value = it
                    }.let { it.copy(removed = it.removed + cleanup.removed) }
                    refreshPlaybackQueue()
                    review = cleanup.review
                    result = summary
                    if (add != null) Toast.makeText(app, summary.message(app), Toast.LENGTH_LONG).show()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(app, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
            finally { scanning = false }
        }
    }
}

internal fun RescanResult.message(context: Context): String {
    val summary = context.resources.getQuantityString(R.plurals.library_rescan_result, scanned, scanned, failed)
    return listOfNotNull(summary,
        context.getString(R.string.scan_removed_count, removed).takeIf { removed > 0 },
        context.resources.getQuantityString(R.plurals.library_skipped_sources, skippedSources, skippedSources).takeIf { skippedSources > 0 }).joinToString(" ")
}

@Composable
private fun directoryLabel(uri: Uri): String {
    val context = LocalContext.current
    val fallback = folderLabel(context, uri)
    if (uri.authority == defaultMusicFolder.authority) return fallback
    val resolver = context.contentResolver
    var label by remember(uri, fallback) { mutableStateOf(fallback) }
    LaunchedEffect(uri, fallback) {
        label = withContext(Dispatchers.IO) {
            runCatching { documentName(resolver, treeDocument(uri)) }.getOrNull() ?: fallback
        }
    }
    return label
}

@Composable
internal fun rememberAddScanDirectory(model: DirectorySettingsModel): () -> Unit {
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) model.scan(uri)
    }
    return { picker.launch(null) }
}

@Composable
internal fun WorkDirectorySettings(model: DirectorySettingsModel) {
    val folders = YogurtApplication.instance.workDirectories
    val roots by folders.roots.collectAsState(emptySet())
    val addScanDirectory = rememberAddScanDirectory(model)
    SaltActionSettingItem(Icons.Outlined.CreateNewFolder, stringResource(R.string.add_work_directory),
        stringResource(R.string.work_directory_hint), enabled = !model.scanning, onClick = addScanDirectory)
    ScanFolderExample(Modifier.padding(start = 60.dp))
    DirectoryDivider()
    Text(stringResource(R.string.selected_work_directories), modifier = Modifier.padding(start = 16.dp, top = 12.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    Text(stringResource(if (roots.isEmpty()) R.string.no_work_directories else R.string.remove_scan_root_hint),
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    roots.sorted().forEachIndexed { index, root ->
        key(root) {
            if (index > 0) DirectoryDivider()
            val name = directoryLabel(Uri.parse(root))
            DirectoryRow(name, stringResource(R.string.remove_work_directory, name)) { model.remove(root) }
        }
    }
    DirectoryDivider()
    val excluded by YogurtApplication.instance.libraryRepository.excludedFolders.collectAsState(emptyList())
    val exclusionPicker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) model.setExcluded(uri, true)
    }
    SaltActionSettingItem(Icons.Outlined.FolderOff, stringResource(R.string.excluded_folders),
        stringResource(R.string.excluded_folders_hint), enabled = !model.editingExclusions) { exclusionPicker.launch(null) }
    for (path in excluded) key(path) {
        DirectoryDivider()
        val name = directoryLabel(Uri.parse(path))
        DirectoryRow(name, stringResource(R.string.remove_exclusion, name), enabled = !model.editingExclusions) {
            model.setExcluded(Uri.parse(path), false)
        }
    }
    DirectoryDivider()
    val summary = model.result
    if (model.dialogOpen) ScanProgressDialog(model)
    SaltActionSettingItem(Icons.Outlined.Sync, stringResource(R.string.library_rescan),
        when {
            model.scanning -> stringResource(R.string.work_scanning)
            summary == null -> stringResource(R.string.scan_roots_hint)
            else -> summary.message(LocalContext.current)
        }, enabled = !model.scanning || model.fullScan) {
        if (model.scanning) model.dialogOpen = true else model.scan()
    }
    if (!model.scanning && model.review.isNotEmpty() && !model.dialogOpen) {
        TextButton(onClick = { model.dialogOpen = true }, modifier = Modifier.padding(start = 12.dp)) {
            Text(stringResource(R.string.scan_review, model.review.size))
        }
    }
}

@Composable
private fun DirectoryRow(name: String, description: String, enabled: Boolean = true, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(38.dp), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)

        TextButton(onClick = onRemove, enabled = enabled, modifier = Modifier.semantics { contentDescription = description }) {
            Text(stringResource(R.string.remove_scan_root))
        }
    }
}

@Composable
internal fun DirectoryDivider() {
    HorizontalDivider(Modifier.padding(start = 70.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
}

@Composable
internal fun DownloadFolderSetting() {
    val folders = YogurtApplication.instance.workDirectories
    val directory by folders.downloadFolder.collectAsState(defaultDownloadTree)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri ->
        if (uri != null) scope.launch {
            try { folders.selectDownloadFolder(uri, useMusicDefault = false) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
        }
    }
    SaltActionSettingItem(Icons.Outlined.Folder, stringResource(R.string.dl_folder), directoryLabel(directory)) {
        picker.launch(if (directory == defaultDownloadTree) defaultMusicFolder else treeDocument(directory))
    }
    if (directory.authority != defaultDownloadTree.authority || documentId(directory) != documentId(defaultDownloadTree)) {
        TextButton(onClick = { scope.launch { folders.resetDownloadFolder() } }, modifier = Modifier.padding(start = 12.dp)) {
            Text(stringResource(R.string.dl_default_folder, directoryLabel(defaultDownloadTree)))
        }
    }
}
