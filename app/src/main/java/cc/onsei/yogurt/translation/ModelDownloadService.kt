package cc.onsei.yogurt.translation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.*

class ModelDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = mutableMapOf<SubtitleModelSpec, Job>()
    private val models get() = (application as YogurtApplication).subtitles
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val wake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Yogurt:ModelDownload")
    }
    private var latestStart = 0
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,
            getString(R.string.model_downloads), NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        val spec = SubtitleModelSpec.entries.find { it.name == intent?.getStringExtra(MODEL) }
        if (spec == null) {
            if (active.isEmpty()) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!foreground) {
            try {
                startForeground(ID, notification(listOf(spec)), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } catch (_: IllegalStateException) {
                models.modelFor(spec).startDenied()
                stopSelfResult(startId)
                return START_NOT_STICKY
            }
            foreground = true
            wake.acquire()
            scope.launch {
                var last = emptyList<Pair<SubtitleModelSpec, ModelStatus>>()
                while (isActive) {
                    delay(750)
                    val now = active.keys.map { it to models.modelFor(it).state.value }
                    if (now.isNotEmpty() && now != last) notifications.notify(ID, notification(active.keys))
                    last = now
                }
            }
        }
        if (spec !in active) {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try { models.modelFor(spec).receive() }
                finally {
                    active.remove(spec)
                    if (active.isEmpty()) stopSelfResult(latestStart)
                }
            }
            active[spec] = job
            job.start()
        }
        return START_NOT_STICKY
    }

    private fun notification(specs: Collection<SubtitleModelSpec>): android.app.Notification {
        val total = specs.sumOf { it.bytes }
        val percent = (specs.sumOf { it.bytes * (models.modelFor(it).state.value.percent ?: 0) } / total).toInt()
        val open = Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_DOWNLOADS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val text = if (specs.size == 1 && models.modelFor(specs.first()).state.value.download == ModelDownloadPhase.Verifying)
            getString(R.string.model_verifying) else getString(R.string.dl_notification_progress, percent,
                String.format(resources.configuration.locales[0], "%.1f MiB", total / 1048576.0))
        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(getString(R.string.model_downloads))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setProgress(100, percent, false)
            .setContentIntent(PendingIntent.getActivity(this, ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setSilent(true).setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false).build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    override fun onDestroy() {
        scope.cancel()
        if (foreground) {
            if (wake.isHeld) wake.release()
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        super.onDestroy()
    }

    companion object {
        private const val ID = 0x4d44
        private const val CHANNEL = "model_downloads"
        private const val MODEL = "model"
        internal fun start(context: Context, spec: SubtitleModelSpec) {
            ContextCompat.startForegroundService(context,
                Intent(context, ModelDownloadService::class.java).putExtra(MODEL, spec.name))
        }
    }
}
