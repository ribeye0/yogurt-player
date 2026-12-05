package cc.onsei.yogurt.ui.library

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.withTransaction
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class FavoriteCollectionsTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun organizeWorksFromLibraryAndDetail() {
        val name = "collections-${UUID.randomUUID()}"
        val db = YogurtDatabase.open(context, name)
        val repo = LibraryRepository(db)
        val vm = LibraryViewModel(repo)
        val focus = runBlocking {
            db.workDao().insertWork(Work("alpha", "Alpha", createdAt = 2))
            db.workDao().insertWork(Work("beta", "Beta", createdAt = 1))
            repo.favorites.create("Focus")
        }
        fun tap(res: Int) = compose.onNodeWithText(context.getString(res)).performClick()
        fun action(res: Int) = compose.onNodeWithContentDescription(context.getString(res)).performClick()
        fun dialogText(label: String) = compose.onNode(hasText(label) and hasAnyAncestor(isDialog()))
        fun longPress(label: String) = compose.onNodeWithText(label).performTouchInput { longClick() }
        fun awaitGroup(label: String, vararg ids: String) = compose.waitUntil(5000) {
            vm.uiState.value.collections.singleOrNull { it.collection.name == label }?.workIds == ids.toSet()
        }
        try {
            compose.setContent {
                var detail by remember { mutableStateOf<String?>(null) }
                val id = detail
                if (id == null) LibraryScreen({ detail = it }, vm)
                else WorkDetailScreen(id, onBack = { detail = null }, onTranslatorClick = {}, repository = repo)
            }
            compose.waitUntil(5000) { vm.uiState.value.works.size == 2 }
            tap(R.string.library_favorites)
            action(R.string.collection_manage)
            dialogText(context.getString(R.string.collection_manage)).assertIsDisplayed()
            dialogText(context.getString(R.string.collection_choose_default)).assertIsDisplayed()
            tap(R.string.collection_create)
            compose.onNode(hasSetTextAction()).performTextInput("Night")
            // Both the management and name dialogs have an OK button.
            compose.onAllNodesWithText(context.getString(android.R.string.ok)).onLast().performClick()
            awaitGroup("Night")
            compose.onNodeWithText("Night").performClick()
            compose.waitUntil(5000) { vm.uiState.value.activeCollection?.collection?.name == "Night" }
            tap(android.R.string.ok)
            tap(R.string.library_all)
            compose.onAllNodesWithContentDescription(context.getString(R.string.collection_heart_add)).onFirst().performClick()
            awaitGroup("Night", "alpha")

            longPress("Alpha")
            compose.onNodeWithText("Beta").performClick()
            action(R.string.collection_add)
            dialogText("Focus").performClick()
            awaitGroup("Focus", "alpha", "beta")

            tap(R.string.library_favorites)
            compose.onNodeWithText("Night").performClick()
            dialogText("Focus").performClick()
            longPress("Beta")
            action(R.string.batch_select_all)
            action(R.string.collection_copy)
            dialogText("Night").performClick()
            awaitGroup("Night", "alpha", "beta")
            awaitGroup("Focus", "alpha", "beta")
            longPress("Alpha")
            action(R.string.batch_select_all)
            action(R.string.collection_remove)
            tap(android.R.string.ok)
            awaitGroup("Focus")
            awaitGroup("Night", "alpha", "beta")

            tap(R.string.library_all)
            compose.onNodeWithText("Alpha").performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithContentDescription(context.getString(R.string.collection_add)).fetchSemanticsNodes().isNotEmpty() }
            action(R.string.collection_add)
            dialogText("Focus").performClick()
            compose.waitUntil(5000) { runBlocking { repo.favorites.observe().first().single { it.collection.id == focus }.workIds } == setOf("alpha") }
            tap(android.R.string.ok)
            action(R.string.back_to_library)
            compose.onAllNodesWithContentDescription(context.getString(R.string.collection_heart_remove)).onFirst().performClick()
            awaitGroup("Focus", "alpha")
            awaitGroup("Night", "beta")
        } finally {
            vm.viewModelScope.cancel()
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun menuSwitchesFromFilteredTracksAndListsEveryCollection() {
        val name = "collection-menu-${UUID.randomUUID()}"
        val db = YogurtDatabase.open(context, name)
        val repo = LibraryRepository(db)
        val vm = compose.runOnUiThread { LibraryViewModel(repo) }
        try {
            val last = runBlocking {
                db.workDao().insertWork(Work("a", "Alpha"))
                db.workDao().insertWork(Work("b", "Beta"))
                repeat(24) { repo.favorites.create("Shelf $it") }
                repo.favorites.create("Night").also { repo.favorites.setMembership(it, listOf("b"), true) }
            }
            vm.setCircleFilter("Other")
            vm.setFolderFilter("old")
            vm.setTab(LibraryCategoryTab.Tracks)
            vm.onSearchQueryChanged("Alpha")
            compose.setContent { LibraryScreen(viewModel = vm) }
            val menu = compose.onNodeWithContentDescription(context.getString(R.string.collection_menu))
            fun drawerList() = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(isSelectable()))
            menu.performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText(context.getString(R.string.collection_all_works)).fetchSemanticsNodes().isNotEmpty() }
            drawerList().performScrollToNode(hasText("Night"))
            val originalDefault = vm.uiState.value.collections.single { it.collection.isDefault }.collection.id
            val prompt = compose.onNodeWithText(context.getString(R.string.collection_confirm_default, "Night"))
            fun requestDefault() {
                compose.onNodeWithText("Night").performTouchInput { longClick() }
                prompt.assertIsDisplayed()
            }
            requestDefault()
            compose.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
            prompt.assertDoesNotExist()
            requestDefault()
            androidx.test.espresso.Espresso.pressBack()
            prompt.assertDoesNotExist()
            requestDefault()
            assertEquals(originalDefault, runBlocking { repo.favorites.observe().first() }.single { it.collection.isDefault }.collection.id)
            compose.onNodeWithText(context.getString(R.string.collection_set_default)).performClick()
            compose.waitUntil(5000) { vm.uiState.value.collections.single { it.collection.isDefault }.collection.id == last }
            assertEquals(LibraryCategoryTab.Tracks, vm.uiState.value.currentTab)
            assertEquals("Alpha", vm.searchInput.value)
            compose.onNode(hasText("Night") and hasText(context.getString(R.string.collection_default))).performClick()
            compose.waitUntil(5000) { vm.uiState.value.activeCollection?.collection?.id == last &&
                vm.uiState.value.filteredWorks.map { it.id } == listOf("b") }
            assertEquals(LibraryCategoryTab.Works, vm.uiState.value.currentTab)
            assertEquals(LibraryFilter.Favorites, vm.uiState.value.selectedFilter)
            assertEquals("", vm.searchInput.value)
            compose.onNodeWithText("Beta").assertIsDisplayed()

            menu.performClick()
            compose.onNode(hasText("Night") and isSelectable()).assertIsSelected()
            androidx.test.espresso.Espresso.pressBack()
            compose.onNodeWithText("Beta").assertIsDisplayed()
            menu.performClick()
            val all = context.getString(R.string.collection_all_works)
            drawerList().performScrollToNode(hasText(all))
            compose.onNodeWithText(all).performClick()
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.size == 2 }
            assertEquals(LibraryFilter.All, vm.uiState.value.selectedFilter)
        } finally {
            vm.viewModelScope.cancel()
            db.close()
            context.deleteDatabase(name)
        }
    }

    @Test fun bulkCopyAndRemoveBeyondSqliteParameterLimit() = runBlocking {
        val name = "favorite-batch-${UUID.randomUUID()}"
        val db = YogurtDatabase.open(context, name)
        try {
            val ids = (1..1100).map { "work-$it" }
            db.withTransaction { ids.forEach { db.workDao().insertWork(Work(it, it)) } }
            val favorites = db.favoriteDao()
            val source = favorites.observe().first().single().collection.id
            val target = favorites.create("Copy")
            favorites.setMembership(source, ids, true)
            favorites.setMembership(target, ids.take(10), true)
            favorites.setMembership(target, ids + "missing", true)
            favorites.setMembership(source, ids.drop(1), false)
            val groups = favorites.observe().first().associate { it.collection.id to it.workIds }
            assertEquals(setOf(ids.first()), groups[source])
            assertEquals(ids.toSet(), groups[target])
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test fun changingAndDeletingDefaultPreservesOtherMembershipsAcrossRestart() = runBlocking {
        val name = "favorite-store-${UUID.randomUUID()}"
        var db = YogurtDatabase.open(context, name)
        try {
            val favorites = db.favoriteDao()
            db.workDao().insertWork(Work("a", "A"))
            val original = favorites.observe().first().single().collection.id
            val second = favorites.create("  Sleep  ")
            assertTrue(second > 0)
            assertEquals(-1L, favorites.create("sleep"))
            favorites.toggleDefault("a")
            favorites.setDefault(second)
            favorites.toggleDefault("a")
            assertTrue(favorites.rename(second, "Relax"))
            db.close()
            db = YogurtDatabase.open(context, name)
            val reopened = db.favoriteDao()
            val groups = reopened.observe().first()
            assertEquals("Relax", groups.single { it.collection.isDefault }.collection.name)
            assertTrue(groups.all { it.workIds == setOf("a") })
            reopened.delete(second)
            reopened.delete(original)
            val remaining = reopened.observe().first().single()
            assertTrue(remaining.collection.isDefault)
            assertEquals(setOf("a"), remaining.workIds)
            db.workDao().deleteWork(db.workDao().getWorkById("a")!!)
            assertTrue(reopened.observe().first().single().workIds.isEmpty())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
        Unit
    }
}
