package cc.onsei.yogurt.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.model.WorkTag
import cc.onsei.yogurt.ui.YogurtApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CardTagsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun narrowCardShowsFourRowsAndExpandsTheRemainingTags() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val tags = (1..18).map { LibraryTag("Category $it") }
        var selected: LibraryTag? = null
        compose.setContent {
            Box(Modifier.width(154.dp)) { GenreChips(tags, "en_US", compact = true) { selected = it } }
        }
        val visible = tags.mapNotNull {
            val node = compose.onNodeWithText(it.name)
            if (node.isDisplayed()) node.fetchSemanticsNode().boundsInRoot.top else null
        }
        assertEquals(4, visible.distinct().size)
        val more = app.getString(R.string.library_more_tags, tags.size - visible.size)
        compose.onNodeWithContentDescription(more).assertIsDisplayed().performClick()
        compose.onNodeWithText(tags.last().name).performClick()
        assertEquals(tags.last(), selected)
        compose.onNodeWithText(app.getString(R.string.library_fewer_tags)).performClick()
        compose.onNodeWithText(tags.last().name).assertDoesNotExist()
        compose.onNodeWithContentDescription(more).assertIsDisplayed()
    }
    @Test fun appearanceSettingShowsAllTagsOnLibraryCards() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val prefs = app.preferencesRepository
        val work = Work("test-card-${System.nanoTime()}", "Card tags")
        val tags = (1..12).map { WorkTag(work.id, "Card tag %02d".format(it)) }
        val previous = runBlocking { prefs.showAllCardTags.first() }
        fun nav(label: Int) = compose.onNodeWithContentDescription(app.getString(label), useUnmergedTree = true).performClick()
        try {
            runBlocking {
                app.database.workDao().insertWork(work)
                app.database.workMetadataDao().addTags(tags)
                prefs.setShowAllCardTags(false)
            }
            compose.setContent { YogurtApp(false) {} }
            compose.waitUntil(5000) { compose.onNodeWithText(tags.first().name).isDisplayed() }
            compose.onNodeWithText(tags.last().name).assertDoesNotExist()
            nav(R.string.nav_settings)
            compose.onNodeWithText(app.getString(R.string.library_all_tags)).performScrollTo().performClick()
            nav(R.string.nav_library)
            compose.waitUntil(5000) { compose.onAllNodesWithText(tags.last().name).fetchSemanticsNodes().isNotEmpty() }
            assertTrue(runBlocking { prefs.showAllCardTags.first() })
            compose.onNodeWithText(app.getString(R.string.library_fewer_tags)).assertDoesNotExist()
        } finally {
            runBlocking {
                prefs.setShowAllCardTags(previous)
                app.libraryRepository.deleteWork(work)
            }
        }
    }

}
