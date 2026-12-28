package cc.onsei.yogurt.download

import android.app.Notification
import android.app.NotificationManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.DownloadRecord
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test

class BackgroundDownloadTest {
    /** Resume two fully received ZIPs through the real service without a DLsite login. */
    @Test fun concurrentArchiveImportsReleaseTheSharedLease() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        assumeTrue(app.packageName.endsWith(".benchmark"))
        val manager = app.downloadManager
        val dao = app.database.downloadDao()
        val root = checkNotNull(app.getExternalFilesDir(null))
        val records = listOf("RJ99999991", "RJ99999992").map { id ->
            check(dao.get(id) == null && !root.resolve("library/$id").exists())
            DownloadRecord(id, id, "Paused", UUID.randomUUID().toString())
        }
        try {
            for (record in records) {
                dao.put(record)
                val dir = root.resolve(".yogurt-downloads/${record.attempt}")
                check(dir.mkdirs())
                ZipOutputStream(dir.resolve("received.zip").outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("01.wav"))
                    val block = ByteArray(65536)
                    repeat(if (record == records.first()) 16 else 512) { zip.write(block) }
                }
            }
            ActivityScenario.launch(ComponentActivity::class.java).use { screen ->
                screen.onActivity { activity ->
                    records.forEach { DownloadService.start(activity, it.workId) }
                    activity.moveTaskToBack(true)
                }
                withTimeout(30_000) {
                    manager.tasks.first { tasks ->
                        records.all { row ->
                            tasks.any { it.workId == row.workId && it.status == DownloadStatus.Completed }
                        }
                    }
                    while (manager.onProgress != null) delay(50)
                }
                for (row in records) assertTrue(root.resolve("library/${row.workId}/01.wav").isFile)
            }
        } finally {
            for (row in records) {
                manager.cancel(row.workId).join()
                app.libraryRepository.findByProduct(row.workId)?.let { app.libraryRepository.deleteWork(it) }
                root.resolve("library/${row.workId}").deleteRecursively()
            }
        }
        Unit
    }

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
