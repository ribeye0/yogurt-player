package cc.onsei.yogurt.translation

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.repository.SubtitleRevisions
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.revised
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SubtitleRevisionTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val lines = listOf(Cue(.5, 1.0, "Name"), Cue(1.1, 2.0, "Name"))

    @Test fun privateCopyIsBoundToScriptAndTrackAndCanBeRemoved() {
        val store = SubtitleRevisions(context)
        val key = "edit-test-" + System.nanoTime()
        val changed = lines.revised(mapOf(1 to "Different"))
        try {
            store.save(key, "supplied", changed)
            assertEquals(changed, SubtitleRevisions(context).load(key, "supplied", lines))
            assertEquals(lines, store.load(key, "manual", lines))
            assertEquals(lines, store.load(key + "2", "supplied", lines))
            val different = lines.drop(1)
            assertEquals(different, store.load(key, "supplied", different))
            store.save(key, "supplied", lines)
            assertEquals(lines, store.load(key, "supplied", lines))
        } finally { store.delete(key) }
    }

    @Test fun editsReachVttAndCacheWithoutTouchingOtherLanguagesOrUserFiles() {
        val folder = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "revision").toFile()
        val audio = File(folder, "audio.wav").apply { createNewFile() }
        val track = Track(-System.nanoTime(), "work", "test", Uri.fromFile(audio).toString())
        val generator = TrackSubtitleGenerator(context)
        val task = SubtitleTask.JAPANESE
        val win = Window(0, 200)
        val original = Checkpoint(mutableMapOf(win to lines), true, listOf(win), 2000)
        val output = File(folder, "sub/audio.wav.ja.vtt")
        try {
            val store = generator.storeFor(track, task)
            store.save(original)
            val oldFile = output.readText()
            val (updated, issue) = generator.revise(track, task, lines, mapOf(0 to "校正"))
            assertNull(issue)
            assertEquals("校正", updated[0].text)
            assertEquals("Name", updated[0].originalText)
            assertEquals(updated, GeneratedVtt.decode(task, output.readText()).cues())
            assertFalse(File(folder, "sub/audio.wav.zh.vtt").exists())
            assertThrows(IllegalStateException::class.java) { generator.revise(track, task, lines, mapOf(1 to "stale")) }
            output.writeText(oldFile)
            assertEquals(updated, generator.restore(store).cues())
            generator.discardPrivateCaches(listOf(track))
            assertEquals(updated, generator.restore(store).cues())
            output.writeText("third-party caption")
            val (reverted, failed) = generator.revise(track, task, updated, mapOf(0 to "Name"))
            assertEquals(SubtitleStorageIssue.CONFLICT, failed)
            assertEquals("third-party caption", output.readText())
            assertEquals(lines, reverted)
            assertEquals(lines, generator.restore(store).cues())
        } finally {
            generator.discardPrivateCaches(listOf(track))
            folder.deleteRecursively()
        }
    }
}
