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
            compose.setContent { TranslationSheet(engine, app.subtitleNotifications, track) {} }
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
