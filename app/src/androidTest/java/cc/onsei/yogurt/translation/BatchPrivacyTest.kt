package cc.onsei.yogurt.translation

import android.app.Notification
import android.app.NotificationManager
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.util.UUID

class BatchPrivacyTest {
    @Test fun toggleDuringForegroundBatch() = runBlocking {
        val path = InstrumentationRegistry.getArguments().getString("privacyFixture")
        assumeNotNull(path)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val dir = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "privacy-notification").toFile()
        val audio = File(requireNotNull(path)).copyTo(dir.resolve("audio.mp3"))
        val work = Work(UUID.randomUUID().toString(), "private-work-fixture")
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val original = app.preferencesRepository.isPrivacyMode.first()
        val batch = app.subtitles.batch
        val manager = app.getSystemService(NotificationManager::class.java)
        val task = SubtitleTask.CHINESE
        var track: Track? = null
        suspend fun awaitNames(visible: Boolean) = withTimeout(12000) {
            while (true) {
                val extras = manager.activeNotifications.firstOrNull { it.id == 0x535543 }?.notification?.extras
                if (extras != null) {
                    val title = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
                    val text = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                    if (text.contains("0/1") && title.contains(work.title) == visible &&
                        text.contains("private-track-fixture") == visible) break
                }
                delay(50)
            }
        }
        try {
            check(batch.state.first { it.ready }.let { !it.running && !it.resumable })
            app.database.workDao().insertWork(work)
            app.database.trackDao().insertTrack(Track(workId = work.id, title = "private-track-fixture",
                fileUri = Uri.fromFile(audio).toString()))
            track = app.libraryRepository.getTracksForWork(work.id).first().single()
            app.preferencesRepository.setPrivacyMode(true)
            batch.start(work, listOf(track), task).join()
            awaitNames(false)
            app.preferencesRepository.setPrivacyMode(false)
            awaitNames(true)
            app.preferencesRepository.setPrivacyMode(true)
            awaitNames(false)
        } finally {
            if (batch.state.value.workId == work.id) withContext(Dispatchers.Main) { batch.pause(); batch.discard().join() }
            app.preferencesRepository.setPrivacyMode(original)
            app.database.workDao().deleteWork(work)
            track?.let { TranslationCache(File(app.noBackupFilesDir, "${task.cacheDirectory}/${subtitleKey(it)}.json")).delete() }
            scenario.close()
            dir.deleteRecursively()
        }
        Unit
    }
}
