package cc.onsei.yogurt.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import cc.onsei.yogurt.ProgressWakeLock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.dlsite.WorkIdParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val downloads get() = (application as YogurtApplication).downloadManager
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val wake by lazy {
        ProgressWakeLock(this, "Yogurt:DlsiteDownload")
    }
    private val requests = mutableMapOf<Int, String>()
    private var latestStartId = 0
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,
            getString(R.string.dl_notification_title), NotificationManager.IMPORTANCE_LOW))
        scope.launch {
            downloads.tasks.collect { tasks ->
                if (foreground) notifications.notify(ID, notification(tasks))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val id = intent?.getStringExtra(WORK)?.let(WorkIdParser::parse)
        if (id == null) {
            if (requests.isEmpty()) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val transfer = intent.action == START
        if (transfer && !foreground) {
            try {
                startForeground(ID, notification(downloads.tasks.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } catch (_: IllegalStateException) {
                downloads.startDenied(id, intent.getStringExtra(TITLE))
                if (requests.isEmpty()) stopSelfResult(startId)
                return START_NOT_STICKY
            }
            foreground = true
            downloads.onProgress = wake::progress
            wake.start(scope) { stopSelf() }
        }
        val command = when (intent.action) {
            START -> intent.getStringExtra(SOURCE)?.let { downloads.approveSource(id, it) }
                ?: downloads.enqueue(id, intent.getStringExtra(TITLE))
            PAUSE -> downloads.pause(id)
            CANCEL -> downloads.cancel(id)
            else -> {
                if (requests.isEmpty()) stopSelfResult(startId)
                return START_NOT_STICKY
            }
        }
        requests[startId] = id
        scope.launch {
            try {
                command.join()
                if (transfer) downloads.awaitTransfer(id)
            } finally {
                requests.remove(startId)
                // Older commands can finish last. Wait for every writer.
                if (requests.isEmpty()) stopSelfResult(latestStartId)
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(tasks: List<DownloadTask>): Notification {
        val active = tasks.filter { it.status in activeDownloadStatuses }
        val receiving = active.filter { it.status == DownloadStatus.Downloading }
        val bytes = receiving.sumOf { it.bytesDownloaded }
        val knownSize = receiving.isNotEmpty() && receiving.all { it.totalBytes > 0 }
        val total = receiving.sumOf { it.totalBytes }
        val percent = if (knownSize) (100.0 * bytes / total).toInt().coerceIn(0, 100) else 0
        val text = when {
            knownSize -> getString(R.string.dl_notification_progress, percent, DownloadManager.formatFileSize(total))
            bytes > 0 -> getString(R.string.dl_notification_received, DownloadManager.formatFileSize(bytes))
            receiving.isNotEmpty() -> getString(R.string.dl_notification_connecting)
            active.any { it.status == DownloadStatus.Unpacking } -> getString(R.string.dl_notification_importing)
            else -> getString(R.string.dl_notification_connecting)
        }
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(if (active.size > 1) getString(R.string.dl_notification_multiple, active.size)
                else getString(R.string.dl_notification_title))
            .setContentText(text)
            .setProgress(100, percent, !knownSize)
            .setContentIntent(PendingIntent.getActivity(this, ID, open,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSilent(true).setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    override fun onDestroy() {
        downloads.onProgress = null
        requests.values.toSet().forEach { downloads.pause(it) }
        scope.cancel()
        if (foreground) {
            wake.close()
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        super.onDestroy()
    }

    companion object {
        internal const val CHANNEL = "dlsite_downloads"
        private const val ID = 0x444c
        private const val START = "download.start"
        private const val PAUSE = "download.pause"
        private const val CANCEL = "download.cancel"
        private const val WORK = "work"
        private const val TITLE = "title"
        private const val SOURCE = "source"

        internal fun start(context: Context, id: String, title: String? = null, approvedSource: String? = null) {
            val intent = Intent(context, DownloadService::class.java).setAction(START)
                .putExtra(WORK, id).putExtra(TITLE, title).putExtra(SOURCE, approvedSource)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: IllegalStateException) {
                (context.applicationContext as YogurtApplication).downloadManager.startDenied(id, title)
            }
        }

        internal fun pause(context: Context, id: String) {
            context.startService(Intent(context, DownloadService::class.java).setAction(PAUSE).putExtra(WORK, id))
        }

        internal fun cancel(context: Context, id: String) {
            context.startService(Intent(context, DownloadService::class.java).setAction(CANCEL).putExtra(WORK, id))
        }
    }
}
