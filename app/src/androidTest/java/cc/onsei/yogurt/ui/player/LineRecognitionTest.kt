package cc.onsei.yogurt.ui.player

import android.net.Uri
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.translation.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class LineRecognitionTest {
    @get:Rule val compose = createComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication

    @Test fun noRecognitionForSuppliedSubtitles() {
        val editor = ScriptEditor(1L, false, null) { _, _, _ -> fail() }
        compose.setContent {
            ScriptReaderView(listOf(Cue(0.0, 2.0, "first")), 0, false, {}, editor = editor) {}
        }
        compose.onNodeWithText("first").performSemanticsAction(SemanticsActions.OnLongClick)
        compose.onNodeWithText(app.getString(R.string.script_edit)).assertExists()
        compose.onNodeWithText(app.getString(R.string.line_recognize)).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.line_translate)).assertDoesNotExist()
    }

    @Test fun japaneseSmall() = verify(SubtitleTask.JAPANESE, SubtitleModelSpec.JA_51M_Q6_K)
    @Test fun japaneseLarge() = verify(SubtitleTask.JAPANESE, SubtitleModelSpec.JA_760M)
    @Test fun chineseTranslation() = verify(SubtitleTask.CHINESE, SubtitleModelSpec.CHINESE)

    // Opt-in fixture: a Japanese MP3 with speech at 9–12 seconds and the installed model.
    private fun verify(task: SubtitleTask, spec: SubtitleModelSpec) {
        val audio = File(app.cacheDir, "retry-sample.mp3")
        assumeTrue(audio.isFile && app.subtitles.modelFor(spec).state.value.ready)
        val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        val engine = OfflineTranslation(app, scope, app.database)
        val folder = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "line").toFile()
        val file = audio.copyTo(File(folder, "sample.mp3"))
        val track = Track(-System.nanoTime(), "retry", "sample", Uri.fromFile(file).toString())
        val lines = listOf(Cue(3.0, 6.0, "before"), Cue(9.0, 12.0, "replace me"), Cue(13.0, 15.0, "after"))
        val window = Window(0, 1500)
        val checkpoint = Checkpoint(mutableMapOf(window to lines), true, listOf(window), 19000)
        val output = subtitleDirectory(app, Uri.fromFile(file), task)!!
        val original = GeneratedVtt.encode(task, checkpoint)
        val initialModel = engine.japaneseModel.value
        val request = LineRecognition(engine, track, task)
        val editor = ScriptEditor(track.id, true, null, recognition = request) { snapshot, changes, done ->
            engine.editScript(track, engine.state.value, snapshot, changes, { error("source") }, { error("source") }, done)
        }
        fun button(id: Int) = compose.onNode(hasText(app.getString(id)) and hasClickAction())
        try {
            output.write(original)
            compose.runOnUiThread { engine.attach(track); engine.selectTask(task) }
            compose.waitUntil(10000) { engine.state.value.cues == lines }
            compose.setContent {
                val current by engine.state.collectAsState()
                ScriptReaderView(current.cues, 1, false, {}, editor = editor) {}
            }
            compose.onNodeWithText("replace me").performSemanticsAction(SemanticsActions.OnLongClick)
            button(request.title).performClick()
            if (task == SubtitleTask.JAPANESE) {
                val label = if (spec == SubtitleModelSpec.JA_760M) R.string.asr_760m else R.string.asr_51m_q6_k
                compose.onNodeWithText(app.getString(label)).performScrollTo().performClick()
                compose.onNodeWithText(app.getString(label)).assertIsSelected()
            }
            button(R.string.line_start).performClick()
            compose.waitUntil(120000) {
                listOf(R.string.line_apply, R.string.line_failed, R.string.line_busy, R.string.line_no_speech).any {
                    compose.onAllNodesWithText(app.getString(it)).fetchSemanticsNodes().isNotEmpty()
                }
            }
            assertEquals(original, output.read())
            assertEquals(lines, engine.state.value.cues)
            button(R.string.line_apply).performClick()
            compose.waitUntil(10000) { engine.state.value.cues != lines }
            val edited = engine.state.value.cues
            assertEquals(initialModel, engine.japaneseModel.value)
            assertEquals(lines.first(), edited.first())
            assertEquals(lines.last(), edited.last())
            assertTrue(edited[1].text.isNotBlank())
            assertEquals(lines[1].copy(text = edited[1].text, originalText = "replace me"), edited[1])
            assertEquals(edited, GeneratedVtt.decode(task, output.read()!!).cues())
            compose.onNodeWithText(edited[1].text).performSemanticsAction(SemanticsActions.OnLongClick)
            if (spec == SubtitleModelSpec.JA_51M_Q6_K) {
                // A deterministic retry should not write another revision or alter the original.
                val saved = output.read()
                button(request.title).performClick()
                compose.onNodeWithText(app.getString(R.string.asr_51m_q6_k)).performScrollTo().performClick()
                button(R.string.line_start).performClick()
                compose.waitUntil(120000) {
                    compose.onAllNodesWithText(app.getString(R.string.line_same)).fetchSemanticsNodes().isNotEmpty()
                }
                button(R.string.line_apply).assertDoesNotExist()
                button(R.string.line_start).assertIsNotEnabled()
                compose.onNodeWithText("0 ms").performScrollTo().performClick()
                button(R.string.line_start).assertIsEnabled()
                button(android.R.string.cancel).performClick()
                assertEquals(saved, output.read())
                compose.onNodeWithText(edited[1].text).performSemanticsAction(SemanticsActions.OnLongClick)
            }
            button(R.string.script_restore).performClick()
            button(R.string.script_restore).performClick()
            compose.waitUntil(10000) { engine.state.value.cues == lines }
            assertEquals(lines, GeneratedVtt.decode(task, output.read()!!).cues())
        } finally {
            runBlocking { scope.coroutineContext.job.cancelAndJoin(); engine.discardLocalCopies(listOf(track)) }
            folder.deleteRecursively()
        }
    }
}
