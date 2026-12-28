package cc.onsei.yogurt.translation

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cc.onsei.yogurt.R

class TranslationNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    private val preferences = context.getSharedPreferences("subtitle-notifications", Context.MODE_PRIVATE)

    init {
        manager.createNotificationChannel(NotificationChannel(CHANNEL,
            context.getString(R.string.translation_notification), NotificationManager.IMPORTANCE_LOW))
    }

    fun needsPermission() = Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
        Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun shouldRequestPermission() = needsPermission() && !preferences.getBoolean("requested", false)

    fun markPermissionRequested() = preferences.edit().putBoolean("requested", true).apply()

    fun enabled() = !needsPermission() && manager.areNotificationsEnabled() &&
        manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE

    fun settingsIntent(): Intent {
        val settings = if (manager.areNotificationsEnabled() && !needsPermission()) {
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        }
        return settings.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }

    fun update(status: TranslationStatus) {
        if (!status.running) {
            manager.cancel(ID)
            return
        }
        if (!enabled()) return

        val preparing = status.phase == TranslationPhase.PREPARING
        val message = if (preparing) context.getString(R.string.translation_timeline_preparing)
            else if (status.total == 0) context.getString(R.string.translation_generating)
            else context.resources.getQuantityString(R.plurals.translation_progress, status.total, status.completed, status.total)
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_translation_progress)
            .setContentTitle(context.getString(if (status.task == SubtitleTask.JAPANESE) R.string.asr_generate else R.string.translation_generate))
            .setContentText(message)
            .setProgress(status.total, status.completed, preparing || status.total == 0)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setOngoing(true)
            .setTimeoutAfter(30 * 60_000L)
        if (launch != null) notification.setContentIntent(PendingIntent.getActivity(context, ID, launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        manager.notify(ID, notification.build())
    }

    companion object {
        const val CHANNEL = "subtitle_translation"
        private const val ID = 0x535542
    }
}
