package cc.onsei.yogurt.ui.player

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.translation.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import android.net.Uri
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

class DeleteSubtitlesSheetTest {
    @get:Rule val compose = createComposeRule()

    @Test fun hidePersistsAndDeleteOnlyRemovesChosenLanguage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "hide-subtitles").toFile()
        val audio = File(root, "scene.mp3").also { it.createNewFile() }
        val original = File(root, "scene.srt").also { it.writeText("1\n00:00:00,000 --> 00:00:01,000\nOriginal") }
        val track = Track(id = -System.nanoTime(), workId = "test", title = "scene",
            fileUri = Uri.fromFile(audio).toString(), subtitleUri = Uri.fromFile(original).toString())
        val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:${track.fileUri}".encodeToByteArray()).toHex()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        var visible: List<Cue>? = null
        val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0 }) { visible = it }
        fun tap(label: Int) = compose.onNodeWithText(app.getString(label)).performScrollTo().performClick()
        val window = Window(0, 100)
        try {
            for (task in SubtitleTask.entries) {
                val complete = task == SubtitleTask.CHINESE
                val plan = if (complete) listOf(window) else listOf(window, Window(100, 200))
                val saved = Checkpoint(mutableMapOf(window to listOf(Cue(0.0, 1.0, task.language))), complete, plan, 2000)
                subtitleDirectory(app, Uri.fromFile(audio), task)!!.write(GeneratedVtt.encode(task, saved))
            }
            compose.runOnUiThread { engine.attach(track) }
            compose.setContent { TranslationSheet(engine, TranslationNotifications(app), track) {} }
            tap(R.string.subtitle_setup_ja)
            compose.runOnIdle { assertEquals(SubtitleSource.SUPPLIED, engine.state.value.source) }
            tap(R.string.subtitle_setup_ja)
            tap(R.string.subtitle_chinese)
            compose.waitUntil(5000) { visible?.singleOrNull()?.text == "zh" }
            tap(R.string.translation_supplied)
            compose.runOnIdle { assertNull(visible) }
            tap(R.string.subtitle_hide)
            compose.runOnIdle {
                assertEquals(emptyList<Cue>(), visible)
                engine.attach(null)
                engine.attach(track)
                assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
                assertEquals(emptyList<Cue>(), engine.state.value.displayCues)
            }
            compose.waitUntil(5000) { engine.state.value.canDelete }
            tap(R.string.subtitle_setup_zh)
            tap(R.string.delete_chinese_subtitles)
            compose.onNodeWithText(app.getString(R.string.delete_subtitles_confirm)).performClick()
            compose.waitUntil(5000) { engine.state.value.phase == TranslationPhase.IDLE }
            compose.onNodeWithText(app.getString(R.string.subtitle_chinese)).assertDoesNotExist()
            assertFalse(File(root, "sub/scene.mp3.zh.vtt").exists())
            assertTrue(File(root, "sub/scene.mp3.ja.vtt").isFile)
            assertEquals(SubtitleSource.HIDDEN, engine.state.value.source)
            tap(R.string.subtitle_japanese)
            compose.waitUntil(5000) { visible?.singleOrNull()?.text == "ja" }
            tap(R.string.delete_japanese_subtitles)
            compose.onNodeWithText(app.getString(R.string.delete_subtitles_confirm)).performClick()
            compose.waitUntil(5000) { engine.state.value.phase == TranslationPhase.IDLE }
            assertFalse(File(root, "sub/scene.mp3.ja.vtt").exists())
            assertEquals(SubtitleSource.SUPPLIED, engine.state.value.source)
            assertTrue(original.readText().endsWith("Original"))
        } finally {
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
            root.deleteRecursively()
            for (task in SubtitleTask.entries) TranslationCache(File(app.noBackupFilesDir, "${task.cacheDirectory}/$key.json")).delete()
            app.getSharedPreferences("subtitle-source", 0).edit().remove("$key.source").remove("$key.task").commit()
        }
    }

    @Test fun cancelKeepsSubtitlesAndConfirmRemovesThem() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val track = Track(id = -System.nanoTime(), workId = "test", title = "Test audio", fileUri = "content://test/sheet")
        val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:${track.fileUri}".encodeToByteArray()).toHex()
        val cache = File(app.noBackupFilesDir, "${SubtitleTask.CHINESE.cacheDirectory}/$key.json")
        val window = Window(0, 100)
        TranslationCache(cache).save(Checkpoint(mutableMapOf(window to listOf(Cue(0.0, 1.0, "測試"))),
            true, listOf(window), 1000))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, { 0 }) {}
        val label = app.getString(R.string.delete_chinese_subtitles)
        try {
            compose.runOnUiThread { engine.attach(track) }
            compose.setContent { TranslationSheet(engine, TranslationNotifications(app), track) {} }
            compose.waitUntil(5000) { engine.state.value.phase == TranslationPhase.COMPLETE }
            compose.onNodeWithText(app.getString(R.string.subtitle_japanese)).assertDoesNotExist()
            compose.onNodeWithText(app.getString(R.string.subtitle_chinese)).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.subtitle_setup_ja)).performScrollTo().performClick()
            compose.runOnIdle {
                assertTrue(engine.state.value.selected)
                assertEquals(SubtitleTask.CHINESE, engine.state.value.task)
            }
            compose.onNodeWithText(app.getString(R.string.subtitle_setup_zh)).performScrollTo().performClick()
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(android.R.string.cancel)).performClick()
            assertTrue(cache.isFile)
            compose.onNodeWithText(label).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.delete_subtitles_confirm)).performClick()
            compose.waitUntil(5000) { !cache.exists() && !engine.state.value.canDelete }
            compose.onNodeWithText(label).assertDoesNotExist()
        } finally {
            scope.cancel()
            TranslationCache(cache).delete()
            app.getSharedPreferences("subtitle-source", 0).edit().remove(key).remove("$key.task").commit()
        }
    }
}
