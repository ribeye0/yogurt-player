package cc.onsei.yogurt.ui.library

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.defaultDownloadTree
import cc.onsei.yogurt.data.repository.defaultMusicFolder
import cc.onsei.yogurt.data.repository.folderLabel
import cc.onsei.yogurt.data.repository.sameFolderDocument
import cc.onsei.yogurt.download.DownloadIssue
import cc.onsei.yogurt.download.LocalWorkArchive
import cc.onsei.yogurt.download.TransferFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.zip.ZipException

internal class WorkArchiveImportModel : ViewModel() {
    private val app = YogurtApplication.instance
    var importing by mutableStateOf(false)
        private set

    fun import(uri: Uri, destination: Uri) {
        if (importing) return
        importing = true
        viewModelScope.launch {
            val message = try {
                val name = LocalWorkArchive.import(app, app.libraryRepository, uri, destination)
                app.getString(R.string.work_zip_imported, name)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.getString(when {
                    e is TransferFailure && e.issue == DownloadIssue.Conflict -> R.string.dl_conflict
                    e is TransferFailure && e.issue == DownloadIssue.Storage -> R.string.dl_storage
                    e is ZipException || e is TransferFailure && e.issue == DownloadIssue.Archive -> R.string.work_zip_invalid
                    else -> R.string.work_zip_failed
                })
            } finally {
                importing = false
            }
            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
internal fun rememberImportWorkArchive(model: WorkArchiveImportModel = viewModel()): () -> Unit {
    val context = LocalContext.current
    val folders = YogurtApplication.instance.workDirectories
    val scope = rememberCoroutineScope()
    var pending by rememberSaveable { mutableStateOf<Uri?>(null) }
    var expected by rememberSaveable { mutableStateOf<Uri?>(null) }
    var showProgress by rememberSaveable { mutableStateOf(false) }
    fun start(uri: Uri, destination: Uri) {
        showProgress = true
        model.import(uri, destination)
    }
    val grant = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val uri = pending
        val destination = expected
        pending = null
        expected = null
        if (tree != null && uri != null && destination != null) scope.launch {
            try {
                val writable = withContext(Dispatchers.IO) {
                    context.contentResolver.takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    val target = if (sameFolderDocument(tree.toString(), destination.toString())) tree
                        else folders.destinationForNewTask()
                    target.takeIf { sameFolderDocument(it.toString(), destination.toString()) && folders.writable(it) }
                }
                if (writable != null) start(uri, writable)
                else Toast.makeText(context, context.getString(R.string.folder_regrant, folderLabel(context, destination)), Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val destination = folders.destinationForNewTask()
                if (withContext(Dispatchers.IO) { folders.writable(destination) }) start(uri, destination)
                else {
                    pending = uri
                    expected = destination
                    Toast.makeText(context, context.getString(R.string.folder_regrant, folderLabel(context, destination)), Toast.LENGTH_LONG).show()
                    grant.launch(if (destination == defaultDownloadTree) defaultMusicFolder else destination)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
        }
    }
    if (model.importing && showProgress) AlertDialog(onDismissRequest = { showProgress = false },
        title = { Text(stringResource(R.string.dl_notification_importing)) },
        text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { showProgress = false }) { Text(stringResource(R.string.scan_hide)) } })
    return {
        if (model.importing) showProgress = true
        else picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
    }
}
