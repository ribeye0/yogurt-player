package cc.onsei.yogurt.ui.player

import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.translation.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModelInstallSheetTest {
    @get:Rule val compose = createComposeRule()

    /** Optional end-to-end check on a fresh emulator. A short spoken WAV goes in cache/quick-test.wav. */
    @Test fun downloadsThenGeneratesForTheOriginalTrack() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveQuickSubtitles") == "true")
        val app = instrumentation.targetContext.applicationContext as YogurtApplication
        val source = File(app.cacheDir, "quick-test.wav")
        require(source.isFile)
        val engine = app.subtitles
        val model = engine.modelFor(SubtitleTask.JAPANESE)
        require(!model.state.value.ready && model.spec == SubtitleModelSpec.JA_51M_Q6_K)
        if (android.os.Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            app.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val work = cc.onsei.yogurt.data.model.Work("quick-test-${System.nanoTime()}", "Quick test")
        val testDir = Files.createTempDirectory(app.cacheDir.toPath(), "quick-test").toFile()
        val audio = source.copyTo(File(testDir, "original.wav"))
        val target = Track(id = -System.nanoTime(), workId = work.id, title = "Original",
            fileUri = Uri.fromFile(audio).toString())
        val other = target.copy(id = target.id - 1, fileUri = Uri.fromFile(File(testDir, "next.wav")).toString())
        runBlocking { app.database.workDao().insertWork(work); app.database.trackDao().insertTracks(listOf(target, other)) }
        try {
            compose.runOnUiThread { engine.attach(target) }
            compose.setContent { TranslationSheet(engine, app.subtitleNotifications, target, work = work) {} }
            compose.onNodeWithText(app.getString(R.string.translation_generate)).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.quick_model, app.getString(R.string.subtitle_chinese),
                SubtitleModelSpec.CHINESE.bytes / 1048576.0, target.title)).assertExists()
            compose.onNodeWithText(app.getString(android.R.string.cancel)).performClick()
            assertNull(engine.modelFor(SubtitleTask.CHINESE).state.value.download)
            compose.onNodeWithText(app.getString(R.string.asr_generate)).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.quick_download)).assertExists()
            compose.onNodeWithText(app.getString(R.string.translation_download)).performClick()
            runBlocking { withTimeout(15000) { engine.batch.state.first { target.id in it.trackIds } } }
            compose.runOnUiThread { engine.attach(other) }
            instrumentation.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
            val result = runBlocking { withTimeout(240000) {
                model.state.first { it.ready || it.error }.also { assertTrue("Model download failed: $it", it.ready) }
                engine.batch.state.first { it.phase == BatchPhase.FINISHED || it.phase == BatchPhase.START_FAILED }
            } }
            assertEquals(BatchPhase.FINISHED, result.phase)
            assertTrue(result.failures.toString(), result.failures.isEmpty())
            assertTrue(File(testDir, "sub/original.wav.ja.vtt").readText().contains("-->"))
            assertFalse(File(testDir, "sub/next.wav.ja.vtt").exists())
        } finally {
            compose.runOnUiThread { engine.attach(null) }
            runBlocking { app.database.workDao().deleteWork(work) }
            testDir.deleteRecursively()
        }
    }

    /** Opt in to downloading the two real model files (about 910 MiB). */
    @Test fun installSelectedModelsFromBothMirrors() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveModelInstall") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(
                app.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        // Run on a fresh test installation: the foreground service installs into the app's real model store.
        val engine = app.subtitles
        assumeTrue(SubtitleTask.entries.all { engine.modelFor(it.defaultModel).state.value == ModelStatus(false) })
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "model-install").toFile()
        val track = Track(id = -1L, workId = "install", title = "Install test",
            fileUri = Uri.fromFile(File(root, "audio.wav").apply { createNewFile() }).toString())
        fun button(label: Int, vararg args: Any) = compose.onNodeWithText(app.getString(label, *args))
        try {
            compose.runOnUiThread {
                engine.selectJapaneseModel(SubtitleTask.JAPANESE.defaultModel)
                engine.attach(track)
            }
            compose.setContent { TranslationSheet(engine, app.subtitleNotifications, track, work = Work(track.workId, "Install test")) {} }
            for ((task, mirror) in listOf(SubtitleTask.JAPANESE to "ModelScope", SubtitleTask.CHINESE to "Hugging Face")) {
                val japanese = task == SubtitleTask.JAPANESE
                button(if (japanese) R.string.subtitle_setup_ja else R.string.subtitle_setup_zh).performScrollTo().performClick()
                val model = engine.modelFor(task)
                assertEquals(task.defaultModel, model.spec)
                button(R.string.translation_install_from, mirror).performScrollTo().performClick()
                val installed = runBlocking { withTimeout(10 * 60_000L) { model.state.first { it.ready || it.error } } }
                assertTrue("Installation failed: ${model.spec} on $mirror", installed.ready)
                button(if (japanese) R.string.asr_generate else R.string.translation_generate).performScrollTo().assertIsEnabled()
                assertTrue(TranslationModel(app, CoroutineScope(Dispatchers.Main), model.spec).state.value.ready)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
