package cc.onsei.yogurt.translation

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

class JapaneseSubtitlesTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fixture(): File {
        val folder = InstrumentationRegistry.getArguments().getString("japaneseFixture")
        assumeTrue(folder != null)
        return File(folder, "試聽節錄.mp3").also { check(it.isFile) }
    }

    private suspend fun installJapaneseModel(model: TranslationModel) {
        if (model.state.value.ready) return
        withContext(Dispatchers.Main) { model.import(Uri.fromFile(File(app.cacheDir, "fixture-ja-q4.bin"))) }
        assertTrue(withTimeout(120000) { model.state.first { it.ready || it.error } }.ready)
    }

    @Test fun generateSwitchAndRestore() = runBlocking {
        val source = fixture()
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "japanese-test").toFile()
        val uri = Uri.fromFile(source.copyTo(File(root, source.name))).toString()
        val track = Track(id = -System.nanoTime(), workId = "fixture", title = "ASR", fileUri = uri,
            subtitleUri = "content://fixture/original")
        val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:$uri".encodeToByteArray()).toHex()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var visible: List<Cue>? = null
        val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0L }) { visible = it }
        val preferences = app.getSharedPreferences("subtitle-models", 0)
        val priorChoice = preferences.getString("japanese", null)
        try {
            // This reference recording and its comparison model are the original 760M fixtures.
            withTimeout(10000) { engine.batch.state.first { it.ready } }
            withContext(Dispatchers.Main) { engine.selectJapaneseModel(SubtitleModelSpec.JA_760M) }
            installJapaneseModel(engine.modelFor(SubtitleTask.JAPANESE))
            val start = SystemClock.elapsedRealtime()
            withContext(Dispatchers.Main) {
                engine.attach(track)
                assertFalse(engine.state.value.selected)
                engine.selectTask(SubtitleTask.JAPANESE)
                engine.generateInProcess()
            }
            val first = withTimeout(180000) { engine.state.first { it.cues.isNotEmpty() || it.phase == TranslationPhase.ERROR } }
            assertTrue(first.cues.any { cue -> cue.text.any { it in 'ぁ'..'ん' } })
            Log.i("YogurtAsrTest", "firstMs=${SystemClock.elapsedRealtime() - start} first=${first.cues.first()}")
            suspend fun completed(engine: OfflineTranslation) = withTimeout(240000) {
                engine.state.first { it.phase == TranslationPhase.COMPLETE || it.phase == TranslationPhase.ERROR }
                    .also { assertEquals(TranslationPhase.COMPLETE, it.phase) }
            }
            val ja = completed(engine)
            Log.i("YogurtAsrTest", "totalMs=${SystemClock.elapsedRealtime() - start} audioMs=${ja.durationMs} windows=${ja.total} cues=${ja.cues.size}")
            assertTrue(ja.cues.any { "屋上" in it.text })
            assertTrue(ja.cues.all { it.endSeconds > it.startSeconds && it.endSeconds * 1000 <= ja.durationMs + 1 })
            assertTrue(ja.cues.zipWithNext().all { (a, b) -> a.startSeconds <= b.startSeconds })
            assertEquals(listOf(SubtitleSpan(0, ja.durationMs)), ja.ready)
            withContext(Dispatchers.Main) {
                engine.select(false)
                assertNull(visible)
                engine.selectTask(SubtitleTask.CHINESE)
                assertTrue(engine.state.value.cues.isEmpty())
                engine.generateInProcess()
            }
            val partial = withTimeout(180000) { engine.state.first { it.completed > 0 || it.phase == TranslationPhase.ERROR } }
            assertTrue(partial.completed > 0 && (partial.total == 0 || partial.completed < partial.total))
            withContext(Dispatchers.Main) { engine.selectTask(SubtitleTask.JAPANESE) }
            assertEquals(ja.cues, completed(engine).cues)
            withContext(Dispatchers.Main) { engine.selectTask(SubtitleTask.CHINESE) }
            val resume = withTimeout(15000) { engine.state.first { it.completed > 0 } }
            assertEquals(partial.ready, resume.ready)
            withContext(Dispatchers.Main) { engine.generateInProcess() }
            val zh = completed(engine)
            assertNotEquals(ja.cues, zh.cues)
            withContext(Dispatchers.Main) { engine.selectTask(SubtitleTask.JAPANESE) }
            assertEquals(ja.cues, completed(engine).cues)
            val reopened = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0L }) {}
            withContext(Dispatchers.Main) { reopened.attach(track) }
            val restored = completed(reopened)
            assertEquals(SubtitleTask.JAPANESE, restored.task)
            assertTrue(restored.selected)
            assertEquals(ja.cues, restored.cues)
        } finally {
            preferences.edit().putString("japanese", priorChoice).apply()
            scope.coroutineContext.job.cancelAndJoin()
            root.deleteRecursively()
            for (task in SubtitleTask.entries) File(app.noBackupFilesDir, "${task.cacheDirectory}/$key.json").delete()
            app.getSharedPreferences("subtitle-source", 0).edit().remove(key).remove("$key.task").apply()
        }
    }

    @Test fun compareFirstPassageWithUnquantizedModel() = runBlocking {
        val clip = fixture()
        val f16 = File(app.cacheDir, "fixture-ja-f16.bin")
        assumeTrue(f16.isFile)
        val model = TranslationModel(app, this, SubtitleModelSpec.JA_760M)
        installJapaneseModel(model)
        val q4 = model.file
        val pcm = File.createTempFile("asr-reference", ".pcm", app.cacheDir)
        try {
            decodeTrack(app, Uri.fromFile(clip), pcm)
            RandomAccessFile(pcm, "r").use { audio ->
                val window = detectWindows(app, audio).first()
                val samples = audio.samples(window.start, window.end)
                for (file in listOf(f16, q4)) {
                    val handle = NativeWhisper.open(file.path, true)
                    check(handle != 0L)
                    try {
                        val cues = translatedCues(window, checkNotNull(NativeWhisper.decode(handle, samples)))
                        Log.i("YogurtAsrTest", "${file.name}: $cues")
                        assertTrue(cues.size >= 3)
                        assertTrue(cues.all { '�' !in it.text && it.endSeconds > it.startSeconds })
                        val transcript = cues.joinToString("") { it.text }
                        for (phrase in listOf("屋上", "空", "覚えて")) assertTrue(phrase in transcript)
                    } finally {
                        NativeWhisper.close(handle)
                    }
                }
            }
        } finally {
            pcm.delete()
        }
        Unit
    }
}
