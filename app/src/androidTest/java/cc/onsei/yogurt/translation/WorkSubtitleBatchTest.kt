package cc.onsei.yogurt.translation

import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.activity.ComponentActivity
import android.app.ActivityManager
import cc.onsei.yogurt.playback.PlaybackService
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.subtitle.Cue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WorkSubtitleBatchTest {
    /** A short Japanese speech recording and both installed models exercise the actual foreground service. */
    @Test fun processBothLanguagesResumeAndSkip() = runBlocking {
        val path = InstrumentationRegistry.getArguments().getString("batchFixture")
        assumeNotNull(path)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val root = Files.createTempDirectory(app.filesDir.toPath(), "batch-test").toFile()
        val work = Work(id = root.name, title = "Batch test")
        fun track(n: Int, name: String) = Track(id = -System.nanoTime(), workId = work.id, title = name, trackNumber = n,
            fileUri = Uri.fromFile(File(root, "$name.mp3")).toString())
        val skipped = track(1, "complete")
        val broken = track(2, "unreadable")
        val speech = track(3, "speech")
        val tracks = listOf(speech, skipped, broken)
        File(requireNotNull(path)).copyTo(File(root, "speech.mp3"))
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        val engine = withContext(Dispatchers.Main) { app.subtitles }
        val batch = engine.batch
        val window = Window(0, 100)
        val savedCue = Cue(0.0, 1.0, "existing")
        val partial = Checkpoint(mutableMapOf(window to listOf(savedCue)))
        try {
            app.database.workDao().insertWork(work)
            app.database.trackDao().insertTracks(tracks)
            for (task in SubtitleTask.entries) {
                val existing = subtitleDirectory(app, Uri.parse(skipped.fileUri), task)!!
                val output = subtitleDirectory(app, Uri.parse(speech.fileUri), task)!!
                val completed = GeneratedVtt.encode(task, partial.copy(complete = true, plan = listOf(window), durationMs = 1000))
                existing.write(completed)
                output.write(GeneratedVtt.encode(task, partial))
                assertEquals(setOf(skipped.id), engine.completedTracks(tracks, task))
                withContext(Dispatchers.Main) { batch.start(work, tracks, task) }
                if (task == SubtitleTask.CHINESE) {
                    withTimeout(20000) { batch.state.first { it.currentTitle == speech.title && it.running } }
                    @Suppress("DEPRECATION")
                    val services = app.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
                    assertTrue(services.any { it.service.className == SubtitleBatchService::class.java.name && it.foreground })
                    assertFalse(services.any { it.service.className == PlaybackService::class.java.name })
                    cc.onsei.yogurt.ui.settings.clearMediaCaches(app)
                    withContext(Dispatchers.Main) { batch.pause() }
                    assertEquals(BatchPhase.PAUSED, batch.state.value.phase)
                    withContext(Dispatchers.Main) { batch.resume().join() }
                }
                val finished = withTimeout(180000) { batch.state.first { it.phase == BatchPhase.FINISHED || it.phase == BatchPhase.START_FAILED } }
                assertEquals(BatchPhase.FINISHED, finished.phase)
                assertEquals(3, finished.processed)
                assertEquals(listOf(broken.title), finished.failures)
                assertTrue(finished.exportPending.isEmpty())
                assertEquals(completed, existing.read())
                val result = GeneratedVtt.decode(task, requireNotNull(output.read()))
                assertEquals(setOf(skipped.id, speech.id), engine.completedTracks(tracks, task))
                assertTrue(result.complete)
                assertEquals(listOf(savedCue), result.windows[window])
                assertTrue(result.cues().size > 1)
                withContext(Dispatchers.Main) { batch.discard().join() }
            }
        } finally {
            withContext(Dispatchers.Main) { batch.pause() }
            withContext(Dispatchers.Main) { batch.discard().join() }
            app.database.workDao().deleteWork(work)
            scenario.close()
            for (item in tracks) for (task in SubtitleTask.entries) {
                TranslationCache(File(app.noBackupFilesDir, "${task.cacheDirectory}/${subtitleKey(item)}.json")).delete()
            }
            root.deleteRecursively()
        }
        Unit
    }
}
