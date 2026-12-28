package cc.onsei.yogurt.ui.library

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.defaultDownloadTree
import cc.onsei.yogurt.data.repository.defaultMusicFolder
import cc.onsei.yogurt.data.repository.folderLabel
import cc.onsei.yogurt.data.repository.sameFolderDocument
import cc.onsei.yogurt.download.ArchivePhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberImportWorkArchive(): () -> Unit {
    val context = LocalContext.current
    val imports = YogurtApplication.instance.archiveImports
    val phase by imports.phase.collectAsStateWithLifecycle()
    val folders = YogurtApplication.instance.workDirectories
    val scope = rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<ArrayList<Uri>?>(null) }
    var expected by rememberSaveable { mutableStateOf<Uri?>(null) }
    var showProgress by rememberSaveable { mutableStateOf(false) }
    fun start(uris: List<Uri>, destination: Uri) {
        showProgress = true
        imports.start(uris, destination)
    }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val uris = pending
        val destination = expected
        pending = null
        expected = null
        if (tree != null && uris != null && destination != null) scope.launch {
            try {
                val writable = withContext(Dispatchers.IO) {
                    context.contentResolver.takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    val target = if (sameFolderDocument(tree.toString(), destination.toString())) tree
                        else folders.destinationForNewTask()
                    target.takeIf { sameFolderDocument(it.toString(), destination.toString()) && folders.writable(it) }
                }
                if (writable != null) start(uris, writable)
                else Toast.makeText(context, context.getString(R.string.folder_regrant, folderLabel(context, destination)), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            try {
                val destination = folders.destinationForNewTask()
                if (withContext(Dispatchers.IO) { folders.writable(destination) }) start(uris, destination)
                else {
                    pending = ArrayList(uris)
                    expected = destination
                    Toast.makeText(context, context.getString(R.string.folder_regrant, folderLabel(context, destination)), Toast.LENGTH_LONG).show()
                    grant.launch(if (destination == defaultDownloadTree) defaultMusicFolder else destination)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
        }
    }
    val active = phase
    if (active != null && showProgress) AlertDialog(onDismissRequest = { showProgress = false },
        title = { Text(stringResource(R.string.dl_notification_importing)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(when (active) {
                    ArchivePhase.Reading -> R.string.work_zip_reading
                    ArchivePhase.Extracting -> R.string.work_zip_extracting
                    ArchivePhase.Importing -> R.string.work_zip_publishing
                }))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { showProgress = false }) { Text(stringResource(R.string.scan_hide)) } })
    return {
        if (imports.phase.value != null) showProgress = true
        // Providers disagree about MIME types for .r00/.r01. Validate the names
        // and archive payload ourselves after the user has selected all volumes.
        else picker.launch(arrayOf("*/*"))
    }
}
