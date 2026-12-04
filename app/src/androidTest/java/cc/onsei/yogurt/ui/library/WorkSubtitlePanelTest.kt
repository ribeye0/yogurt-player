package cc.onsei.yogurt.ui.library

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.ui.revealListItem
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.translation.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class WorkSubtitlePanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun batchFromDirectoryOnlyProcessesSelectedDirectFilesForTheChosenLanguage() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val player = compose.runOnUiThread { app.playbackManager }
        val zh = SubtitleTask.CHINESE
        val ja = SubtitleTask.JAPANESE
        assumeTrue(player.translation.modelFor(zh).state.value.ready)
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "batch-ui").toFile()
        val work = Work(id = root.name, title = root.name, circleName = "Test circle",
            localPath = root.path, allAudioFilesIndexed = true)
        val wav = File(root, "WAV").apply { mkdir() }
        val tracks = (1..3).map { n ->
            val uri = Uri.fromFile(File(wav, "$n.wav"))
            Track(id = -System.nanoTime(), workId = work.id, title = "Track $n", fileUri = uri.toString(), trackNumber = n)
        }
        val (first, second, third) = tracks
        val outside = listOf("intro.mp3", "MP3/2.mp3", "WAV/bonus/4.wav").mapIndexed { i, path ->
            val file = File(root, path)
            file.parentFile!!.mkdirs()
            file.createNewFile()
            Track(id = -System.nanoTime(), workId = work.id, title = file.nameWithoutExtension,
                fileUri = Uri.fromFile(file).toString(), trackNumber = i + 4)
        }
        fun cache(track: Track, task: SubtitleTask) =
            TranslationCache(File(app.noBackupFilesDir, "${task.cacheDirectory}/${subtitleKey(track)}.json"))
        fun dialogFile(name: String) = hasText(name) and hasAnyAncestor(isDialog())
        val dialogList = compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog()))
        fun row(track: Track): SemanticsNodeInteraction {
            val name = Uri.parse(track.fileUri).lastPathSegment!!
            dialogList.performScrollToNode(hasText(name))
            return compose.onNode(dialogFile(name))
        }
        fun button(label: Int): SemanticsNodeInteraction {
            val text = app.getString(label)
            if (label in setOf(R.string.batch_japanese, R.string.batch_chinese, R.string.batch_select_all))
                dialogList.performScrollToNode(hasText(text))
            if (label == R.string.batch_subtitles) return compose.revealListItem(hasText(text))
            return compose.onNodeWithText(text)
        }
        fun awaitRows() = compose.waitUntil(10000) {
            // A language change can add model controls above the first file in the lazy list.
            try {
                dialogList.performScrollToNode(hasText("1.wav"))
                true
            } catch (_: AssertionError) {
                false
            }
        }
        val original = player.playerState.value.currentTrack
        val complete = Checkpoint(complete = true, plan = emptyList(), durationMs = 1000)
        val window = Window(0, 5)
        val cue = Cue(0.0, 0.05, "existing")
        try {
            // A copied VTT, a partial private checkpoint, and a missing track in Chinese.
            val portable = File(wav, "sub/1.wav.zh.vtt")
            portable.parentFile!!.mkdirs()
            portable.writeText(GeneratedVtt.encode(zh, complete))
            cache(second, zh).save(Checkpoint(mutableMapOf(window to listOf(cue))))
            // All Japanese tracks are complete, including an old-name external file.
            cache(first, ja).save(complete)
            cache(second, ja).save(complete)
            File(wav, "sub/3.wav.yogurt.ja.vtt").writeText(GeneratedVtt.encode(ja, complete))
            silentWav(File(wav, "2.wav"))
            kotlinx.coroutines.runBlocking { app.database.workDao().insertWork(work); app.database.trackDao().insertTracks(tracks + outside) }
            compose.setContent { WorkDetailScreen(work.id, {}, {}) }
            compose.revealListItem(hasText("WAV")).performClick()
            val circle = hasText(app.getString(R.string.work_circle, work.circleName))
            compose.revealListItem(circle).assertIsDisplayed()
            compose.revealListItem(hasText("bonus")).performClick()
            compose.revealListItem(circle).assertIsDisplayed()
            compose.revealListItem(hasContentDescription(app.getString(R.string.work_parent_folder))).performClick()
            compose.revealListItem(hasText("WAV")).assertIsDisplayed()
            button(R.string.batch_subtitles).performScrollTo().performClick()
            awaitRows()
            for (other in outside) compose.onNode(dialogFile(Uri.parse(other.fileUri).lastPathSegment!!)).assertDoesNotExist()
            row(first).assertIsOn().assertIsNotEnabled()
            row(second).assertIsOn().assertIsEnabled()
            row(third).assertIsOn().assertIsEnabled()
            button(R.string.batch_select_all).performClick()
            row(first).assertIsOn()
            button(R.string.batch_start).assertIsNotEnabled()
            button(R.string.batch_select_all).performClick()
            row(second).assertIsOn()
            row(third).performClick()
            row(third).assertIsOff()
            button(R.string.batch_japanese).performClick()
            awaitRows()
            tracks.forEach { row(it).assertIsOn().assertIsNotEnabled() }
            button(R.string.batch_select_all).assertIsNotEnabled()
            button(R.string.batch_start).assertIsNotEnabled()
            button(R.string.batch_chinese).performClick()
            awaitRows()
            row(third).assertIsOff()
            row(second).assertIsOn()
            button(R.string.batch_start).performClick()
            compose.waitUntil(30000) { player.translation.batch.state.value.phase == BatchPhase.FINISHED }
            val result = player.translation.batch.state.value
            assertEquals(1, result.total)
            assertEquals(setOf(second.id), result.trackIds)
            assertTrue(result.failures.isEmpty())
            assertEquals(listOf(cue), GeneratedVtt.decode(zh, File(wav, "sub/2.wav.zh.vtt").readText()).windows[window])
            for (other in outside) {
                val file = File(Uri.parse(other.fileUri).path!!)
                assertFalse(file.parentFile!!.resolve("sub/${file.name}.zh.vtt").exists())
            }
            assertFalse(File(wav, "sub/3.wav.zh.vtt").exists())
            assertTrue(File(wav, "sub/3.wav.yogurt.ja.vtt").isFile)
            assertFalse(File(wav, "sub/1.wav.ja.vtt").exists())
            assertEquals(original, player.playerState.value.currentTrack)
            button(R.string.batch_subtitles).performClick()
            awaitRows()
            row(second).assertIsOn().assertIsNotEnabled()
        } finally {
            kotlinx.coroutines.runBlocking { app.database.workDao().deleteWork(work) }
            compose.runOnUiThread { player.translation.batch.pause() }
            for (track in tracks) for (task in SubtitleTask.entries) cache(track, task).delete()
            root.deleteRecursively()
        }
    }

    private fun silentWav(file: File) {
        val bytes = 32_000
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray()).putInt(bytes + 36).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(bytes)
        file.outputStream().use { it.write(header.array()); it.write(ByteArray(bytes)) }
    }
}
