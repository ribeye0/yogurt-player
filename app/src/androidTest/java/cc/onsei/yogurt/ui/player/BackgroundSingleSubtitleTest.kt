package cc.onsei.yogurt.ui.player

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.translation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class BackgroundSingleSubtitleTest {
    @Test fun transcribesOriginalWhileScreenIsOff() = verify(SubtitleTask.JAPANESE, "ja")
    @Test fun translatesOriginalWhileScreenIsOff() = verify(SubtitleTask.CHINESE, "zh")

    private fun verify(task: SubtitleTask, language: String) = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val app = inst.targetContext.applicationContext as YogurtApplication
        val fixture = File(app.cacheDir, "background-speech.wav")
        assumeTrue(fixture.isFile && app.subtitles.modelFor(task).state.value.ready)
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "batch-switch").toFile()
        val work = Work("switch-${System.nanoTime()}", "Fixture", localPath = root.path)
        val a = Track(-System.nanoTime(), work.id, "A", Uri.fromFile(fixture.copyTo(File(root, "a.wav"))).toString())
        val b = a.copy(id = a.id - 1, title = "B", fileUri = Uri.fromFile(fixture.copyTo(File(root, "b.wav"))).toString())
        val engine = app.subtitles
        val power = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
        }
        scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
        shell("input keyevent 224")
        val manager = withContext(Dispatchers.Main) { app.playbackManager }
        try {
            app.database.workDao().insertWork(work)
            app.database.trackDao().insertTracks(listOf(a, b))
            withTimeout(15000) { while (manager.controller == null || manager.rememberProgress.value == null) delay(30) }
            withContext(Dispatchers.Main) { manager.playWork(work, listOf(a, b), startPositionMs = 32000L) }
            withTimeout(5000) { manager.playerState.first { it.currentTrack?.id == a.id && it.isPlaying } }
            val start = android.os.SystemClock.elapsedRealtime()
            withContext(Dispatchers.Main) { engine.requestSubtitles(work, a, task, null) }
            withTimeout(60000) { engine.state.first { it.task == task && it.cues.isNotEmpty() } }
            val firstCueMs = android.os.SystemClock.elapsedRealtime() - start
            withContext(Dispatchers.Main) { manager.skipToNext() }
            withTimeout(5000) { manager.playerState.first { it.currentTrack?.id == b.id } }
            scenario.onActivity { it.setTurnScreenOn(false) }
            if (power.isInteractive) shell("input keyevent KEYCODE_POWER")
            withTimeout(8000) { while (power.isInteractive) delay(50) }
            assertTrue(engine.batch.state.value.running)
            val result = withTimeout(240000) { engine.batch.state.first { it.phase == BatchPhase.FINISHED } }
            val finishedMs = android.os.SystemClock.elapsedRealtime() - start
            assertFalse(power.isInteractive)
            assertTrue(result.failures.toString(), result.failures.isEmpty())
            assertTrue(result.exportPending.toString(), result.exportPending.isEmpty())
            assertTrue(File(root, "sub/a.wav.$language.vtt").readText().contains("-->"))
            assertEquals(SavedSubtitleProgress.COMPLETE, engine.savedProgress(a, task))
            assertFalse(File(root, "sub/b.wav.$language.vtt").exists())
            assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
            assertEquals(b.id, manager.playerState.value.currentTrack?.id)
            inst.sendStatus(0, android.os.Bundle().apply {
                putString("stream", "\nSingleSubtitle $language firstCueMs=$firstCueMs completeMs=$finishedMs\n")
            })
        } finally {
            shell("input keyevent 224")
            withContext(Dispatchers.Main) {
                manager.controller?.pause()
                manager.controller?.clearMediaItems()
                if (engine.batch.state.value.workId == work.id) engine.batch.pause()
            }
            if (engine.batch.state.value.workId == work.id) engine.batch.discard().join()
            app.database.workDao().deleteWork(work)
            scenario.close()
            root.deleteRecursively()
        }
        Unit
    }
}
