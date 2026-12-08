package cc.onsei.yogurt.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationCompat
import androidx.lifecycle.lifecycleScope
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal fun desktopSubtitlePermissionIntent(context: Context) =
    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

class DesktopSubtitlePermissionActivity : ComponentActivity() {
    private val preferences get() = (application as YogurtApplication).preferencesRepository
    private var launched = false
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        complete()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DesktopSubtitleGrant.clear(this)
        launched = savedInstanceState?.getBoolean("launched") == true
        if (!launched) lifecycleScope.launch {
            if (!preferences.subtitleNotificationShortcut.first()) finish()
            else if (Settings.canDrawOverlays(this@DesktopSubtitlePermissionActivity)) complete()
            else try {
                launched = true
                permission.launch(desktopSubtitlePermissionIntent(this@DesktopSubtitlePermissionActivity))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this@DesktopSubtitlePermissionActivity, R.string.desktop_subtitles_permission, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("launched", launched)
        super.onSaveInstanceState(outState)
    }

    private fun complete() {
        lifecycleScope.launch {
            if (Settings.canDrawOverlays(this@DesktopSubtitlePermissionActivity)) {
                preferences.setDesktopSubtitlesFromNotification(true)
            }
            finish()
        }
    }
}

internal object DesktopSubtitleGrant {
    private const val CHANNEL = "desktop_subtitle_permission"
    private const val ID = 0x445350
    var useMediaCard = false
        private set

    private fun entry(context: Context): PendingIntent = PendingIntent.getActivity(context, ID,
        Intent(context, DesktopSubtitlePermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE)

    fun request(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.desktop_subtitles),
            NotificationManager.IMPORTANCE_DEFAULT))
        // Media controls remain accessible when ordinary notifications are blocked.
        if (!manager.areNotificationsEnabled() || manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            useMediaCard = true
            Toast.makeText(context, R.string.desktop_subtitles_tap_notification, Toast.LENGTH_LONG).show()
            return
        }
        val grant = entry(context)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_translation_progress)
            .setContentTitle(context.getString(R.string.desktop_subtitles))
            .setContentText(context.getString(R.string.desktop_subtitles_permission))
            .setContentIntent(grant)
            .addAction(0, context.getString(R.string.desktop_subtitles_grant), grant)
            .setOnlyAlertOnce(true).setAutoCancel(true).build()
        manager.notify(ID, notification)
    }

    fun clear(context: Context) {
        useMediaCard = false
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
