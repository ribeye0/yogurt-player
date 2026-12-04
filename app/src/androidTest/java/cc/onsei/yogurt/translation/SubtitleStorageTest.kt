package cc.onsei.yogurt.translation

import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.repository.LibraryRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import cc.onsei.yogurt.subtitle.Cue
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SubtitleStorageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun localFiles() {
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "sidecars").toFile()
        try {
            val audio = File(root, "場景.01.wav").also { it.createNewFile() }
            val original = File(root, "場景.01.wav.zh.vtt").also { it.writeText("Original") }
            exercise(Uri.fromFile(audio))
            assertEquals("Original", original.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun importMovedWorkWithBothLanguagesAndOriginal() = runBlocking {
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "import-test").toFile()
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        try {
            val repo = LibraryRepository(db)
            val originalDir = File(root, "source").also { it.mkdir() }
            val audio = File(originalDir, "01.wav").also { it.createNewFile() }
            val first = Window(50, 100)
            for (task in SubtitleTask.entries) {
                val saved = Checkpoint(mutableMapOf(first to listOf(Cue(0.5, 1.0, task.language))),
                    true, listOf(first), 2000)
                subtitleDirectory(context, Uri.fromFile(audio), task)!!.write(GeneratedVtt.encode(task, saved))
            }
            assertEquals(setOf("01.wav.zh.vtt", "01.wav.ja.vtt"), File(originalDir, "sub").list()!!.toSet())
            File(originalDir, "01.wav.vtt").writeText("WEBVTT\n")
            val mp3 = File(originalDir, "02.mp3").also { it.createNewFile() }
            File(originalDir, "02.srt").writeText("1\n00:00:00,100 --> 00:00:01,000\n字幕\n")
            subtitleDirectory(context, Uri.fromFile(mp3), SubtitleTask.CHINESE)!!
                .write(GeneratedVtt.encode(SubtitleTask.CHINESE, Checkpoint(complete = true)))
            assertTrue(File(originalDir, "sub/02.mp3.zh.vtt").isFile)
            val moved = File(root, "moved")
            assertTrue(originalDir.renameTo(moved))
            val work = repo.importFromDirectory(context, moved).getOrThrow()
            val tracks = repo.getTracksForWork(work.id).first().associateBy { it.title }
            val track = tracks.getValue("01")
            assertEquals(Uri.fromFile(File(moved, "01.wav.vtt")).toString(), track.subtitleUri)
            assertEquals(Uri.fromFile(File(moved, "02.srt")).toString(), tracks.getValue("02").subtitleUri)
            for (task in SubtitleTask.entries) {
                val store = GeneratedSubtitleStore(TranslationCache(File(root, "${task.language}.json")), task,
                    subtitleDirectory(context, Uri.parse(track.fileUri), task))
                val restored = store.restore()
                assertNull(store.issue)
                assertTrue(restored.complete)
                assertEquals(task.language, restored.cues().single().text)
            }
        } finally {
            db.close()
            root.deleteRecursively()
        }
        Unit
    }

    /** Create an isolated temporary directory inside the specified, previously granted test tree. */
    @Test fun grantedNestedSafFolder() {
        val tree = InstrumentationRegistry.getArguments().getString("sidecarTestTree")
        assumeNotNull(tree)
        val uri = Uri.parse(tree)
        val resolver = context.contentResolver
        val root = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        val nested = requireNotNull(DocumentsContract.createDocument(resolver, root,
            DocumentsContract.Document.MIME_TYPE_DIR, "sidecar-test-${java.util.UUID.randomUUID()}"))
        try {
            val audio = requireNotNull(DocumentsContract.createDocument(resolver, nested, "audio/wav", "sidecar-test.wav"))
            exercise(audio)
        } finally {
            assertTrue(DocumentsContract.deleteDocument(resolver, nested))
        }
    }

    private fun exercise(audio: Uri) {
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "checkpoint").toFile()
        val zh = SubtitleTask.CHINESE
        val ja = SubtitleTask.JAPANESE
        fun folder(task: SubtitleTask) = requireNotNull(subtitleDirectory(context, audio, task))
        val directory = folder(zh)
        val japanese = folder(ja)
        assertNull(directory.read())
        assertNull(japanese.read())
        val cache = TranslationCache(File(root, "old.json"))
        val legacy = requireNotNull(subtitleDirectory(context, audio, zh, legacy = true))
        val store = GeneratedSubtitleStore(cache, zh, directory, legacy)
        val first = Window(0, 100)
        val second = Window(400, 550)
        val partial = Checkpoint(mutableMapOf(second to listOf(Cue(4.0, 5.5, "中文"))))
        try {
            legacy.write(GeneratedVtt.encode(zh, partial))
            assertFalse(store.isComplete())
            assertNull(directory.read())
            assertEquals(partial, store.restore())
            assertNull(store.issue)
            assertNull(legacy.read())
            assertEquals(partial, GeneratedVtt.decode(zh, requireNotNull(directory.read())))
            val copied = GeneratedSubtitleStore(TranslationCache(File(root, "reimport.json")), zh, folder(zh))
            assertEquals(partial, copied.restore())
            val complete = partial.copy(windows = partial.windows.toMutableMap(), plan = listOf(first, second),
                durationMs = 6000, complete = true)
            complete.windows[first] = listOf(Cue(0.0, 1.0, "第一句"))
            copied.save(complete)
            assertNull(copied.issue)
            assertTrue(store.isComplete())
            assertEquals(complete, store.restore())
            val other = GeneratedSubtitleStore(TranslationCache(File(root, "ja.json")), ja, japanese)
            other.save(complete)
            assertNull(other.issue)
            store.delete()
            assertNull(directory.read())
            assertNotNull(japanese.read())
            other.delete()
            directory.write("WEBVTT\n\n00:00.000 --> 00:01.000\nManual\n")
            assertFalse(store.isComplete())
            legacy.write(GeneratedVtt.encode(zh, complete))
            assertTrue(store.isComplete())
            assertEquals(complete, store.restore())
            assertNotNull(legacy.read())
            assertTrue(directory.read()!!.contains("Manual"))
            store.save(complete)
            assertEquals(SubtitleStorageIssue.CONFLICT, store.issue)
            store.delete()
            assertTrue(directory.read()!!.contains("Manual"))
            assertNull(legacy.read())
        } finally {
            root.deleteRecursively()
        }
    }
}
