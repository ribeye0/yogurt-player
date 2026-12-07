package cc.onsei.yogurt.ui.library

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.DLSITE_TRANSLATOR
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.model.WorkCredit
import cc.onsei.yogurt.data.model.WorkTag
import cc.onsei.yogurt.data.repository.LibraryRepository
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LibraryGroupSearchTest {
    @get:Rule val compose = createComposeRule()

    @Test fun safGroupsAndTrackOrderingUseDisplayedNames() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val vm = compose.runOnUiThread { LibraryViewModel(LibraryRepository(db)) }
        val prefix = "content://com.android.externalstorage.documents/tree/primary%3A"
        try {
            runBlocking {
                db.workDao().insertWork(Work("a", "Alpha", localPath = prefix + "Music%2FA"))
                db.workDao().insertWork(Work("b", "Zulu", localPath = prefix + "Download%2FB"))
                val tracks = listOf("b" to "B", "a" to "C10", "a" to "C2").mapIndexed { i, (work, title) ->
                    cc.onsei.yogurt.data.model.Track(workId = work, title = title, trackNumber = i, fileUri = "file:///$title.wav")
                }
                db.trackDao().insertTracks(tracks)
            }
            compose.setContent { LibraryScreen(viewModel = vm) }
            compose.waitUntil(5000) { vm.uiState.value.folderGroups.size == 2 }
            val folders = vm.uiState.value.folderGroups.associateBy { it.folderName }
            assertEquals(setOf("Music", "Download"), folders.keys)
            vm.setFolderFilter(folders.getValue("Music").folderPath)
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf("a") }
            compose.onNodeWithText(context.getString(R.string.library_folder_filter, "Music")).performClick()
            vm.setTab(LibraryCategoryTab.Tracks)
            fun expect(vararg titles: String) = compose.waitUntil(5000) {
                vm.uiState.value.trackItems.map { it.track.title } == titles.toList()
            }
            expect("C10", "C2", "B")
            compose.onNodeWithText(context.getString(R.string.track_sort_work)).performClick()
            compose.onNodeWithText(context.getString(R.string.track_sort_asc)).performClick()
            expect("B", "C2", "C10")
            compose.onNodeWithText(context.getString(R.string.track_sort_asc)).performClick()
            compose.onNodeWithText(context.getString(R.string.track_sort_desc)).performClick()
            expect("C10", "C2", "B")
        } finally { vm.viewModelScope.cancel(); db.close() }
    }

    @Test fun translatorShortcutSearchesTheEntireLibraryAndAcceptsMoreConditions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val vm = compose.runOnUiThread { LibraryViewModel(LibraryRepository(db)) }
        fun awaitWorks(vararg ids: String) {
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id }.toSet() == ids.toSet() }
        }
        try {
            runBlocking {
                for (id in listOf("one", "two", "three")) db.workDao().insertWork(Work(id, id))
                val dao = db.workMetadataDao()
                dao.addCredits(listOf(WorkCredit("one", "book387", DLSITE_TRANSLATOR),
                    WorkCredit("two", "book387", DLSITE_TRANSLATOR), WorkCredit("three", "book387", "voice_actor")))
                dao.addTags(listOf(WorkTag("two", "ASMR")))
            }
            vm.setCircleFilter("Studio")
            vm.setFolderFilter("/old/folder")
            vm.setFilter(LibraryFilter.Favorites)
            vm.setTab(LibraryCategoryTab.Tracks)
            vm.onSearchQueryChanged("old query")
            compose.setContent { LibraryScreen(viewModel = vm) }
            vm.filterFromDetails(WorkFilter(SearchField.Translator, "book387"))
            awaitWorks("one", "two")
            assertEquals(LibraryCategoryTab.Works, vm.uiState.value.currentTab)
            val input = compose.onNode(hasSetTextAction())
            input.assertTextContains("\$translator:book387\$")
            input.performTextReplacement("\$translator:book387\$ \$-tag:ASMR\$")
            awaitWorks("one")
            compose.onNodeWithContentDescription(context.getString(R.string.search_remove_condition, "translator:book387")).performClick()
            awaitWorks("one", "three")
        } finally {
            vm.viewModelScope.cancel()
            db.close()
        }
    }

    @Test fun circleAndFolderChoicesReflectEachOtherAndCanBeRemovedSeparately() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val vm = compose.runOnUiThread { LibraryViewModel(LibraryRepository(db)) }
        val works = listOf(
            Work("one", "First", circleName = "Studio", localPath = "/library/A/one"),
            Work("two", "Second", circleName = "Studio", localPath = "/library/B/two"),
            Work("three", "Third", circleName = "Other", localPath = "/library/B/three"),
            Work("four", "Fourth", circleName = "Other", localPath = "/library/A/four"),
        )
        fun openTab(tab: LibraryCategoryTab) {
            compose.onNode(hasText(context.getString(tab.label)) and hasAnySibling(hasText(context.getString(LibraryCategoryTab.Works.label)))).performClick()
            compose.waitUntil(5000) { vm.uiState.value.currentTab == tab }
        }
        fun awaitWorks(vararg ids: String) {
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id }.toSet() == ids.toSet() }
        }
        try {
            runBlocking {
                works.forEach { db.workDao().insertWork(it) }
                db.workMetadataDao().addTags(works.take(3).map { WorkTag(it.id, "Rain") })
            }
            vm.onSearchQueryChanged("\$tag:Rain\$")
            compose.setContent { LibraryScreen(viewModel = vm) }
            awaitWorks("one", "two", "three")
            openTab(LibraryCategoryTab.Folders)
            compose.onNodeWithText("A").performClick()
            awaitWorks("one")
            openTab(LibraryCategoryTab.Circles)
            compose.onNodeWithText("Other").assertDoesNotExist()
            compose.onNodeWithText("Studio").performClick()

            val folderChip = context.getString(R.string.library_folder_filter, "A")
            val circleChip = context.getString(R.string.work_circle, "Studio")
            compose.onNodeWithText(folderChip).assertIsDisplayed()
            compose.onAllNodesWithText(circleChip).onFirst().assertIsDisplayed()
            compose.onNodeWithText(folderChip).performClick()
            awaitWorks("one", "two")
            assertEquals("Studio", vm.uiState.value.selectedCircleFilter)
            compose.onAllNodesWithText(circleChip).onFirst().performClick()
            awaitWorks("one", "two", "three")
            assertEquals("\$tag:Rain\$", vm.searchInput.value)
        } finally {
            vm.viewModelScope.cancel()
            db.close()
        }
    }
}
