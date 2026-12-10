package cc.onsei.yogurt.translation

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class OfflineTranslationTest {
    @Test fun subtitleDefaultsFollowSuppliedFileAndRespectSavedChoices() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val engine = OfflineTranslation(app, scope, app.database)
        val audio = Track(id = -System.nanoTime(), workId = "test", title = "Track", fileUri = "content://test/track")
        val supplied = audio.copy(subtitleUri = "content://test/track.vtt")
        val key = subtitleKey(audio)
        val preferences = app.getSharedPreferences("subtitle-source", 0)
        try {
            withContext(Dispatchers.Main) {
                engine.attach(audio)
                assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
                engine.attach(supplied)
                assertEquals(SubtitleSource.SUPPLIED, engine.state.value.source)
                engine.selectSource(SubtitleSource.HIDDEN)
                engine.attach(null)
                engine.attach(supplied)
                assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
                engine.selectTask(SubtitleTask.JAPANESE)
                engine.attach(null)
                engine.attach(audio)
                assertEquals(SubtitleSource.GENERATED, engine.state.value.source)
                assertEquals(SubtitleTask.JAPANESE, engine.state.value.task)

                engine.attach(null)
                preferences.edit().remove("$key.source").putBoolean(key, true).apply()
                engine.attach(audio)
                assertEquals(SubtitleSource.GENERATED, engine.state.value.source)
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            preferences.edit().remove(key).remove("$key.source").remove("$key.task").apply()
        }
    }

    /** Opt-in test with a local GGML model and a Japanese listening fixture. */
    @Test fun importTranslatePauseResumeAndReload() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as YogurtApplication
        val args = InstrumentationRegistry.getArguments()
        val folder = args.getString("translationFixture")?.let(::File)
        assumeTrue(folder?.isDirectory == true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "translation-test").toFile()
        val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0L }) {}
        try {
            if (!engine.model.state.value.ready) {
                val model = File(app.cacheDir, "fixture-model.bin")
                assertTrue(model.isFile)
                withContext(Dispatchers.Main) { engine.model.import(Uri.fromFile(model)) }
                assertTrue(withTimeout(120000) { engine.model.state.first { it.ready || it.error } }.ready)
            }
            val clip = File(folder, "試聽節錄.mp3").copyTo(File(root, "試聽節錄.mp3"))
            val full = File(folder, "完整音軌.mp3")
            check(clip.isFile && full.isFile)
            // Unique test identities keep repeated runs independent of the user's library and cached subtitles.
            val track = Track(id = -System.nanoTime(), workId = "fixture", title = "Clip",
                fileUri = Uri.fromFile(clip).toString())
            val original = track.copy(id = track.id - 1, fileUri = Uri.fromFile(full).toString(),
                subtitleUri = Uri.fromFile(File(folder, "完整音軌.mp3.vtt")).toString())
            withContext(Dispatchers.Main) {
                engine.attach(track)
                engine.selectTask(SubtitleTask.CHINESE)
                engine.generateInProcess()
            }
            val first = withTimeout(120000) { engine.state.first { it.completed > 0 || it.phase == TranslationPhase.ERROR } }
            assertTrue("The first window should have Japanese-to-Chinese output", first.cues.any { cue -> cue.text.any { it in '一'..'龥' } })
            assertTrue(first.total == 0 || first.completed < first.total)
            assertTrue(first.ready.any { it.startMs <= first.cues.first().startSeconds * 1000 &&
                it.endMs >= first.cues.first().endSeconds * 1000 })
            withContext(Dispatchers.Main) {
                engine.stop()
                engine.attach(original)
                assertFalse(engine.state.value.selected)
                engine.attach(track)
            }
            val resumed = withTimeout(15000) { engine.state.first { it.completed > 0 } }
            assertEquals(first.total, resumed.total)
            assertEquals(first.ready, resumed.ready)
            withContext(Dispatchers.Main) { engine.generateInProcess() }
            val finished = withTimeout(180000) { engine.state.first { it.phase in setOf(TranslationPhase.COMPLETE, TranslationPhase.ERROR) } }
            assertEquals(TranslationPhase.COMPLETE, finished.phase)
            assertEquals(finished.total, finished.completed)
            val reopened = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0L }) {}
            withContext(Dispatchers.Main) { reopened.attach(track) }
            val restored = withTimeout(10000) { reopened.state.first { it.phase == TranslationPhase.COMPLETE } }
            assertEquals(finished.cues, restored.cues)
            assertEquals(listOf(SubtitleSpan(0, restored.durationMs)), restored.ready)
            assertTrue(restored.cues.zipWithNext().all { (a, b) -> a.startSeconds <= b.startSeconds })
            val player = withContext(Dispatchers.Main) { app.playbackManager }
            withTimeout(10000) {
                while (!withContext(Dispatchers.Main) { player.controller != null }) delay(50)
            }
            withContext(Dispatchers.Main) {
                player.playWork(Work(id = "fixture", title = "Fixture"), listOf(track, original))
                player.controller?.pause()
            }
            val playing = withTimeout(10000) { player.playerState.first { it.cues.isNotEmpty() } }
            assertEquals(restored.cues, playing.cues)
            withContext(Dispatchers.Main) {
                player.seekTo((playing.cues.first().startSeconds * 1000).toLong() + 1)
                assertEquals(0, player.playerState.value.activeCueIndex)
                player.playWork(Work(id = "fixture", title = "Fixture"), listOf(original))
                player.controller?.pause()
            }
            val supplied = withTimeout(10000) { player.playerState.first { it.cues.isNotEmpty() } }
            assertFalse(player.translation.state.value.selected)
            assertNotEquals(restored.cues, supplied.cues)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            root.deleteRecursively()
        }
    }
}
