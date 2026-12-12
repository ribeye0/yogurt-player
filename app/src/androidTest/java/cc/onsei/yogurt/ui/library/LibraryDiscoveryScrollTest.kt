package cc.onsei.yogurt.ui.library

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class LibraryDiscoveryScrollTest {
    @get:Rule val compose = createComposeRule()

    @Test fun prependingWorksKeepsTheTopOrTheCurrentCard() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val vm = compose.runOnUiThread { LibraryViewModel(LibraryRepository(db)) }
        fun add(i: Int) = runBlocking {
            db.workDao().insertWork(Work("album$i", "Album $i", createdAt = i.toLong()))
        }
        try {
            for (i in 1..40) add(i)
            compose.setContent { LibraryScreen(viewModel = vm) }
            compose.waitUntil(5000) { compose.onNodeWithText("Album 40").isDisplayed() }
            add(41)
            compose.waitUntil(5000) { compose.onNodeWithText("Album 41").isDisplayed() }
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(20)
            compose.onNodeWithText("Album 21").assertIsDisplayed()
            add(42)
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.first().id == "album42" }
            compose.waitForIdle()
            compose.onNodeWithText("Album 21").assertIsDisplayed()
            compose.onNodeWithText("Album 42").assertIsNotDisplayed()
        } finally { vm.viewModelScope.cancel(); db.close() }
    }
}
