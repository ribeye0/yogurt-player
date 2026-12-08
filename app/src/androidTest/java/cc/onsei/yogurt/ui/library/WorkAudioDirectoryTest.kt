package cc.onsei.yogurt.ui.library

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import android.net.Uri
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.workBrowserRoot
import cc.onsei.yogurt.ui.revealListItem
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import org.junit.Rule
import cc.onsei.yogurt.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkAudioDirectoryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyAnIdenticalSoleRjFolderBecomesTheBrowserRoot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val temp = Files.createTempDirectory(context.cacheDir.toPath(), "duplicate-rj").toFile()
        val outer = temp.resolve("RJ01166691").apply { mkdir() }
        val inner = outer.resolve(outer.name).apply { mkdir() }
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        try {
            val mp3 = inner.resolve("MP3").apply { mkdir() }.resolve("01.mp3").apply { createNewFile() }
            fun browserRoot() = workBrowserRoot(context.contentResolver, outer.path)
            assertEquals(inner.name, browserRoot())
            // Both unindexed files and empty folders count as siblings.
            outer.resolve("notes.txt").apply { createNewFile(); assertEquals("", browserRoot()); delete() }
            outer.resolve("Extras").apply { mkdir(); assertEquals("", browserRoot()); delete() }
            val different = outer.resolve("RJ01166692")
            check(inner.renameTo(different))
            assertEquals("", browserRoot())
            check(different.renameTo(inner))

            val work = runBlocking { repo.importFromDirectory(context, outer).getOrThrow() }
            compose.setContent { WorkDetailScreen(work.id, {}, {}, repository = repo) }
            val parent = compose.onNodeWithContentDescription(context.getString(R.string.work_parent_folder))
            compose.revealListItem(hasText("MP3")).assertIsDisplayed()
            parent.assertDoesNotExist()
            compose.onNodeWithText("MP3").performClick()
            compose.revealListItem(hasText(mp3.name)).assertIsDisplayed()
            compose.onNodeWithText("MP3").assertIsDisplayed()
            parent.performClick()
            compose.revealListItem(hasText("MP3")).performClick()
            pressBack()
            compose.revealListItem(hasText("MP3")).assertIsDisplayed()
            parent.assertDoesNotExist()
            check(mp3.isFile)
        } finally {
            db.close()
            temp.deleteRecursively()
        }
    }

    @Test fun originalNamesAndDirectoryBoundariesDefineTheQueue() {
        val root = "content://example/tree/opaque"
        val paths = listOf("Disc/10.wav", "Disc/2.wav", "Disc/bonus + #/1.mp3", "Disc2/2.wav", "intro.mp3")
        val tracks = paths.mapIndexed { index, path ->
            Track(id = index.toLong(), workId = "local", fileUri = "content://example/document/$index",
                title = path.substringAfterLast('/').substringBeforeLast('.'), scanPath = "$root#${Uri.encode(path)}")
        }
        val top = audioDirectory(tracks, root, "")
        assertEquals(listOf("Disc", "Disc2"), top.folders)
        assertEquals(listOf("intro.mp3"), top.files.map { it.name })
        val disc = audioDirectory(tracks, root, "Disc")
        assertEquals(listOf("bonus + #"), disc.folders)
        assertEquals(listOf("2.wav", "10.wav"), disc.files.map { it.name })
        assertEquals(listOf(tracks[2]), audioDirectory(tracks, root, "Disc/bonus + #").files.map { it.track })
    }
}
