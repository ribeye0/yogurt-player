package cc.onsei.yogurt.ui.player

import android.content.ContextWrapper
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
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "model-install").toFile()
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("${root.name}.$name", mode)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = OfflineTranslation(context, scope, app.database)
        val track = Track(id = -1L, workId = "install", title = "Install test",
            fileUri = Uri.fromFile(File(root, "audio.wav").apply { createNewFile() }).toString())
        fun button(label: Int, vararg args: Any) = compose.onNodeWithText(app.getString(label, *args))
        try {
            compose.runOnUiThread { engine.attach(track) }
            compose.setContent { TranslationSheet(engine, app.subtitleNotifications, track) {} }
            for ((task, mirror) in listOf(SubtitleTask.JAPANESE to "ModelScope", SubtitleTask.CHINESE to "Hugging Face")) {
                val japanese = task == SubtitleTask.JAPANESE
                button(if (japanese) R.string.subtitle_japanese else R.string.subtitle_chinese).performScrollTo().performClick()
                val model = engine.modelFor(task)
                assertEquals(task.defaultModel, model.spec)
                button(R.string.translation_install_from, mirror).performScrollTo().performClick()
                val installed = runBlocking { withTimeout(10 * 60_000L) { model.state.first { it.ready || it.error } } }
                assertTrue("Installation failed: ${model.spec} on $mirror", installed.ready)
                button(if (japanese) R.string.asr_generate else R.string.translation_generate).performScrollTo().assertIsEnabled()
                assertTrue(TranslationModel(context, scope, model.spec).state.value.ready)
            }
        } finally {
            runBlocking { scope.coroutineContext.job.cancelAndJoin() }
            app.deleteSharedPreferences("${root.name}.subtitle-models")
            app.deleteSharedPreferences("${root.name}.subtitle-source")
            root.deleteRecursively()
        }
    }
}
