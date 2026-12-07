package cc.onsei.yogurt.dlsite

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.ui.revealListItem
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.DLSITE_TRANSLATOR
import cc.onsei.yogurt.data.db.DLSITE_VOICE_ACTOR
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.*
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.LookupResult
import cc.onsei.yogurt.data.repository.WorkMetadataRepository
import androidx.lifecycle.viewModelScope
import cc.onsei.yogurt.ui.library.LibraryScreen
import cc.onsei.yogurt.ui.library.LibraryViewModel
import cc.onsei.yogurt.ui.library.SearchField
import cc.onsei.yogurt.ui.library.WorkFilter
import cc.onsei.yogurt.ui.library.WorkDetailScreen
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.UUID

class WorkMetadataTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val rj = "RJ01729385"

    @Test fun cacheSurvivesRestartAndRefreshPreservesLocalData() = runBlocking {
        val name = "metadata-${UUID.randomUUID()}"
        fun open() = YogurtDatabase.open(app, name)
        var db = open()
        val local = "local_fixture"
        try {
            db.workDao().insertWork(Work(local, "Local title"))
            db.favoriteDao().toggleDefault(local)
            db.workMetadataDao().addTags(listOf(WorkTag(local, "Personal")))
            db.workMetadataDao().addCredits(listOf(WorkCredit(local, "Illustrator", "illustrator")))
            var calls = 0
            var repo = WorkMetadataRepository(db) { _, _ ->
                calls++
                parseProduct(rj, """[{"workno":"$rj","work_name":"Title","maker_name":"Circle",
                  "creaters":{"voice_by":[{"name":"Actor"},{"name":"Actor"}]},"genres":[{"name":"Test"}]}]""")
            }
            assertEquals(LookupResult.NotFound, repo.refresh(local, "ja_JP"))
            assertEquals(0, calls)
            assertEquals(LookupResult.Ready, repo.refresh(local, "ja_JP", linkRj = rj))
            List(2) { async { repo.refresh(local, "ja_JP") } }.awaitAll()
            assertEquals(1, calls)
            db.close()
            db = open()
            repo = WorkMetadataRepository(db) { _, _ -> throw IOException() }
            assertEquals(LookupResult.Ready, repo.refresh(local, "ja_JP"))
            assertEquals(LookupResult.Unavailable, repo.refresh(local, "ja_JP", force = true))
            val details = db.workMetadataDao().observe(local).first()!!
            assertEquals("Local title", details.work.title)
            assertEquals("Title", details.work.dlsiteTitle)
            assertEquals("Circle", details.work.circleName)
            assertTrue(local in db.favoriteDao().observe().first().single().workIds)
            assertEquals(setOf("Test", "Personal"), details.tags.map { it.name }.toSet())
            assertEquals(setOf("Actor","Illustrator"), details.credits.map { it.name }.toSet())
            repo = WorkMetadataRepository(db) { _, _ -> ProductMetadata("Titre", null, emptyList(), listOf(ProductGenre("New"))) }
            assertEquals(LookupResult.Ready, repo.refresh(local, "en_US"))
            val updated = db.workMetadataDao().observe(local).first()!!
            assertEquals(setOf("New", "Personal"), updated.tags.map { it.name }.toSet())
            assertEquals(listOf("Illustrator"), updated.credits.map { it.name })
            repo = WorkMetadataRepository(db) { _, _ -> parseProduct("RJ123456", "[]") }
            assertEquals(LookupResult.NotFound, repo.refresh(local, "en_US", linkRj = "RJ123456"))
            assertEquals(rj, db.workDao().getWorkById(local)!!.dlsiteWorkId)
        } finally { db.close(); app.deleteDatabase(name) }
        Unit
    }

    @Test fun translatedEditionRepairsOldCacheAndRetriesWhenOriginalIsUnavailable() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val original = "RJ01720973"
        val edition = parseProduct(rj, """[{"workno":"$rj","work_name":"中文標題","maker_name":"Translator",
            "translation_info":{"is_child":true,"original_workno":"$original","parent_workno":"RJ01729384"},
            "creaters":{"voice_by":[{"name":"Edition cast"}]},"genres":[{"name":"Edition tag"}]}]""")
        var available = false
        val requests = mutableListOf<String>()
        val repo = WorkMetadataRepository(db) { requested, _ ->
            requests.add(requested)
            when (requested) {
                rj -> edition
                original -> if (available) ProductMetadata("原題", "Original circle", emptyList(), emptyList())
                    else throw ProductNotFound()
                else -> error("Unexpected product $requested")
            }
        }
        try {
            db.workDao().insertWork(Work(rj, "My title", circleName = "Translator", dlsiteWorkId = rj,
                dlsiteTitle = "中文標題", metadataLocale = "zh_TW"))
            val collection = db.favoriteDao().create("Personal")
            db.favoriteDao().setMembership(collection, listOf(rj), true)
            assertEquals(LookupResult.OriginalUnavailable, repo.refresh(rj, "zh_TW"))
            val partial = db.workMetadataDao().observe(rj).first()!!
            assertNull(partial.work.circleName)
            assertEquals(setOf(WorkCredit(rj, "Edition cast", DLSITE_VOICE_ACTOR),
                WorkCredit(rj, "Translator", DLSITE_TRANSLATOR)), partial.credits.toSet())
            assertEquals(listOf("Edition tag"), partial.tags.map { it.name })
            available = true
            assertEquals(LookupResult.Ready, repo.refresh(rj, "zh_TW"))
            assertEquals(LookupResult.Ready, repo.refresh(rj, "zh_TW"))
            assertEquals(listOf(rj, original, rj, original), requests)
            val work = db.workDao().getWorkById(rj)!!
            assertEquals("Original circle", work.circleName)
            assertEquals("My title", work.title)
            assertEquals("中文標題", work.dlsiteTitle)
            assertEquals(rj, work.dlsiteWorkId)
            assertTrue(rj in db.favoriteDao().observe().first().single { it.collection.id == collection }.workIds)
            available = false
            assertEquals(LookupResult.OriginalUnavailable, repo.refresh(rj, "zh_TW", force = true))
            assertEquals("Original circle", db.workDao().getWorkById(rj)!!.circleName)
        } finally { db.close() }
    }

    @Test fun onlyFollowValidOriginalRjReferences() {
        fun edition(info: String) = parseProduct(rj, """[{"workno":"$rj","work_name":"Title","translation_info":$info}]""").translation
        assertNull(edition("""{"is_original":true,"original_workno":null}"""))
        assertEquals(TranslationEdition("RJ01720973"), edition("""{"is_parent":true,"original_workno":"RJ01720973"}"""))
        for (id in listOf("", rj, "RJ123/other", "BJ123")) {
            assertEquals(TranslationEdition(null), edition("""{"is_child":true,"original_workno":"$id"}"""))
        }
    }

    @Test fun cachedEditionGainsTranslatorAndRelinkingDropsTheCredit() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val local = "local_cached"
        val original = "RJ01720973"
        val parent = "RJ01729384"
        val repo = WorkMetadataRepository(db) { requested, _ ->
            when (requested) {
                rj -> ProductMetadata("Edition", "Translator", null, null, TranslationEdition(original, "Translator"))
                original -> ProductMetadata("Original", "Circle", null, null)
                parent -> parseProduct(parent, """[{"workno":"$parent","work_name":"Parent","maker_name":"Translation platform",
                    "translation_info":{"is_parent":true,"original_workno":"$original"}}]""")
                else -> error("Unexpected product $requested")
            }
        }
        try {
            db.workDao().insertWork(Work(local, "Local", dlsiteWorkId = rj, circleName = "Circle",
                metadataVersion = 1, metadataLocale = "zh_TW"))
            val illustrator = WorkCredit(local, "Translator", "illustrator")
            val dao = db.workMetadataDao()
            dao.addCredits(listOf(illustrator))
            assertEquals(LookupResult.Ready, repo.refresh(local, "zh_TW"))
            assertEquals(setOf(illustrator, WorkCredit(local, "Translator", DLSITE_TRANSLATOR)),
                dao.observe(local).first()!!.credits.toSet())
            assertEquals(LookupResult.Ready, repo.refresh(local, "zh_TW", linkRj = parent))
            val details = dao.observe(local).first()!!
            assertEquals(listOf(illustrator), details.credits)
            assertEquals("Circle", details.work.circleName)
        } finally { db.close() }
    }

    @Test fun linkFromDetailsAndReadCreditsAndTags() {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val library = LibraryRepository(db)
        val id = "local_fixture"
        val repo = WorkMetadataRepository(db) { requested, _ ->
            when (requested) {
                rj -> ProductMetadata("Title", "Translator name", listOf("Actor"), listOf(ProductGenre("Tag")),
                    TranslationEdition("RJ01720973", "Translator name"))
                "RJ01720973" -> ProductMetadata("Original title", "Circle", null, null)
                else -> error("Unexpected product $requested")
            }
        }
        try {
            runBlocking { db.workDao().insertWork(Work(id, "Imported work")) }
            var selected: WorkFilter? = null
            var openedUri: String? = null
            val uriHandler = object : UriHandler {
                override fun openUri(uri: String) { openedUri = uri }
            }
            compose.setContent {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    WorkDetailScreen(id, {}, { selected = it }, library, metadata = repo)
                }
            }
            fun show(label: String) = compose.revealListItem(hasText(label))
            val productPage = compose.onNodeWithText(app.getString(R.string.work_product_page))
            productPage.assertDoesNotExist()
            compose.onNodeWithText(app.getString(R.string.work_translator)).assertDoesNotExist()
            show(app.getString(R.string.work_link_rj)).performClick()
            compose.onNode(hasSetTextAction()).performTextInput(rj.lowercase())
            compose.onNodeWithText(app.getString(android.R.string.ok)).performClick()
            show("Actor").performClick()
            assertEquals(WorkFilter(SearchField.Va, "Actor"), selected)
            show(app.getString(R.string.work_translator)).assertIsDisplayed()
            show("Translator name").performClick()
            assertEquals(WorkFilter(SearchField.Translator, "Translator name"), selected)
            show("Tag").performClick()
            assertEquals(WorkFilter(SearchField.Tag, "Tag"), selected)
            show(app.getString(R.string.work_circle, "Circle")).performClick()
            assertEquals(WorkFilter(SearchField.Circle, "Circle"), selected)
            show(app.getString(R.string.work_product_page)).performClick()
            assertEquals("https://www.dlsite.com/home/work/=/product_id/$rj.html", openedUri)
        } finally {
            compose.activityRule.scenario.close()
            db.close()
        }
    }

    @Test fun libraryCardUpdatesWithoutOpeningTheWork() {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val requested = CompletableDeferred<String>()
        val library = LibraryRepository(db) { requested.complete(it.id) }
        val vm = compose.runOnUiThread { LibraryViewModel(library) }
        try {
            runBlocking { db.workDao().insertWork(Work(rj, "Imported work")) }
            compose.setContent { LibraryScreen(viewModel = vm) }
            runBlocking {
                assertEquals(rj, withTimeout(5000) { requested.await() })
                db.workMetadataDao().addCredits(listOf(
                    WorkCredit(rj, "Alice", "voice_actor"), WorkCredit(rj, "Artist", "illustrator")))
                val source = WorkMetadataRepository(db) { _, _ ->
                    ProductMetadata("Title", "Studio", listOf("Alice", "Bob"), listOf(ProductGenre("Tag A"), ProductGenre("Tag B")))
                }
                source.refresh(rj, productLocale(app.resources.configuration.locales[0]))
            }
            compose.waitUntil(5000) { compose.onAllNodesWithText("Alice").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Alice").assertIsDisplayed()
            compose.onNodeWithText("Bob").assertIsDisplayed()
            compose.onNodeWithText("Studio").assertIsDisplayed()
            compose.onNodeWithText("Tag A").assertIsDisplayed()
            compose.onNodeWithText("Tag B").assertIsDisplayed()
            compose.onNodeWithText("Artist", substring = true).assertDoesNotExist()
            runBlocking {
                // A second work shares this cast and tag but carries the excluded ASMR tag.
                val other = "local_second"
                db.workDao().insertWork(Work(other, "Second work", circleName = "Studio"))
                db.workMetadataDao().addCredits(listOf(WorkCredit(other, "Bob")))
                db.workMetadataDao().addTags(listOf(WorkTag(other, "Tag A"), WorkTag(other, "ASMR")))
            }
            compose.onAllNodesWithText("Bob").onFirst().performScrollTo().performClick()
            compose.onAllNodesWithText("Tag A").onFirst().performScrollTo().performClick()
            compose.onAllNodesWithText("Studio").onFirst().performScrollTo().performClick()
            val input = compose.onNode(hasSetTextAction())
            val combined = "\$va:Bob\$ \$tag:Tag A\$ \$circle:Studio\$"
            input.assertTextContains(combined)
            input.performTextReplacement("$combined \$-tag: ASMR\$")
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf(rj) }
            compose.onNodeWithText("Second work").assertDoesNotExist()
            compose.onNodeWithText("-tag:ASMR").performScrollTo().performClick()
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf("local_second") }
            compose.onNodeWithText("tag:ASMR").performScrollTo().performClick()
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.map { it.id } == listOf(rj) }
            compose.onNodeWithContentDescription(app.getString(R.string.search_remove_condition, "-tag:ASMR"))
                .performScrollTo().performClick()
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.size == 2 }
            input.assertTextContains(combined)

        } finally {
            vm.viewModelScope.cancel()
            db.close()
        }
    }

    @Test fun productCoverFallsBackAndSurvivesRescan() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "covers").toFile()
        try {
            val album = root.resolve(rj).apply { mkdir() }
            album.resolve("01.wav").createNewFile()
            val title = album.resolve("Title.jpg").apply { createNewFile() }
            album.resolve("001-bonus.jpg").createNewFile()
            val localUri = android.net.Uri.fromFile(title).toString()
            val library = LibraryRepository(db)
            assertEquals(localUri, library.importFromDirectory(app, album).getOrThrow().coverUri)

            val url = "//img.dlsite.jp/mock_main.jpg"
            fun product(image: String) = parseProduct(rj, """[{"workno":"$rj","work_name":"Test","image_main":{"url":"$image"}}]""")
            assertNull(product("//unrelated.example/sample.jpg").coverUrl)
            var online = false
            val cached = "file:///product-cover"
            val metadata = WorkMetadataRepository(db, cacheCover = { requested ->
                assertEquals("https:$url", requested)
                if (!online) throw IOException()
                cached
            }) { _, _ -> product(url) }
            metadata.refresh(rj, "ja_JP")
            assertEquals(localUri, db.workDao().getWorkById(rj)!!.coverUri)
            online = true
            metadata.refresh(rj, "ja_JP")
            val rescanned = library.importFromDirectory(app, album).getOrThrow()
            assertEquals(cached, rescanned.coverUri)
            assertEquals(localUri, rescanned.localCoverUri)
            online = false
            metadata.refresh(rj, "ja_JP", force = true)
            assertEquals(cached, db.workDao().getWorkById(rj)!!.coverUri)
        } finally { db.close(); root.deleteRecursively() }
        Unit
    }

    @Test fun publicProductOnDevice() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveMetadata") == "true")
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "metadata-import").toFile()
        try {
            val album = root.resolve(rj).apply { mkdir() }
            album.resolve("01.wav").createNewFile()
            val source = WorkMetadataRepository(db)
            val imported = CompletableDeferred<LookupResult>()
            val library = LibraryRepository(db) { work ->
                launch { imported.complete(source.refresh(work.id, "zh_TW")) }
            }
            library.importFromDirectory(app, album).getOrThrow()
            assertEquals(LookupResult.Ready, withTimeout(20000) { imported.await() })
            val details = db.workMetadataDao().observe(rj).first()!!
            assertEquals("末期偶想", details.work.circleName)
            val cover = android.net.Uri.parse(requireNotNull(details.work.dlsiteCoverUri))
            app.contentResolver.openInputStream(cover).use {
                assertNotNull(android.graphics.BitmapFactory.decodeStream(it))
            }
            assertEquals(rj, details.work.dlsiteWorkId)
            assertNotEquals(rj, details.work.title)
            assertTrue(WorkCredit(rj, "book387", DLSITE_TRANSLATOR) in details.credits)
            assertTrue(WorkCredit(rj, "鈴白おと", DLSITE_VOICE_ACTOR) in details.credits)
            assertTrue(details.genres.any { it.genre.genreId == 237 && it.genre.name == "天使/惡魔" })
            assertEquals(1, library.getTracksForWork(rj).first().size)
        } finally { db.close(); root.deleteRecursively() }
        Unit
    }
}
