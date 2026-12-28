package cc.onsei.yogurt.playback

import android.app.KeyguardManager
import android.view.accessibility.AccessibilityNodeInfo
import cc.onsei.yogurt.R
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.graphics.Point
import android.provider.Settings
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.data.repository.dataStore
import cc.onsei.yogurt.data.repository.SubtitleTextSize
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.translation.SubtitleSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DesktopSubtitlesTest {
    @Test fun notificationShortcutDefaultsOnAndHonorsExplicitOptOut() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val prefs = app.preferencesRepository
        val shortcut = booleanPreferencesKey("notification_subtitles")
        val overlay = booleanPreferencesKey("desktop_subtitles")
        val original = app.dataStore.data.first()
        try {
            app.dataStore.edit { it.remove(shortcut); it.remove(overlay) }
            assertTrue(prefs.subtitleNotificationShortcut.first())
            assertEquals(false, prefs.desktopSubtitles.first())
            assertTrue(prefs.setDesktopSubtitlesFromNotification(true))
            assertTrue(prefs.desktopSubtitles.first())
            assertTrue(prefs.setDesktopSubtitlesFromNotification(false))
            prefs.setSubtitleNotificationShortcut(false)
            assertEquals(false, prefs.setDesktopSubtitlesFromNotification(true))
            assertEquals(false, prefs.desktopSubtitles.first())
        } finally {
            app.dataStore.edit { settings ->
                for (key in listOf(shortcut, overlay)) {
                    val saved = original[key]
                    if (saved == null) settings.remove(key) else settings[key] = saved
                }
            }
        }
        Unit
    }

    @Test fun captionsFollowBackgroundPlaybackAndDisappearWhenInactive() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as YogurtApplication
        assumeTrue("Enable display over other apps on the test device", Settings.canDrawOverlays(app))
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "overlay").toFile()
        val dataSize = 8_000 * 2 * 60
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(dataSize)
        for (name in listOf("A", "B")) {
            File(root, "$name.wav").outputStream().use { it.write(header.array()); it.write(ByteArray(dataSize)) }
            File(root, "$name.lrc").writeText("[00:00]$name opening\n[00:06]$name second\n[00:25]\n[00:35]$name ending")
        }
        val work = app.libraryRepository.importFromDirectory(app, root).getOrThrow()
        val tracks = app.libraryRepository.getTracksForWork(work.id).first()
        val originalStyle = app.preferencesRepository.subtitleAppearance.first()
        val initial = app.preferencesRepository.desktopSubtitles.first()
        val shortcut = app.preferencesRepository.subtitleNotificationShortcut.first()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val manager = app.playbackManager
        suspend fun caption(expected: String?) = withContext(Dispatchers.Main) {
            withTimeout(10_000) {
                while (true) {
                    val window = WindowInspector.getGlobalWindowViews().filterIsInstance<TextView>()
                        .singleOrNull { it.isAttachedToWindow && it.windowVisibility == android.view.View.VISIBLE }
                    if (expected == window?.text?.toString()) break
                    delay(50)
                }
            }
        }
        fun shell(command: String) {
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use {
                it.readBytes()
            }
        }
        suspend fun tapMediaAction(label: Int) {
            val name = app.getString(label)
            withTimeout(8000) {
                while (true) {
                    val rootNode = instrumentation.uiAutomation.rootInActiveWindow
                    val action = rootNode?.findAccessibilityNodeInfosByText(name)?.firstOrNull {
                        it.packageName == "com.android.systemui" && it.isVisibleToUser
                    }
                    if (action?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) break
                    delay(120)
                }
            }
        }
        suspend fun assertCentered() = withContext(Dispatchers.Main) {
            val overlay = WindowInspector.getGlobalWindowViews().filterIsInstance<TextView>().single { it.isShown }
            val position = IntArray(2)
            overlay.getLocationOnScreen(position)
            val screen = Point()
            @Suppress("DEPRECATION")
            overlay.display.getRealSize(screen)
            assertEquals(screen.x / 2.0, position[0] + overlay.width / 2.0, 1.0)
        }
        try {
            app.preferencesRepository.setDesktopSubtitles(true)
            withContext(Dispatchers.Main) { manager.playWork(work, tracks) }
            withTimeout(10_000) { manager.playerState.first { it.isPlaying && it.activeCueIndex == 0 } }
            caption(null)
            scenario.onActivity { it.startActivity(Intent(Settings.ACTION_SETTINGS)) }
            caption("A opening")
            app.preferencesRepository.setSubtitleTextSize(SubtitleTextSize.LARGE, desktop = true)
            app.preferencesRepository.setDesktopSubtitleTransparency(50)
            withContext(Dispatchers.Main) {
                val expectedPx = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,
                    18f * SubtitleTextSize.LARGE.scale, app.resources.displayMetrics)
                withTimeout(3000) {
                    while (WindowInspector.getGlobalWindowViews().filterIsInstance<TextView>().none {
                        it.isAttachedToWindow && it.windowVisibility == android.view.View.VISIBLE &&
                            it.background.alpha == 128 && kotlin.math.abs(it.textSize - expectedPx) < 0.1f
                    }) delay(25)
                }
            }
            caption("A second")
            val result = CompletableDeferred<cc.onsei.yogurt.translation.ScriptSaveResult>()
            withContext(Dispatchers.Main) {
                val current = manager.playerState.value
                manager.editScript(current.cues, mapOf(current.activeCueIndex to "Corrected line")) { result.complete(it) }
            }
            assertEquals(cc.onsei.yogurt.translation.ScriptSaveResult.SAVED, withTimeout(5000) { result.await() })
            caption("Corrected line")
            assertTrue(File(root, "A.lrc").readText().contains("A second"))
            withContext(Dispatchers.Main) { manager.controller!!.seekTo(26_000) }
            caption(null)
            withContext(Dispatchers.Main) { manager.controller!!.seekTo(36_000) }
            caption("A ending")
            val secure = app.getSystemService(KeyguardManager::class.java).isDeviceSecure
            // A secure device requires an external unlock. Opt in only when a tester is present.
            if (!secure || InstrumentationRegistry.getArguments().getString("testSecureUnlock") == "true") {
                try {
                    shell("input keyevent KEYCODE_SLEEP")
                    caption(null)
                    val lockedAt = withContext(Dispatchers.Main) { manager.controller!!.currentPosition }
                    withTimeout(8000) {
                        while (withContext(Dispatchers.Main) {
                            val player = manager.controller!!
                            !player.isPlaying || player.currentPosition < lockedAt + 2000
                        }) delay(100)
                    }
                } finally {
                    shell("input keyevent KEYCODE_WAKEUP")
                    if (!secure) shell("wm dismiss-keyguard")
                }
                caption("A ending")
            }
            assertCentered()
            if (InstrumentationRegistry.getArguments().getString("testSystemMediaControls") == "true") {
                app.preferencesRepository.setSubtitleNotificationShortcut(true)
                shell("cmd statusbar expand-settings")
                try {
                    tapMediaAction(R.string.desktop_subtitles_hide)
                    caption(null)
                    tapMediaAction(R.string.desktop_subtitles_show)
                } finally {
                    shell("cmd statusbar collapse")
                }
                caption("A ending")
                app.preferencesRepository.setSubtitleNotificationShortcut(false)
                assertTrue(manager.playerState.value.isPlaying)
            }
            withContext(Dispatchers.Main) { manager.controller!!.pause() }
            caption(null)
            withContext(Dispatchers.Main) { manager.controller!!.play() }
            caption("A ending")
            withContext(Dispatchers.Main) { manager.controller!!.seekToNextMediaItem() }
            caption("B opening")
            withContext(Dispatchers.Main) { manager.translation.selectSource(SubtitleSource.HIDDEN) }
            caption(null)
            withContext(Dispatchers.Main) { manager.translation.selectSource(SubtitleSource.SUPPLIED) }
            caption("B opening")
            app.preferencesRepository.setDesktopSubtitles(false)
            caption(null)
            app.preferencesRepository.setDesktopSubtitles(true)
            caption("B opening")
            shell("am start -n ${app.packageName}/${MainActivity::class.java.name}")
            caption(null)
            assertTrue(manager.playerState.value.isPlaying)
        } finally {
            app.preferencesRepository.setSubtitleTextSize(originalStyle.desktop, desktop = true)
            app.preferencesRepository.setDesktopSubtitleTransparency(originalStyle.backgroundTransparency)
            app.preferencesRepository.setSubtitleNotificationShortcut(shortcut)
            app.preferencesRepository.setDesktopSubtitles(initial)
            withContext(Dispatchers.Main) { manager.controller?.stop() }
            scenario.close()
            cc.onsei.yogurt.data.repository.SubtitleRevisions(app).delete(cc.onsei.yogurt.translation.subtitleKey(tracks.first()))
            app.libraryRepository.deleteWork(work)
            root.deleteRecursively()
        }
        Unit
    }
}
