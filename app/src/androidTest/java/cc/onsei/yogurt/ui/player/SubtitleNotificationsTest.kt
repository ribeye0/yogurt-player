package cc.onsei.yogurt.ui.player

import android.app.Notification
import android.app.NotificationManager
import android.net.Uri
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.translation.SubtitleTask
import cc.onsei.yogurt.translation.TranslationCache
import cc.onsei.yogurt.translation.TranslationNotifications
import cc.onsei.yogurt.translation.toHex
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class SubtitleNotificationsTest {
    @get:Rule val compose = createComposeRule()

    /** Opt in on an emulator with both models installed and a local speech fixture.
     * Reset POST_NOTIFICATIONS and its request history first to also exercise the system dialog. */
    @Test fun generateAndStopBothLanguages() {
        val path = InstrumentationRegistry.getArguments().getString("notificationFixture")
        assumeNotNull(path)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as YogurtApplication
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "notification-test").toFile()
        val audio = File(requireNotNull(path)).copyTo(File(root, "test.mp3"))
        val track = Track(id = -System.nanoTime(), workId = "test", title = "Test", fileUri = Uri.fromFile(audio).toString())
        val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:${track.fileUri}".encodeToByteArray()).toHex()
        val player = compose.runOnUiThread { app.playbackManager }
        val engine = player.translation
        val notifications = player.translationNotifications
        val manager = app.getSystemService(NotificationManager::class.java)
        fun progress() = manager.activeNotifications.firstOrNull { it.notification.channelId == TranslationNotifications.CHANNEL }
        fun tap(label: Int) = compose.onNodeWithText(app.getString(label)).performScrollTo().performClick()
        try {
            compose.runOnUiThread { engine.attach(track) }
            compose.setContent { TranslationSheet(engine, notifications, track) {} }
            for (task in SubtitleTask.entries) {
                val japanese = task == SubtitleTask.JAPANESE
                val generate = if (japanese) R.string.asr_generate else R.string.translation_generate
                tap(if (japanese) R.string.subtitle_setup_ja else R.string.subtitle_setup_zh)
                val expectPrompt = notifications.shouldRequestPermission()
                tap(generate)
                if (expectPrompt) {
                    compose.waitUntil(10000) {
                        val window = instrumentation.uiAutomation.rootInActiveWindow
                        window?.findAccessibilityNodeInfosByViewId("com.android.permissioncontroller:id/permission_allow_button")
                            ?.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                    }
                }
                compose.waitUntil(10000) {
                    progress()?.notification?.extras?.getCharSequence(Notification.EXTRA_TITLE) == app.getString(generate)
                }
                val extras = requireNotNull(progress()).notification.extras
                assertTrue(extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE) ||
                    extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0)
                tap(R.string.translation_stop)
                compose.waitUntil(5000) { progress() == null }
            }
        } finally {
            compose.runOnUiThread { engine.attach(null) }
            for (task in SubtitleTask.entries) TranslationCache(File(app.noBackupFilesDir, "${task.cacheDirectory}/$key.json")).delete()
            app.getSharedPreferences("subtitle-source", 0).edit().remove("$key.source").remove("$key.task").apply()
            root.deleteRecursively()
        }
    }
}
