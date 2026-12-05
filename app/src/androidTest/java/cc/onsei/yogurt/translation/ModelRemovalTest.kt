package cc.onsei.yogurt.translation

import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files

class ModelRemovalTest {
    @Test fun removalWaitsForModelReaderAndResetsOnlyItsInstallation() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "model-removal").toFile()
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir() = dir
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences("${dir.name}.$name", mode)
        }
        val prefs = context.getSharedPreferences("model-downloads", Context.MODE_PRIVATE)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val spec = SubtitleModelSpec.JA_51M
        try {
            val subtitle = File(dir, "subtitles-ja-760m-q4-v1/track.json")
            subtitle.parentFile!!.mkdirs()
            subtitle.writeText("saved subtitle")
            val other = File(dir, SubtitleModelSpec.CHINESE.modelName).apply { writeText("other model") }
            for (downloaded in listOf(false, true)) {
                RandomAccessFile(File(dir, spec.modelName), "rw").use { it.setLength(spec.bytes) }
                if (downloaded) prefs.edit().putBoolean("${spec.name}.installed", true).apply()
                val model = TranslationModel(context, scope, spec)
                assertTrue(model.state.value.ready)
                model.withModelFile { file ->
                    withContext(Dispatchers.Main) { model.removeInstalled() }
                    assertTrue(model.state.value.removing)
                    assertTrue(file.exists())
                }
                withTimeout(5000) { model.state.first { !it.removing } }
                assertFalse(model.file.exists())
                assertFalse(prefs.contains("${spec.name}.installed"))
                assertEquals(ModelStatus(false), model.state.value)
                assertEquals(ModelStatus(false), TranslationModel(context, scope, spec).state.value)
                assertEquals("saved subtitle", subtitle.readText())
                assertEquals("other model", other.readText())
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
            app.deleteSharedPreferences("${dir.name}.model-downloads")
            dir.deleteRecursively()
        }
    }
}
