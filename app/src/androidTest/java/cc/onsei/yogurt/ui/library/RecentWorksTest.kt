package cc.onsei.yogurt.ui.library

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RecentWorksTest {
    @get:Rule val compose = createComposeRule()

    @Test fun swipeOpenHistoryAndReplayMovesOneWorkToTop() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dbName = "history-${UUID.randomUUID()}"
        val db = YogurtDatabase.open(context, dbName)
        val repo = LibraryRepository(db)
        val vm = compose.runOnUiThread { LibraryViewModel(repo) }
        var opened: String? = null
        val recent = context.getString(R.string.library_recent)
        try {
            runBlocking { db.workDao().insertWork(Work("none", "Unplayed")) }
            compose.setContent { LibraryScreen({ opened = it }, vm) }
            compose.waitUntil(5000) { vm.uiState.value.works.isNotEmpty() }
            compose.onNodeWithText(recent).assertDoesNotExist()
            compose.onRoot().performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.9f) }
            compose.onNodeWithText(recent).performClick()
            val empty = context.getString(R.string.recent_works_empty)
            compose.waitUntil(5000) { compose.onAllNodesWithText(empty).fetchSemanticsNodes().isNotEmpty() }

            runBlocking {
                db.withTransaction {
                    for (i in 1..102) db.workDao().insertWork(Work("w$i", "Work $i", lastPlayedAt = i.toLong()))
                    for (id in 1L..2L) db.trackDao().insertTrack(Track(id = id, workId = "w1", title = "Track $id", fileUri = "file:///track$id.wav"))
                    repo.recordPlayedTrack(1, 103)
                    repo.recordPlayedTrack(2, 104)
                }
                assertEquals(listOf("w1") + (102 downTo 4).map { "w$it" }, repo.recentlyPlayed().first().map { it.id })
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Work 1").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Work 1").assertIsDisplayed().performClick()
            assertEquals("w1", opened)
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(99)
            compose.onNodeWithText("Work 4").assertIsDisplayed()
            pressBack()
            compose.onNodeWithText(recent).assertDoesNotExist()
            compose.onNodeWithContentDescription(context.getString(R.string.collection_menu)).assertIsDisplayed()
        } finally {
            vm.viewModelScope.cancel()
            db.close()
            context.deleteDatabase(dbName)
        }
    }
}
