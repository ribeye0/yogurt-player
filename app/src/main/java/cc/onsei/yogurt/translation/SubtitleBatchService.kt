package cc.onsei.yogurt.translation

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import cc.onsei.yogurt.ProgressWakeLock
import kotlinx.coroutines.flow.onEach
import androidx.core.app.NotificationCompat
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.combine

class SubtitleBatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val batch get() = (application as YogurtApplication).subtitles.batch
    private var activeRequest = -1L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(REQUEST, -1) ?: -1
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        try {
            startForeground(ID, notification(batch.state.value, privateMode = true), type)
        } catch (_: RuntimeException) {
            batch.startFailed(id)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!batch.isCurrent(id)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        activeRequest = id
        scope.launch {
            val wake = ProgressWakeLock(this@SubtitleBatchService, "Yogurt:SubtitleBatch")
            val updates = launch {
                val preferences = (application as YogurtApplication).preferencesRepository
                combine(batch.state.onEach { wake.progress() }, preferences.isPrivacyMode, ::notification).collect { updated ->
                    if (batch.isCurrent(id)) getSystemService(NotificationManager::class.java).notify(ID, updated)
                }
            }
            try {
                wake.start(this) { batch.interrupted(id, SubtitleInterruption.STALLED) }
                batch.run(id)
            } finally {
                wake.close()
                updates.cancel()
                stopSelfResult(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(state: SubtitleBatchStatus, privateMode: Boolean): android.app.Notification {
        val single = state.total == 1
        val title = getString(when (state.task) {
            SubtitleTask.JAPANESE -> if (single) R.string.subtitle_japanese else R.string.batch_japanese
            SubtitleTask.CHINESE -> if (single) R.string.subtitle_chinese else R.string.batch_chinese
        })
        val progress = buildString {
            append("${state.processed}/${state.total}")
            if (!privateMode && state.currentTitle.isNotBlank()) append(" · ${state.currentTitle}")
            if (state.windowsTotal > 0) append(" · " + resources.getQuantityString(R.plurals.translation_progress, state.windowsTotal, state.windowsDone, state.windowsTotal))
        }
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        return NotificationCompat.Builder(this, TranslationNotifications.CHANNEL)
            .setSmallIcon(R.drawable.ic_translation_progress)
            .setContentTitle(if (privateMode || state.workTitle.isBlank()) title else "$title · ${state.workTitle}")
            .setContentText(progress)
            .apply {
                if (single) setProgress(state.windowsTotal, state.windowsDone, state.windowsTotal == 0)
                else setProgress(state.total, state.processed, false)
            }
            .setSilent(true).setOnlyAlertOnce(true).setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { if (launch != null) setContentIntent(PendingIntent.getActivity(this@SubtitleBatchService, ID,
                launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)) }
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        batch.interrupted(activeRequest, SubtitleInterruption.TIME_LIMIT)
        stopSelf()
    }

    override fun onDestroy() {
        batch.interrupted(activeRequest, SubtitleInterruption.SERVICE_STOPPED)
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        internal fun start(context: android.content.Context, id: Long) {
            androidx.core.content.ContextCompat.startForegroundService(context,
                Intent(context, SubtitleBatchService::class.java).putExtra(REQUEST, id))
        }

        internal const val REQUEST = "batch-request"
        private const val ID = 0x535543
    }
}
