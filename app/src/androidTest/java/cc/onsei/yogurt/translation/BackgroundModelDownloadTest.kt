package cc.onsei.yogurt.translation

import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class BackgroundModelDownloadTest {
    /** Requires internet access, notification permission, and a clean test device. */
    @Test fun downloadContinuesInBackgroundAndResumesFromSavedProgress() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveModelDownload") == "true")
        val app = inst.targetContext.applicationContext as YogurtApplication
        val spec = SubtitleModelSpec.JA_51M_Q6_K
        val model = withContext(Dispatchers.Main) { app.subtitles.modelFor(spec) }
        assumeTrue(!model.state.value.ready && model.state.value.download == null)
        val preferences = app.preferencesRepository
        val originalRate = preferences.downloadRateMiB.first()
        val notifications = app.getSystemService(NotificationManager::class.java)
        suspend fun waitForProgress(minimum: Int) = withTimeout(90000) {
            model.state.first {
                check(!it.error) { "Download failed at ${it.percent}%" }
                (it.percent ?: 0) >= minimum
            }
        }
        try {
            preferences.setDownloadRateMiB(1.0)
            ActivityScenario.launch(MainActivity::class.java).use { screen ->
                screen.onActivity { model.download(spec.huggingFaceUrl) }
                waitForProgress(2)
                screen.onActivity { assertTrue(it.moveTaskToBack(true)) }
                val leftAt = model.state.value.percent!!
                waitForProgress(leftAt + 5)
                assertTrue(notifications.activeNotifications.any {
                    it.notification.channelId == "model_downloads" &&
                        it.notification.flags and Notification.FLAG_FOREGROUND_SERVICE != 0
                })
                withContext(Dispatchers.Main) { model.pause() }
                withTimeout(10000) { model.state.first { it.download == ModelDownloadPhase.Paused } }
            }
            val addedAt = model.downloadAddedAt
            assertTrue(addedAt > 0)
            val saved = model.state.value.percent!!
            assertTrue(saved in 5..95)
            preferences.setDownloadRateMiB(3.0)
            ActivityScenario.launch(MainActivity::class.java).use { screen ->
                screen.onActivity { model.resume() }
                withTimeout(90000) {
                    model.state.first {
                        check(!it.error && (it.percent ?: 0) >= saved) { "Lost saved progress: $it" }
                        (it.percent ?: 0) > saved
                    }
                }
                screen.onActivity { assertTrue(it.moveTaskToBack(true)) }
                withTimeout(180000) { model.state.first { check(!it.error); it.ready } }
                assertEquals(spec.bytes, model.file.length())
                assertEquals(addedAt, model.downloadAddedAt)
                inst.sendStatus(0, android.os.Bundle().apply {
                    putInt("resumedModelPercent", saved)
                    putLong("verifiedModelBytes", model.file.length())
                })
            }
        } finally {
            preferences.setDownloadRateMiB(originalRate)
            withContext(Dispatchers.Main) {
                model.pause()
                withTimeout(10000) {
                    model.state.first { it.download !in setOf(ModelDownloadPhase.Downloading, ModelDownloadPhase.Verifying) }
                }
                if (model.state.value.ready) model.removeInstalled() else model.discard()
            }
            withTimeout(10000) { model.state.first { it.download == null && !it.removing } }
        }
    }
}
