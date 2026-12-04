package cc.onsei.yogurt.download

import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test

class BackgroundDownloadTest {
    /** Opt in with a signed-in emulator, an owned work and notification permission granted. */
    @Test fun downloadAdvancesAndImportsAfterLeavingActivity() = runBlocking {
        val work = InstrumentationRegistry.getArguments().getString("backgroundDownloadWork")
        assumeNotNull(work)
        val id = requireNotNull(work)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as YogurtApplication
        val downloads = app.downloadManager
        val system = app.getSystemService(NotificationManager::class.java)
        fun progressNotification() = system.activeNotifications.firstOrNull {
            it.notification.channelId == DownloadService.CHANNEL
        }?.notification
        check(app.database.downloadDao().get(id) == null) { "Choose a work without an existing download task" }
        ActivityScenario.launch(MainActivity::class.java).use { screen ->
            screen.onActivity { DownloadService.start(it, id) }
            withTimeout(60000) {
                downloads.tasks.first { tasks -> tasks.any { it.workId == id && it.status == DownloadStatus.Downloading } }
            }
            screen.onActivity { assertTrue(it.moveTaskToBack(true)) }
            val backgroundBytes = downloads.tasks.value.single { it.workId == id }.bytesDownloaded
            var seenPercent = 0
            withTimeout(90000) {
                while (true) {
                    val task = downloads.tasks.value.single { it.workId == id }
                    check(task.status in activeDownloadStatuses) { "Unexpected state: ${task.status} / ${task.issue}" }
                    val n = progressNotification()
                    seenPercent = n?.extras?.getInt(Notification.EXTRA_PROGRESS) ?: 0
                    if (n != null && n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0 &&
                        seenPercent > 0 && task.bytesDownloaded > backgroundBytes) break
                    delay(100)
                }
            }
            val result = withTimeout(300000) {
                downloads.tasks.first { tasks -> tasks.any { it.workId == id && it.status !in activeDownloadStatuses } }
                    .single { it.workId == id }
            }
            assertEquals("Download issue: ${result.issue}", DownloadStatus.Completed, result.status)
            assertTrue(app.libraryRepository.getTracksForWork(id).first().isNotEmpty())
            withTimeout(10000) { while (progressNotification() != null) delay(100) }
            instrumentation.sendStatus(0, android.os.Bundle().apply {
                putLong("archiveBytes", result.totalBytes)
                putInt("backgroundNotificationPercent", seenPercent)
            })
        }
    }
}
