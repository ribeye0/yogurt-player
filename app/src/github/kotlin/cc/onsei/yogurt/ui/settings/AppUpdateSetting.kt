package cc.onsei.yogurt.ui.settings

import android.content.ActivityNotFoundException
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.onsei.yogurt.R
import cc.onsei.yogurt.update.AppUpdater
import cc.onsei.yogurt.update.UpdateState
import kotlinx.coroutines.launch

@Composable
internal fun AppUpdateSetting(updater: AppUpdater) {
    val automatic by updater.automaticChecks.collectAsStateWithLifecycle()
    val state by updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val current = state
    val title = when (current) {
        is UpdateState.Available -> stringResource(R.string.update_download_version, current.release.version)
        is UpdateState.Ready -> stringResource(R.string.update_install)
        is UpdateState.Downloading -> stringResource(R.string.update_progress, current.release.version, current.percent)
        UpdateState.Checking -> stringResource(R.string.update_checking)
        UpdateState.Verifying -> stringResource(R.string.update_verifying)
        else -> stringResource(R.string.update_check)
    }
    val subtitle = when (current) {
        UpdateState.Current -> stringResource(R.string.update_current)
        is UpdateState.Ready -> stringResource(R.string.update_ready, current.release.version)
        is UpdateState.Downloading -> stringResource(if (current.paused) R.string.update_paused else R.string.update_background)
        is UpdateState.Available -> stringResource(R.string.update_available, android.text.format.Formatter.formatShortFileSize(context, current.release.size))
        UpdateState.Error.CHECK -> stringResource(R.string.update_check_failed)
        UpdateState.Error.DOWNLOAD -> stringResource(R.string.update_download_failed)
        UpdateState.Error.INVALID_APK -> stringResource(R.string.update_invalid)
        UpdateState.Error.SIGNATURE -> stringResource(R.string.update_signer)
        else -> stringResource(R.string.update_installed, updater.installedVersion)
    }
    Column {
        SaltSwitchSettingItem(Icons.Outlined.Update, stringResource(R.string.auto_update_check),
            stringResource(R.string.auto_update_summary), automatic, updater::setAutomaticChecks)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        SaltActionSettingItem(Icons.Outlined.SystemUpdate, title, subtitle,
            enabled = current !is UpdateState.Downloading && current != UpdateState.Checking && current != UpdateState.Verifying) {
            when (current) {
                is UpdateState.Available -> updater.download()
                is UpdateState.Ready -> scope.launch {
                    val intent = updater.installIntent() ?: return@launch
                    try {
                        context.startActivity(intent)
                        if (intent.action == Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                            Toast.makeText(context, R.string.update_permission, Toast.LENGTH_LONG).show()
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, R.string.update_no_installer, Toast.LENGTH_LONG).show()
                    } catch (_: SecurityException) {
                        Toast.makeText(context, R.string.update_no_installer, Toast.LENGTH_LONG).show()
                    }
                }
                else -> updater.check()
            }
        }
        if (current is UpdateState.Available) {
            TextButton(onClick = updater::check, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.update_check))
            }
        }
        if (current is UpdateState.Downloading) LinearProgressIndicator(
            progress = { current.percent / 100f }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        if (current is UpdateState.Ready || current is UpdateState.Downloading)
            TextButton(onClick = updater::discard, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(if (current is UpdateState.Ready) R.string.update_discard else R.string.update_cancel))
            }
    }
}
