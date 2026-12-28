package cc.onsei.yogurt.translation

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class SubtitleInterruption {
    START_DENIED, TIME_LIMIT, SERVICE_STOPPED, MEMORY, CRASH, NOT_RESPONDING,
    USER_STOP, RESOURCE_LIMIT, APP_CHANGED, UNKNOWN, STALLED
}

// The exit history can include unrelated launches and helper processes. Never infer
// a cause from a current battery setting or from a generic SIGKILL.
internal suspend fun interruptedProcess(context: Context, pid: Int, since: Long): SubtitleInterruption =
    withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 30) return@withContext SubtitleInterruption.UNKNOWN
        val now = System.currentTimeMillis()
        val reason = try {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, pid, 8)
                .filter { it.pid == pid && it.processName == context.packageName && it.timestamp in since..now }
                .minByOrNull { it.timestamp }?.reason
        } catch (_: RuntimeException) { null }
        classifyExit(reason)
    }

internal fun classifyExit(reason: Int?): SubtitleInterruption = when (reason) {
    ApplicationExitInfo.REASON_LOW_MEMORY -> SubtitleInterruption.MEMORY
    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> SubtitleInterruption.CRASH
    ApplicationExitInfo.REASON_ANR -> SubtitleInterruption.NOT_RESPONDING
    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> SubtitleInterruption.USER_STOP
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> SubtitleInterruption.RESOURCE_LIMIT
    ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_PERMISSION_CHANGE,
    ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> SubtitleInterruption.APP_CHANGED
    else -> SubtitleInterruption.UNKNOWN
}
