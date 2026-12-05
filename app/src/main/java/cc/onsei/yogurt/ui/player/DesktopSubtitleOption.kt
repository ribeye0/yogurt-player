package cc.onsei.yogurt.ui.player

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.launch

@Composable
internal fun rememberDesktopSubtitleToggle(): (Boolean) -> Unit {
    val prefs = YogurtApplication.instance.preferencesRepository
    val scope = rememberCoroutineScope()
    return rememberOverlayPermissionToggle { enabled -> scope.launch { prefs.setDesktopSubtitles(enabled) } }
}

@Composable
internal fun rememberOverlayPermissionToggle(save: (Boolean) -> Unit): (Boolean) -> Unit {
    val context = LocalContext.current
    fun permissionHint() {
        Toast.makeText(context, R.string.desktop_subtitles_permission, Toast.LENGTH_LONG).show()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val granted = Settings.canDrawOverlays(context)
        save(granted)
        if (!granted) permissionHint()
    }
    return { enabled ->
        if (!enabled || Settings.canDrawOverlays(context)) {
            save(enabled)
        } else {
            try {
                permission.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            } catch (_: ActivityNotFoundException) {
                permissionHint()
            }
        }
    }
}

@Composable
internal fun DesktopSubtitleOption(toggle: (Boolean) -> Unit) {
    val context = LocalContext.current
    val enabled by YogurtApplication.instance.preferencesRepository.desktopSubtitles.collectAsState(initial = false)
    var allowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    LifecycleResumeEffect(context) {
        allowed = Settings.canDrawOverlays(context)
        onPauseOrDispose { }
    }
    val checked = enabled && allowed
    Row(Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = toggle)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.desktop_subtitles), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.desktop_subtitles_hint), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null)
    }
}
