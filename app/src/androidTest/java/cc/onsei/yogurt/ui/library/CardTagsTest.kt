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
        val rowLimit = androidx.compose.runtime.mutableIntStateOf(4)
        compose.setContent {
            Box(Modifier.width(154.dp)) { GenreChips(tags, "en_US", rowLimit = rowLimit.intValue) { selected = it } }
        }
        val visible = tags.mapNotNull {
            val node = compose.onNodeWithText(it.name)
            if (node.isDisplayed()) node.fetchSemanticsNode().boundsInRoot.top else null
        }
        assertEquals(4, visible.distinct().size)
        val more = app.resources.getQuantityString(R.plurals.library_more_tags, tags.size - visible.size, tags.size - visible.size)
        compose.onNodeWithContentDescription(more).assertIsDisplayed().performClick()
        compose.onNodeWithText(tags.last().name).performClick()
        assertEquals(tags.last(), selected)
        compose.onNodeWithText(app.getString(R.string.library_fewer_tags)).performClick()
        compose.onNodeWithText(tags.last().name).assertDoesNotExist()
        compose.onNodeWithContentDescription(more).assertIsDisplayed()
        compose.runOnIdle { rowLimit.intValue = 2 }
        val twoRows = tags.mapNotNull {
            compose.onNodeWithText(it.name).takeIf { node -> node.isDisplayed() }?.fetchSemanticsNode()?.boundsInRoot?.top
        }
        assertEquals(2, twoRows.distinct().size)
        compose.runOnIdle { rowLimit.intValue = 0 }
        compose.onNodeWithText(tags.first().name).assertDoesNotExist()
    }
    @Test fun appearanceSettingShowsAllTagsOnLibraryCards() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val prefs = app.preferencesRepository
        val work = Work("test-card-${System.nanoTime()}", "Card tags")
        val tags = (1..12).map { WorkTag(work.id, "Card tag %02d".format(it)) }
        val previous = runBlocking { prefs.cardTagRows.first() }
        fun nav(label: Int) = compose.onNodeWithContentDescription(app.getString(label), useUnmergedTree = true).performClick()
        try {
            runBlocking {
                app.database.workDao().insertWork(work)
                app.database.workMetadataDao().addTags(tags)
                prefs.setCardTagRows(4)
            }
            compose.setContent { YogurtApp(false) {} }
            compose.waitUntil(5000) { compose.onNodeWithText(tags.first().name).isDisplayed() }
            compose.onNodeWithText(tags.last().name).assertDoesNotExist()
            nav(R.string.nav_settings)
            compose.onNodeWithText(app.getString(R.string.card_tag_rows)).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.tags_unlimited)).performScrollTo().performClick()
            nav(R.string.nav_library)
            compose.waitUntil(5000) { compose.onAllNodesWithText(tags.last().name).fetchSemanticsNodes().isNotEmpty() }
            assertEquals(Int.MAX_VALUE, runBlocking { prefs.cardTagRows.first() })
            compose.onNodeWithText(app.getString(R.string.library_fewer_tags)).assertDoesNotExist()
        } finally {
            runBlocking {
                prefs.setCardTagRows(previous)
                app.libraryRepository.deleteWork(work)
            }
        }
    }

}
