package cc.onsei.yogurt.dlsite

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.WorkGenreDetails
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.model.GenreLabel
import cc.onsei.yogurt.data.model.WorkGenre
import cc.onsei.yogurt.ui.library.LibraryTag
import cc.onsei.yogurt.data.model.WorkTag
import cc.onsei.yogurt.data.repository.GenreUpdates
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.WorkMetadataRepository
import cc.onsei.yogurt.ui.library.LibraryScreen
import cc.onsei.yogurt.ui.library.LibraryViewModel
import cc.onsei.yogurt.ui.library.WorkDetailScreen
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.Locale

class LocalizedGenreTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun genreIdsSurviveIdenticalNamesAndOverrideAmbiguousAliases() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        try {
            val id = "RJ123456"
            db.workDao().insertWork(Work(id, "Hair"))
            db.workMetadataDao().addTags(listOf(WorkTag(id, "短髮")))
            val repo = WorkMetadataRepository(db) { _, _ ->
                parseProduct(id, """[{"workno":"$id","work_name":"Hair","genres":[
                    {"id":"166","name":"短髮"},{"id":478,"name":"短髮"}]}]""")
            }
            repo.refresh(id, "zh_TW")
            val catalog = YogurtApplication.instance.genreCatalog
            val details = db.workMetadataDao().observe(id).first()!!
            assertEquals(listOf(WorkTag(id, "短髮")), details.tags)
            assertEquals(setOf(166, 478), details.genres.map { it.genre.genreId }.toSet())
            assertEquals(setOf("Short Hair", "Short Hair (Male)"), details.genres.map {
                LibraryTag.official(it.genre.genreId, it.genre.name, it.labels, catalog).label("en_US")
            }.toSet())
            assertNull(catalog[999999])
            assertTrue("NTR" in catalog[48]!!.searchNames)
            assertFalse("NTR" in catalog[529]!!.searchNames)
            assertTrue("纯爱/甜蜜" in catalog[4]!!.searchNames)
        } finally { db.close() }
    }

    @Test fun newAndRenamedLabelsSurviveRefreshAcrossWorks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val first = "RJ123456"
        val second = "RJ123457"
        try {
            db.workDao().insertWork(Work(first, first))
            db.workDao().insertWork(Work(second, second))
            val repo = WorkMetadataRepository(db) { id, locale ->
                val genres = if (locale == "en_US") """{"id":237,"name":"New English label"},
                    {"id":999999,"name":"New genre"},{"id":999999,"name":"New genre"}"""
                    else """{"id":999999,"name":"新分類"},{"id":777777,"name_base":"日本語原名"}"""
                parseProduct(id, """[{"workno":"$id","work_name":"Work","genres":[$genres]}]""")
            }
            repo.refresh(first, "en_US")
            repo.refresh(second, "zh_TW")
            val dao = db.workMetadataDao()
            val catalog = YogurtApplication.instance.genreCatalog
            fun labels(id: Int, rows: List<WorkGenreDetails>): LibraryTag {
                val row = rows.single { it.genre.genreId == id }
                return LibraryTag.official(id, row.genre.name, row.labels, catalog)
            }
            val original = dao.observe(first).first()!!.genres
            val renamed = labels(237, original)
            assertEquals("New English label", renamed.label("en_US"))
            assertTrue(renamed.matches("Angel / Demon"))
            assertTrue(renamed.matches("New English label"))
            val fresh = labels(999999, original)
            assertEquals("新分類", fresh.label("zh_TW"))
            assertEquals("New genre", fresh.label("en_US"))
            assertTrue(fresh.matches("新分類"))
            repo.refresh(first, "zh_TW")
            val updated = dao.observe(first).first()!!.genres
            assertEquals(setOf(999999, 777777), updated.map { it.genre.genreId }.toSet())
            assertEquals("New genre", labels(999999, updated).label("en_US"))
            assertEquals("ja_JP", updated.single { it.genre.genreId == 777777 }.labels.single().locale)
        } finally { db.close() }
    }

    @Test fun catalogRefreshMergesByIdAndPreservesLastGoodLabelsOnFailure() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val prefs = context.getSharedPreferences("test_genre_sync", 0)
        prefs.edit().clear().commit()
        try {
            val dao = db.workMetadataDao()
            val work = "local_genre_sync"
            db.workDao().insertWork(Work(work, work))
            dao.addGenres(listOf(WorkGenre(work, 9001, "Original"), WorkGenre(work, 9002, "Unlisted")))
            dao.updateGenreLabels(listOf(GenreLabel(9002, "en_US", "Last known")))
            var clock = 1000L
            var calls = 0
            var fail = false
            val updates = GenreUpdates(dao, prefs, { locale ->
                calls++
                if (fail && locale == "ja_JP") throw IOException()
                mapOf(9001 to "$locale-$clock")
            }, { clock })
            suspend fun label(id: Int, locale: String) = dao.observe(work).first()!!.genres
                .single { it.genre.genreId == id }.labels.single { it.locale == locale }.name

            updates.refreshIfDue()
            updates.refreshIfDue()
            assertEquals(4, calls)
            assertEquals("zh_TW-1000", label(9001, "zh_TW"))
            assertEquals("Last known", label(9002, "en_US"))
            clock += TimeUnit.DAYS.toMillis(7)
            fail = true
            updates.refreshIfDue()
            val attempts = calls
            updates.refreshIfDue()
            assertEquals(attempts, calls)
            assertEquals("zh_TW-1000", label(9001, "zh_TW"))
            clock += TimeUnit.HOURS.toMillis(1)
            fail = false
            updates.refreshIfDue()
            assertEquals("en_US-$clock", label(9001, "en_US"))
        } finally {
            prefs.edit().clear().commit()
            db.close()
        }
    }

    @Test fun tappingIdenticalLabelsSelectsOnlyTheClickedId() {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val library = LibraryRepository(db)
        val vm = compose.runOnUiThread { LibraryViewModel(library) }
        try {
            runBlocking {
                for (work in listOf("personal", "one", "both")) db.workDao().insertWork(Work(work, work, createdAt = if (work == "both") 2 else 1))
                db.workMetadataDao().addGenres(listOf(
                    WorkGenre("both", 166, "短髮"), WorkGenre("both", 478, "短髮"), WorkGenre("one", 166, "短髮")))
                db.workMetadataDao().addTags(listOf(WorkTag("personal", "短髮")))
            }
            compose.setContent {
                val config = Configuration(context.resources.configuration).apply { setLocale(Locale.TAIWAN) }
                CompositionLocalProvider(LocalConfiguration provides config) { LibraryScreen(viewModel = vm) }
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("短髮 (#478)").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("短髮 (#478)").performScrollTo().performClick()
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf("both") }
            val input = compose.onNode(hasSetTextAction())
            input.assertTextContains("\$genre:478\$")
            compose.onNodeWithText("tag:短髮 (#478)").assertIsDisplayed()
            input.performTextReplacement("\$tag:短髮\$")
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.size == 3 }
            input.performTextReplacement("\$tag:短髮\$ \$-genre:166\$")
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf("personal") }
        } finally {
            vm.viewModelScope.cancel()
            db.close()
        }
    }

    @Test fun cachedCardsAndDetailsSwitchOfflineAndKeepMultilingualFilters() {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val library = LibraryRepository(db)
        val vm = compose.runOnUiThread { LibraryViewModel(library) }
        val language = mutableStateOf("zh-TW")
        val details = mutableStateOf(false)
        val id = "local_genre"
        try {
            runBlocking {
                db.workDao().insertWork(Work(id, "A"))
                db.workDao().insertWork(Work("other", "B"))
                db.workMetadataDao().addGenres(listOf(
                    WorkGenre(id, 237, "天使/悪魔"),
                    WorkGenre(id, 1, "学校/学園"),
                    WorkGenre(id, 999999, "My new genre"),
                ))
                db.workMetadataDao().addTags(listOf(WorkTag("other", "学校/学園")))
            }
            compose.setContent {
                val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language.value)) }
                CompositionLocalProvider(LocalConfiguration provides config) {
                    if (details.value) WorkDetailScreen(id, {}, { filter ->
                        vm.filterFromDetails(filter)
                        details.value = false
                    }, library, metadata = WorkMetadataRepository(db))
                    else LibraryScreen(viewModel = vm)
                }
            }
            fun waitFor(text: String) = compose.waitUntil(5000) {
                compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
            }
            waitFor("天使/惡魔")
            compose.onNodeWithText("學校/校園").performScrollTo().performClick()
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf(id) }
            compose.runOnIdle { language.value = "en" }
            waitFor("Angel / Demon")
            compose.onNodeWithText("School / Academy").assertIsDisplayed()
            compose.onNodeWithText("tag:School / Academy").assertIsDisplayed()
            val input = compose.onNode(hasSetTextAction())
            input.assertTextContains("\$genre:1\$")
            input.performTextReplacement("\$tag:学校/学園\$ \$-tag:Angel / Demon\$")
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf("other") }
            compose.onNodeWithText("学校/学園").assertIsDisplayed()
            compose.runOnIdle {
                details.value = true
                language.value = "zh-CN"
            }
            waitFor("天使/恶魔")
            compose.onNodeWithText("学校/学园").performScrollTo().assertIsDisplayed()
            compose.runOnIdle { language.value = "ja" }
            waitFor("天使/悪魔")
            compose.onNodeWithText("学校/学園").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("My new genre").performScrollTo().assertIsDisplayed()
            runBlocking {
                db.workDao().insertWork(Work("peer", "Peer"))
                db.workMetadataDao().addGenres(listOf(WorkGenre("peer", 1, "学校/学園")))
            }
            compose.onNodeWithText("学校/学園").performScrollTo().performClick()
            compose.onNode(hasSetTextAction()).assertTextContains("\$-tag:Angel / Demon\$ \$genre:1\$", substring = false)
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf("peer") }
            compose.onNodeWithText("Peer").assertIsDisplayed()
        } finally {
            vm.viewModelScope.cancel()
            db.close()
        }
    }
}
