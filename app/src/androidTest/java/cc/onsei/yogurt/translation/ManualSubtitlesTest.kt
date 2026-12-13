package cc.onsei.yogurt.translation

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class ManualSubtitlesTest {
    @Test fun importsAreBoundToTheOriginalTrackAndOnlyValidReplacementsAreSaved() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val engine = OfflineTranslation(app, scope, app.database)
        val folder = File(app.cacheDir, "manual-test-${System.nanoTime()}").apply { mkdirs() }
        val a = Track(id = -System.nanoTime(), title = "A", workId = "test",
            fileUri = Uri.fromFile(File(folder, "a.mp3")).toString(), subtitleUri = "content://example/official")
        val b = a.copy(id = a.id - 1, title = "B", fileUri = Uri.fromFile(File(folder, "b.mp3")).toString(), subtitleUri = null)
        val key = subtitleKey(a)
        val resolver = app.contentResolver
        val uris = mutableListOf<Uri>()
        fun document(name: String, text: String): Uri {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            }
            return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!.also { uri ->
                uris.add(uri)
                resolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(text) }
            }
        }
        suspend fun load(uri: Uri): Boolean {
            val result = CompletableDeferred<Boolean>()
            withContext(Dispatchers.Main) { engine.importManualSubtitle(key, uri) { result.complete(it) } }
            return withTimeout(10000) { result.await() }
        }
        suspend fun attach(track: Track?) = withContext(Dispatchers.Main) { engine.attach(track) }
        suspend fun restored() = withTimeout(5000) {
            engine.state.first { it.source == SubtitleSource.MANUAL && it.manual != null }
        }
        try {
            val vtt = document("alpha.vtt", "WEBVTT\n\n00:01.000 --> 00:03.000\nFirst")
            val srt = document("beta.srt", "1\n00:00:03,250 --> 00:00:06,900\nSecond")
            val lrc = document("third.lrc", "[ar:Yogurt]\n[00:02.500]第三句\n[00:04]")
            val invalid = document("invalid.srt", "no captions")
            attach(a)
            // The queue advanced while DocumentsUI was open.
            attach(b)
            assertTrue(load(vtt))
            assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
            assertNull(engine.state.value.manual)
            attach(a)
            assertEquals("First", restored().displayCues!!.single().text)
            withContext(Dispatchers.Main) { engine.selectSource(SubtitleSource.SUPPLIED) }
            assertNull(engine.state.value.displayCues)
            assertTrue(load(srt))
            assertFalse(load(invalid))
            val large = document("large.srt", "")
            resolver.openOutputStream(large)!!.use { stream ->
                val block = ByteArray(1024 * 1024)
                repeat(16) { stream.write(block) }
                stream.write(1)
            }
            assertFalse(load(large))
            resolver.delete(srt, null, null)
            attach(null)
            attach(a)
            val cue = restored().displayCues!!.single()
            assertEquals("Second", cue.text)
            assertEquals(3.25, cue.startSeconds, 0.00001)
            withContext(Dispatchers.Main) { engine.setManualOffset(-100) }
            assertEquals(3.15, engine.state.value.displayCues!!.single().startSeconds, 0.00001)
            attach(b)
            attach(a)
            assertEquals(-100, restored().manual!!.offsetMs)
            assertTrue(load(vtt))
            assertEquals(0, engine.state.value.manual!!.offsetMs)
            val replacement = document("beta.srt", "1\n00:00:03,250 --> 00:00:06,900\nSecond")
            assertTrue(load(replacement))
            assertEquals(-100, engine.state.value.manual!!.offsetMs)
            withContext(Dispatchers.Main) { engine.setManualOffset(0) }
            assertEquals(3.25, engine.state.value.displayCues!!.single().startSeconds, 0.00001)
            assertTrue(load(lrc))
            resolver.delete(lrc, null, null)
            attach(b)
            attach(a)
            assertEquals(cc.onsei.yogurt.subtitle.Cue(2.5, 4.0, "第三句"), restored().displayCues!!.single())
            val result = CompletableDeferred<ScriptSaveResult>()
            withContext(Dispatchers.Main) {
                engine.setManualOffset(300)
                val current = engine.state.value
                engine.editScript(a, current, current.displayCues!!, mapOf(0 to "修訂"),
                    { error("Wrong source") }, { error("Wrong source") }) { result.complete(it) }
            }
            assertEquals(ScriptSaveResult.SAVED, withTimeout(5000) { result.await() })
            attach(b)
            attach(a)
            val revised = restored().displayCues!!.single()
            assertEquals("修訂", revised.text)
            assertEquals("第三句", revised.originalText)
            assertEquals(2.8, revised.startSeconds, 0.00001)
            assertTrue(load(vtt))
            assertEquals("First", engine.state.value.displayCues!!.single().text)
            withContext(Dispatchers.Main) { engine.selectSource(SubtitleSource.HIDDEN) }
            attach(b)
            attach(a)
            assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            uris.forEach { resolver.delete(it, null, null) }
            File(app.noBackupFilesDir, "manual-subtitles/$key").delete()
            cc.onsei.yogurt.data.repository.SubtitleRevisions(app).delete(key)
            app.getSharedPreferences("subtitle-source", 0).edit().remove("$key.manual").remove("$key.source").apply()
            folder.deleteRecursively()
        }
    }
}
