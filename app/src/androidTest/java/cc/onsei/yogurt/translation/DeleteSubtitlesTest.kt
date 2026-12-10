package cc.onsei.yogurt.translation

import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class DeleteSubtitlesTest {
    @Test fun deleteDuringInferenceThenGenerateAgain() = runBlocking {
        val path = InstrumentationRegistry.getArguments().getString("deleteFixture")
        org.junit.Assume.assumeTrue(path != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "delete-test").toFile()
        val source = File(requireNotNull(path))
        val track = Track(id = -System.nanoTime(), workId = "test", title = "Fixture",
            fileUri = android.net.Uri.fromFile(source.copyTo(File(root, source.name))).toString())
        val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:${track.fileUri}".encodeToByteArray()).toHex()
        val file = File(app.noBackupFilesDir, "${SubtitleTask.CHINESE.cacheDirectory}/$key.json")
        var visible: List<Cue>? = null
        val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0 }) { visible = it }
        try {
            withContext(Dispatchers.Main) {
                engine.attach(track)
                engine.generateInProcess()
                engine.selectSource(SubtitleSource.HIDDEN)
            }
            withTimeout(120000) { engine.state.first { it.running && it.completed > 0 } }
            withContext(Dispatchers.Main) {
                assertEquals(emptyList<Cue>(), visible)
                assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
                assertTrue(engine.state.value.cues.isNotEmpty())
            }
            withContext(Dispatchers.Main) { engine.deleteGenerated(track, SubtitleTask.CHINESE) }
            withTimeout(30000) { engine.state.first { it.phase == TranslationPhase.IDLE } }
            assertFalse(file.exists())
            assertTrue(engine.state.value.cues.isEmpty())
            withContext(Dispatchers.Main) { engine.generateInProcess() }
            withTimeout(120000) { engine.state.first { it.cues.isNotEmpty() } }
            assertTrue(file.isFile)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            root.deleteRecursively()
            TranslationCache(file).delete()
            app.getSharedPreferences("subtitle-source", 0).edit().remove(key).remove("$key.source").remove("$key.task").commit()
        }
    }

    @Test fun clearCompletedOrPartialResultsWithoutCrossingTracksOrLanguages() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var visible: List<Cue>? = emptyList()
        val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0 }) { visible = it }
        val track = Track(id = -System.nanoTime(), workId = "test", title = "Test",
            fileUri = "content://test/audio", subtitleUri = "content://test/original.vtt")
        val other = track.copy(id = track.id - 1, subtitleUri = null)
        fun key(t: Track) = MessageDigest.getInstance("SHA-256").digest("${t.id}:${t.fileUri}".encodeToByteArray()).toHex()
        fun path(t: Track, task: SubtitleTask) = File(app.noBackupFilesDir, "${task.cacheDirectory}/${key(t)}.json")
        val first = Window(0, 100)
        fun seed(t: Track, task: SubtitleTask, complete: Boolean) {
            val plan = if (complete) listOf(first) else listOf(first, Window(101, 200))
            TranslationCache(path(t, task)).save(Checkpoint(mutableMapOf(first to listOf(Cue(0.0, 1.0, task.name))),
                complete, plan, 2000))
        }
        suspend fun awaitCues() = withTimeout(5000) { engine.state.first { it.cues.isNotEmpty() } }
        try {
            seed(track, SubtitleTask.CHINESE, true)
            seed(track, SubtitleTask.JAPANESE, false)
            seed(other, SubtitleTask.CHINESE, true)
            withContext(Dispatchers.Main) {
                engine.attach(track)
                engine.selectTask(SubtitleTask.CHINESE)
            }
            awaitCues()
            withContext(Dispatchers.Main) {
                engine.deleteGenerated(other, SubtitleTask.CHINESE)
                engine.deleteGenerated(track, SubtitleTask.JAPANESE)
                assertEquals(TranslationPhase.COMPLETE, engine.state.value.phase)
                engine.deleteGenerated(track, SubtitleTask.CHINESE)
            }
            withTimeout(5000) { engine.state.first { it.phase == TranslationPhase.IDLE } }
            assertFalse(path(track, SubtitleTask.CHINESE).exists())
            assertFalse(engine.state.value.selected)
            assertFalse(engine.state.value.canDelete)
            assertTrue(engine.state.value.ready.isEmpty())
            assertNull(visible)
            withContext(Dispatchers.Main) { engine.selectTask(SubtitleTask.JAPANESE) }
            assertEquals(1, awaitCues().completed)
            withContext(Dispatchers.Main) {
                engine.deleteGenerated(track, SubtitleTask.JAPANESE)
                engine.attach(other)
            }
            assertEquals(SubtitleTask.CHINESE.name, awaitCues().cues.single().text)
            assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
            assertEquals(emptyList<Cue>(), engine.state.value.displayCues)
            assertTrue(path(other, SubtitleTask.CHINESE).isFile)
            assertFalse(path(track, SubtitleTask.JAPANESE).exists())
            withContext(Dispatchers.Main) { engine.deleteGenerated(other, SubtitleTask.CHINESE) }
            withTimeout(5000) { engine.state.first { it.phase == TranslationPhase.IDLE } }
            assertEquals(emptyList<Cue>(), visible)
            assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
            assertFalse(path(other, SubtitleTask.CHINESE).exists())
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            for (t in listOf(track, other)) {
                for (task in SubtitleTask.entries) TranslationCache(path(t, task)).delete()
                app.getSharedPreferences("subtitle-source", 0).edit().remove(key(t)).remove("${key(t)}.source").remove("${key(t)}.task").commit()
            }
        }
    }
}
