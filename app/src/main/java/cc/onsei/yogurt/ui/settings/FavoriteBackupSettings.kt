package cc.onsei.yogurt.ui.settings

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.saveable.rememberSaveable
import cc.onsei.yogurt.data.repository.SkippedFavorite
import cc.onsei.yogurt.data.repository.SkipReason
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.FavoriteBackup
import kotlinx.coroutines.*

internal class FavoriteBackupModel : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    var skipped by mutableStateOf(emptyList<SkippedFavorite>())
        private set

    fun run(uri: Uri, restore: Boolean) {
        if (busy) return
        busy = true
        skipped = emptyList()
        message = ""
        val app = YogurtApplication.instance
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val backup = FavoriteBackup(app.database)
                    if (restore) {
                        requireNotNull(app.contentResolver.openInputStream(uri)).use { backup.restore(it) }
                    } else {
                        requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { backup.export(it) }
                        null
                    }
                }
                skipped = result?.skipped.orEmpty()
                message = if (result == null) app.getString(R.string.favorite_backup_saved)
                    else app.resources.getQuantityString(R.plurals.favorite_backup_result, result.matched, result.matched, skipped.size)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = app.getString(R.string.favorite_backup_error) }
            finally { busy = false }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FavoriteBackupSettings(model: FavoriteBackupModel = viewModel()) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) model.run(it, false)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.run(it, true)
    }
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.favorite_backup_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.favorite_backup_hint), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ export.launch("yogurt-favorites.json") }, enabled = !model.busy) {
                Text(stringResource(R.string.favorite_backup_export))
            }
            OutlinedButton({ restore.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }, enabled = !model.busy) {
                Text(stringResource(R.string.favorite_backup_restore))
            }
        }
        if (model.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (model.message.isNotEmpty()) Text(model.message)
        if (model.skipped.isNotEmpty()) {
            var showSkipped by rememberSaveable { mutableStateOf(false) }
            TextButton({ showSkipped = true }) { Text(stringResource(R.string.favorite_skipped_works)) }
            if (showSkipped) AlertDialog(onDismissRequest = { showSkipped = false },
                title = { Text(stringResource(R.string.favorite_skipped_works)) },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(model.skipped) { work ->
                            Column {
                                Text(work.title, style = MaterialTheme.typography.titleSmall)
                                work.product?.takeIf { it != work.title }?.let { Text(it) }
                                Text(stringResource(when (work.reason) {
                                    SkipReason.NOT_FOUND -> R.string.favorite_skip_missing
                                    SkipReason.AMBIGUOUS -> R.string.favorite_skip_ambiguous
                                    SkipReason.INSUFFICIENT_ID -> R.string.favorite_skip_identity
                                }))
                            }
                        }
                    }
                }, confirmButton = { TextButton({ showSkipped = false }) { Text(stringResource(android.R.string.ok)) } })
        }
    }
}
