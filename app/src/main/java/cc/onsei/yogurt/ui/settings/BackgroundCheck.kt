package cc.onsei.yogurt.ui.settings

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import cc.onsei.yogurt.BuildConfig
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.translation.SubtitleInterruption
import cc.onsei.yogurt.translation.TranslationNotifications

@StringRes
internal fun SubtitleInterruption.messageId() = when (this) {
    SubtitleInterruption.START_DENIED -> R.string.bg_start_denied
    SubtitleInterruption.STALLED -> R.string.bg_stalled
    SubtitleInterruption.TIME_LIMIT -> R.string.bg_timeout
    SubtitleInterruption.SERVICE_STOPPED -> R.string.bg_stopped
    SubtitleInterruption.MEMORY -> R.string.bg_memory
    SubtitleInterruption.CRASH -> R.string.bg_crash
    SubtitleInterruption.NOT_RESPONDING -> R.string.bg_anr
    SubtitleInterruption.USER_STOP -> R.string.bg_user_stop
    SubtitleInterruption.RESOURCE_LIMIT -> R.string.bg_resource
    SubtitleInterruption.APP_CHANGED -> R.string.bg_changed
    SubtitleInterruption.UNKNOWN -> R.string.bg_unknown
}

@Composable
internal fun BackgroundCheckSetting() {
    var open by rememberSaveable { mutableStateOf(false) }
    SaltActionSettingItem(Icons.Outlined.BatterySaver, stringResource(R.string.bg_check),
        stringResource(R.string.bg_summary)) { open = true }
    if (open) {
        val job by YogurtApplication.instance.subtitles.batch.state.collectAsState()
        BackgroundCheckSheet(job.interruption) { open = false }
    }
}

private inline fun readFlag(query: () -> Boolean): Boolean? =
    try { query() } catch (_: RuntimeException) { null }

private fun Context.backgroundRestricted() =
    readFlag { getSystemService(ActivityManager::class.java).isBackgroundRestricted }

// Do not warn simply because the device uses the default battery optimization.
@Composable
internal fun BackgroundRestrictionHint() {
    val context = LocalContext.current
    var restricted by remember { mutableStateOf(false) }
    LifecycleResumeEffect(context) {
        restricted = context.backgroundRestricted() == true
        onPauseOrDispose { }
    }
    if (restricted) {
        TextButton(onClick = { context.openSystemSettings() }) {
            Icon(Icons.Outlined.BatterySaver, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.bg_hint))
        }
    }
}

private fun Context.openSystemSettings(preferred: Intent? = null) {
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri())
    for (intent in listOfNotNull(preferred, details, Intent(Settings.ACTION_SETTINGS))) {
        try {
            startActivity(intent)
            return
        } catch (_: android.content.ActivityNotFoundException) {
            // Some vendors omit individual settings screens.
        } catch (_: SecurityException) {
            // Use the next public settings screen.
        }
    }
    Toast.makeText(this, R.string.bg_open_failed, Toast.LENGTH_LONG).show()
}

private data class BackgroundStatus(val restricted: Boolean?, val exempt: Boolean?, val saver: Boolean?, val notifications: Boolean?)

private fun readStatus(context: Context, notifications: TranslationNotifications): BackgroundStatus {
    val power = context.getSystemService(PowerManager::class.java)
    return BackgroundStatus(
        context.backgroundRestricted(),
        readFlag { power.isIgnoringBatteryOptimizations(context.packageName) },
        readFlag { power.isPowerSaveMode }, readFlag { notifications.enabled() },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackgroundCheckSheet(reason: SubtitleInterruption?, dismiss: () -> Unit) {
    val context = LocalContext.current
    val notifications = YogurtApplication.instance.subtitleNotifications
    var status by remember { mutableStateOf(readStatus(context, notifications)) }
    LifecycleResumeEffect(context) {
        status = readStatus(context, notifications)
        onPauseOrDispose { }
    }
    fun label(value: Boolean?, yes: Int, no: Int) =
        context.getString(when (value) { true -> yes; false -> no; null -> R.string.bg_unavailable })
    val restricted = label(status.restricted, R.string.bg_restricted, R.string.bg_not_restricted)
    val optimization = label(status.exempt, R.string.bg_exempt, R.string.bg_optimized)
    val saver = label(status.saver, R.string.bg_enabled, R.string.bg_disabled)
    val alerts = label(status.notifications, R.string.bg_enabled, R.string.bg_disabled)
    val fields = listOf(R.string.bg_activity to restricted, R.string.bg_optimization to optimization,
        R.string.bg_saver to saver, R.string.bg_notifications to alerts)
    ModalBottomSheet(onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.bg_check), Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.titleLarge)
            if (reason != null) {
                Text(stringResource(reason.messageId()), Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
            SaltActionSettingItem(Icons.Outlined.BatterySaver, stringResource(R.string.bg_activity), restricted) {
                context.openSystemSettings()
            }
            HorizontalDivider()
            SaltActionSettingItem(Icons.Outlined.BatteryChargingFull, stringResource(R.string.bg_optimization), optimization) {
                context.openSystemSettings(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
            HorizontalDivider()
            SaltActionSettingItem(Icons.Outlined.PowerSettingsNew, stringResource(R.string.bg_saver), saver) {
                context.openSystemSettings(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            }
            HorizontalDivider()
            SaltActionSettingItem(Icons.Outlined.Notifications, stringResource(R.string.bg_notifications), alerts) {
                context.openSystemSettings(notifications.settingsIntent())
            }
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.bg_advice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = {
                    val report = buildString {
                        appendLine("Yogurt ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                        appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                        fields.forEach { (name, value) -> appendLine("${context.getString(name)} · $value") }
                        if (reason != null) append(context.getString(reason.messageId()))
                    }.trim()
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Yogurt", report))
                    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.bg_copied, Toast.LENGTH_SHORT).show()
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.bg_copy))
                }
            }
        }
    }
}
