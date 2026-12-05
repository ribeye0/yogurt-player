package cc.onsei.yogurt.ui.downloads

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import cc.onsei.yogurt.download.DownloadService

@Composable
internal fun rememberStartDownload(): (workId: String, title: String?, approvedSource: String?) -> Unit {
    val context = LocalContext.current
    val requestNotifications = rememberDownloadNotificationRequest()
    val app = YogurtApplication.instance
    val folders = app.workDirectories
    val scope = rememberCoroutineScope()
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSource by rememberSaveable { mutableStateOf<String?>(null) }
    var expected by rememberSaveable { mutableStateOf<String?>(null) }
    fun start(id: String, title: String?, source: String?) {
        DownloadService.start(context, id, title, source)
        requestNotifications()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        val id = pendingId
        val destination = expected?.let(Uri::parse)
        if (tree != null && id != null && destination != null) scope.launch {
            try {
                val existing = app.database.downloadDao().get(id)
                if (existing == null) {
                    folders.selectDownloadFolder(tree, destination == defaultDownloadTree)
                } else {
                    context.contentResolver.takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    if (!withContext(Dispatchers.IO) { folders.writable(destination) }) {
                        Toast.makeText(context, context.getString(R.string.folder_regrant, folderLabel(context, destination)), Toast.LENGTH_LONG).show()
                        return@launch
                    }
                }
                start(id, pendingTitle, pendingSource)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show() }
        }
    }
    return { id, title, source ->
        scope.launch {
            val destination = try { app.downloadManager.destinationFor(id)?.let(Uri::parse) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                Toast.makeText(context, R.string.folder_access_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (destination == null || withContext(Dispatchers.IO) { folders.writable(destination) }) {
                start(id, title, source)
            } else {
                pendingId = id
                pendingTitle = title
                pendingSource = source
                expected = destination.toString()
                val initial = if (destination == defaultDownloadTree) defaultMusicFolder else
                    Docs.buildDocumentUri(destination.authority, Docs.getTreeDocumentId(destination))
                Toast.makeText(context, context.getString(R.string.folder_regrant, folderLabel(context, destination)), Toast.LENGTH_LONG).show()
                picker.launch(initial)
            }
        }
    }
}

@Composable
internal fun rememberDownloadNotificationRequest(): () -> Unit {
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val prefs = context.getSharedPreferences("download-notifications", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("requested", false)) {
                prefs.edit().putBoolean("requested", true).apply()
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
