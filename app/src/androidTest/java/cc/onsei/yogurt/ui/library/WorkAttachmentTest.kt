package cc.onsei.yogurt.ui.library

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.graphics.toPixelMap
import cc.onsei.yogurt.data.db.WorkAttachment
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.ui.revealListItem
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.repository.LibraryRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files

class WorkAttachmentTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun restoreUsesTheSelectedPathWhenAlbumOrderChanged() {
        val restore = StateRestorationTester(compose)
        fun entry(name: String) = WorkAttachment("work", name, "file:///gallery/$name", "image/png")
        val first = entry("02.png")
        val selected = entry("03.png")
        // A new Room result can be available before the Activity restores its UI.
        var snapshot = listOf(first, selected)
        restore.setContent {
            val album = snapshot
            val path = rememberSaveable { mutableStateOf(selected.path) }
            WorkImageViewer(album, album.indexOfFirst { it.path == path.value }, { path.value = it }, {})
        }
        compose.onNodeWithText("2 / 2").assertIsDisplayed()
        compose.runOnIdle { snapshot = listOf(entry("01.png"), first, selected) }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("3 / 3").assertIsDisplayed()
        compose.onNodeWithText(selected.name).assertIsDisplayed()
    }

    @Test fun reopensReplacedOrMissingImageWithoutShowingTheOldBitmap() {
        val path = Files.createTempFile(context.cacheDir.toPath(), "image-revision", ".png").toFile()
        val visible = mutableStateOf(true)
        val entry = WorkAttachment("fixture", path.name, Uri.fromFile(path).toString(), "image/png")
        fun close() {
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
        }
        fun expectFailure() {
            compose.runOnIdle { visible.value = true }
            compose.waitUntil(5000) {
                compose.onAllNodesWithText(context.getString(R.string.cannot_show_image)).fetchSemanticsNodes().isNotEmpty()
            }
        }
        try {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.RED)
            path.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            compose.setContent { if (visible.value) WorkImageViewer(listOf(entry), 0, {}, { visible.value = false }) }
            compose.waitUntil(5000) {
                val node = compose.onAllNodesWithContentDescription(entry.name)
                if (node.fetchSemanticsNodes().isEmpty()) false else {
                    val pixels = node[0].captureToImage().toPixelMap()
                    pixels[pixels.width / 2, pixels.height / 2].red > 0.9f
                }
            }
            close()
            path.writeText("damaged image")
            expectFailure()
            close()
            assertTrue(path.delete())
            expectFailure()
        } finally { path.delete() }
    }

    @Test fun incrementalRescanHandlesLargeRemovalsAndKeepsUnchangedRows() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "attachment-rescan").toFile()
        val repo = LibraryRepository(db)
        try {
            root.resolve("audio.wav").createNewFile()
            root.resolve("kept.jpg").createNewFile()
            val work = repo.importFromDirectory(context, root).getOrThrow()
            val dao = db.attachmentDao()
            dao.insert(List(1100) { WorkAttachment(work.id, "gone/$it.png", "file:///gone/$it.png", "image/png") })
            db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER preserve_kept BEFORE DELETE ON work_attachments
                WHEN OLD.path = 'kept.jpg' BEGIN SELECT RAISE(ABORT, 'Unchanged row was rewritten'); END""")
            root.resolve("new.mp4").createNewFile()
            repo.importFromDirectory(context, root).getOrThrow()
            assertEquals(setOf("kept.jpg", "new.mp4"), dao.indexed(work.id).map { it.path }.toSet())
        } finally { db.close(); root.deleteRecursively() }
    }

    @Test fun browsesImageOnlyFolderAndHandsOffSingleVideo() {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val library = context.getExternalFilesDir(null)!!.resolve("library").apply { mkdirs() }
        val root = Files.createTempDirectory(library.toPath(), "attachment-test").toFile()
        val showDetails = mutableStateOf(true)
        try {
            root.resolve("01.wav").createNewFile()
            val extras = root.resolve("Extras/Art").apply { mkdirs() }
            val bitmap = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
            for (name in listOf("10.png", "2.PNG")) extras.resolve(name).outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
            val video = root.resolve("Extras/Movie.MP4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val work = runBlocking { repo.importFromDirectory(context, root).getOrThrow() }
            compose.setContent { if (showDetails.value) WorkDetailScreen(work.id, {}, {}, repository = repo) }
            val list = compose.onNode(hasScrollToIndexAction())
            fun open(name: String) {
                compose.revealListItem(hasText(name)).performClick()
            }
            open("Extras")
            list.performScrollToNode(hasText("Movie.MP4"))
            compose.onNodeWithText(context.getString(R.string.open_other_app)).assertIsDisplayed()
            open("Art")
            open("2.PNG")
            compose.onNodeWithText("1 / 2").assertIsDisplayed()
            val first = compose.onNodeWithContentDescription("2.PNG")
            first.performTouchInput {
                pinch(percentOffset(.45f, .5f), percentOffset(.55f, .5f),
                    percentOffset(.25f, .5f), percentOffset(.75f, .5f))
            }
            first.performTouchInput { swipeLeft() }
            compose.onNodeWithText("1 / 2").assertIsDisplayed()
            compose.onNode(hasContentDescription(context.getString(R.string.navigate_back)) and hasAnyAncestor(isDialog())).performClick()
            open("2.PNG")
            first.performTouchInput { swipeLeft() }
            compose.waitUntil(5000) { compose.onAllNodesWithText("2 / 2").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("10.png").assertIsDisplayed()
            compose.onNode(hasContentDescription(context.getString(R.string.navigate_back)) and hasAnyAncestor(isDialog())).performClick()
            compose.onNodeWithText("1 / 2").assertDoesNotExist()
            list.performScrollToNode(hasText("10.png"))

            runBlocking {
                val tracks = repo.getTracksForWork(work.id).first()
                val attachments = repo.getAttachments(work.id).first()
                assertEquals(1, tracks.size)
                assertTrue(audioDirectory(tracks, root.path, "Extras", attachmentDirectories(attachments)["Extras"]).files.isEmpty())
                val movie = attachments.single { !it.isImage }
                val intent = videoViewIntent(context, movie)
                assertEquals(Intent.ACTION_VIEW, intent.action)
                assertEquals("video/mp4", intent.type)
                assertEquals("content", intent.data!!.scheme)
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
                assertEquals(intent.data, intent.clipData!!.getItemAt(0).uri)
                assertArrayEquals(video.readBytes(), context.contentResolver.openInputStream(intent.data!!)!!.use { it.readBytes() })
                assertThrows(IllegalArgumentException::class.java) {
                    videoViewIntent(context, movie.copy(uri = Uri.fromFile(java.io.File(context.applicationInfo.sourceDir)).toString()))
                }

                assertTrue(video.delete())
                assertThrows(java.io.FileNotFoundException::class.java) { videoViewIntent(context, movie) }
                repo.importFromDirectory(context, root).getOrThrow()
                assertTrue(repo.getAttachments(work.id).first().all { it.isImage })
                assertEquals(tracks, repo.getTracksForWork(work.id).first())
            }
        } finally {
            try {
                compose.runOnIdle { showDetails.value = false }
                compose.waitForIdle()
            } finally {
                db.close()
                root.deleteRecursively()
            }
        }
    }

}
