package cc.onsei.yogurt.ui.settings

import android.net.Uri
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
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class DirectorySettingsModel : ViewModel() {
    private val app = YogurtApplication.instance
    var scanning by mutableStateOf(false)
        private set
    var result by mutableStateOf<RescanResult?>(null)
        private set

    fun remove(root: String) {
        viewModelScope.launch {
            try {
                app.workDirectories.removeRoot(root)
                result = null
            } catch (_: java.io.IOException) {
                Toast.makeText(app, R.string.directory_remove_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun scan(add: Uri? = null) {
        if (scanning) return
        scanning = true
        result = null
        viewModelScope.launch {
            try {
                val directories = app.workDirectories
                val roots = if (add == null) directories.roots.first() else {
                    directories.addRoot(add)
                    setOf(add.toString())
                }
                result = app.libraryRepository.scanRoots(app, roots) { it in directories.roots.first() }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(app, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
            finally { scanning = false }
        }
    }
}

@Composable
private fun directoryLabel(uri: Uri): String {
    val context = LocalContext.current
    val fallback = folderLabel(context, uri)
    if (uri.authority == defaultMusicFolder.authority) return fallback
    val resolver = context.contentResolver
    val label by produceState(fallback, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { documentName(resolver, treeDocument(uri)) }.getOrNull() ?: fallback
        }
    }
    return label
}

@Composable
internal fun WorkDirectorySettings(model: DirectorySettingsModel = viewModel()) {
    val folders = YogurtApplication.instance.workDirectories
    val roots by folders.roots.collectAsState(emptySet())
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { uri -> uri?.let { model.scan(it) } }
    SaltActionSettingItem(Icons.Outlined.CreateNewFolder, stringResource(R.string.add_work_directory),
        stringResource(R.string.work_directory_hint), enabled = !model.scanning) { picker.launch(null) }
    DirectoryDivider()
    Text(stringResource(R.string.selected_work_directories), modifier = Modifier.padding(start = 16.dp, top = 12.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    if (roots.isEmpty()) {
        Text(stringResource(R.string.no_work_directories), Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    roots.sorted().forEachIndexed { index, root ->
        key(root) {
            if (index > 0) DirectoryDivider()
            val name = directoryLabel(Uri.parse(root))
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(38.dp), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(16.dp))
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                val description = stringResource(R.string.remove_work_directory, name)
                TextButton(onClick = { model.remove(root) }, modifier = Modifier.semantics { contentDescription = description }) {
                    Text(stringResource(R.string.remove_scan_root))
                }
            }
        }
    }
    DirectoryDivider()
    val summary = model.result
    SaltActionSettingItem(Icons.Outlined.Sync, stringResource(R.string.library_rescan),
        when {
            model.scanning -> stringResource(R.string.work_scanning)
            summary == null || roots.isEmpty() -> stringResource(R.string.scan_roots_hint)
            else -> stringResource(R.string.library_rescan_result, summary.scanned, summary.failed) +
                if (summary.skippedSources == 0) "" else " " + stringResource(R.string.library_skipped_sources, summary.skippedSources)
        }, enabled = roots.isNotEmpty() && !model.scanning) { model.scan() }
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
