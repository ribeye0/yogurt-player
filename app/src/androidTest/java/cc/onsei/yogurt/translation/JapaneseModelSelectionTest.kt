package cc.onsei.yogurt.translation

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class JapaneseModelSelectionTest {
    @Test fun smallModelGeneratesSingleAndBatchJapaneseVtt() =
        checkSingleAndBatch(SubtitleModelSpec.JA_51M, "smallJapaneseFixture", "smallJapaneseModel")

    @Test fun defaultModelGeneratesSingleAndBatchJapaneseVtt() {
        assertEquals(SubtitleModelSpec.JA_51M_Q6_K, SubtitleTask.JAPANESE.defaultModel)
        checkSingleAndBatch(SubtitleModelSpec.JA_51M_Q6_K, "q6JapaneseFixture", "q6JapaneseModel")
    }

    private fun checkSingleAndBatch(spec: SubtitleModelSpec, fixtureArg: String, modelArg: String) = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val fixture = args.getString(fixtureArg)
        assumeNotNull(fixture)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val engine = app.subtitles
        val task = SubtitleTask.JAPANESE
        val oldModel = engine.japaneseModel.value
        val preferences = app.getSharedPreferences("subtitle-models", 0)
        val savedChoice = preferences.getString("japanese", null)
        val batch = engine.batch
        check(withTimeout(10000) { batch.state.first { it.ready } }.phase == BatchPhase.IDLE)
        val scenario = ActivityScenario.launch(ComponentActivity::class.java)
        val folder = Files.createTempDirectory(app.filesDir.toPath(), "asr-model-test").toFile()
        val work = Work(folder.name, folder.name)
        val tracks = listOf("single", "batch").map { name ->
            val audio = File(requireNotNull(fixture)).copyTo(folder.resolve("$name.mp3"))
            Track(id = -System.nanoTime(), workId = work.id, title = name, fileUri = Uri.fromFile(audio).toString())
        }
        fun readVtt(track: Track) = folder.resolve("sub/${track.title}.mp3.ja.vtt").readText()
        fun verify(track: Track) {
            val saved = GeneratedVtt.decode(task, readVtt(track))
            assertTrue(saved.complete)
            assertTrue(saved.cues().any { cue -> cue.text.any { it in 'ぁ'..'ん' } })
            assertTrue(saved.cues().all { it.endSeconds > it.startSeconds && '�' !in it.text })
        }
        try {
            if (savedChoice == null) {
                assertEquals(SubtitleModelSpec.JA_51M_Q6_K, oldModel)
            } else {
                assertEquals(savedChoice, oldModel.name)
            }
            if (spec != oldModel) withContext(Dispatchers.Main) { engine.selectJapaneseModel(spec) }
            val model = engine.modelFor(task)
            assertEquals(spec, model.spec)
            if (!model.state.value.ready) {
                model.import(Uri.fromFile(File(requireNotNull(args.getString(modelArg)))))
                assertTrue(withTimeout(60000) { model.state.first { it.ready || it.error } }.ready)
            }
            app.database.workDao().insertWork(work)
            app.database.trackDao().insertTracks(tracks)
            withContext(Dispatchers.Main) {
                engine.attach(tracks.first())
                engine.selectTask(task)
                engine.generateInProcess()
                engine.selectJapaneseModel(SubtitleModelSpec.JA_760M)
                assertEquals(spec, engine.model.spec)
            }
            val done = withTimeout(120000) { engine.state.first { it.phase in setOf(TranslationPhase.COMPLETE, TranslationPhase.ERROR) } }
            assertEquals(TranslationPhase.COMPLETE, done.phase)
            verify(tracks.first())
            val firstVtt = readVtt(tracks.first())
            withContext(Dispatchers.Main) { batch.start(work, listOf(tracks.last()), task).join() }
            val result = withTimeout(120000) { batch.state.first { it.phase in setOf(BatchPhase.FINISHED, BatchPhase.START_FAILED) } }
            assertEquals(BatchPhase.FINISHED, result.phase)
            assertTrue(result.failures.isEmpty())
            verify(tracks.last())
            withContext(Dispatchers.Main) { engine.selectJapaneseModel(SubtitleModelSpec.JA_760M) }
            assertEquals(tracks.map { it.id }.toSet(), engine.completedTracks(tracks, task))
            assertEquals(firstVtt, readVtt(tracks.first()))
        } finally {
            withContext(Dispatchers.Main) {
                batch.pause()
                batch.discard().join()
                engine.attach(null)
                engine.selectJapaneseModel(oldModel)
            }
            preferences.edit().putString("japanese", savedChoice).apply()
            scenario.close()
            app.database.workDao().deleteWork(work)
            for (track in tracks) {
                TranslationCache(File(app.noBackupFilesDir, "${task.cacheDirectory}/${subtitleKey(track)}.json")).delete()
                app.getSharedPreferences("subtitle-source", 0).edit().remove("${subtitleKey(track)}.task")
                    .remove("${subtitleKey(track)}.source").apply()
            }
            folder.deleteRecursively()
        }
        Unit
    }
}
