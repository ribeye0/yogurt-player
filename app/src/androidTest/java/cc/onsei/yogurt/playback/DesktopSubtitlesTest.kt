package cc.onsei.yogurt.playback

import android.content.Intent
import android.provider.Settings
import android.view.inspector.WindowInspector
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.translation.SubtitleSource
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class DesktopSubtitlesTest {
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
        val initial = app.preferencesRepository.desktopSubtitles.first()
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
        try {
            app.preferencesRepository.setDesktopSubtitles(true)
            withContext(Dispatchers.Main) { manager.playWork(work, tracks) }
            withTimeout(10_000) { manager.playerState.first { it.isPlaying && it.activeCueIndex == 0 } }
            caption(null)
            scenario.onActivity { it.startActivity(Intent(Settings.ACTION_SETTINGS)) }
            caption("A opening")
            caption("A second")
            withContext(Dispatchers.Main) { manager.controller!!.seekTo(26_000) }
            caption(null)
            withContext(Dispatchers.Main) { manager.controller!!.seekTo(36_000) }
            caption("A ending")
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
            instrumentation.uiAutomation.executeShellCommand("am start -n cc.onsei.yogurt/.MainActivity").use {
                android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
            }
            caption(null)
            assertTrue(manager.playerState.value.isPlaying)
        } finally {
            app.preferencesRepository.setDesktopSubtitles(initial)
            withContext(Dispatchers.Main) { manager.controller?.stop() }
            scenario.close()
            app.libraryRepository.deleteWork(work)
            root.deleteRecursively()
        }
        Unit
    }
}
