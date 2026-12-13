package cc.onsei.yogurt.ui.library

import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.compose.runtime.collectAsState
import cc.onsei.yogurt.data.db.DownloadRecord
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.YogurtApplication
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

class WorkDeletionTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun multiSelectCancelAndDeleteOnlyIndependentWorks() {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repository = LibraryRepository(db)
        val app = cc.onsei.yogurt.YogurtApplication.instance
        val vm = compose.runOnUiThread { LibraryViewModel(repository, app.playbackManager,
            WorkDeletionManager(app, repository, app.playbackManager)) }
        val id = UUID.randomUUID()
        val works = listOf("Alpha", "Beta", "Group", "Neighbor").map { name ->
            val folder = requireNotNull(context.getExternalFilesDir(null)).resolve("library/$id-$name")
            check(folder.mkdirs())
            folder.resolve("audio.mp3").writeText("test fixture")
            Work("$id-$name", name, localPath = folder.absolutePath)
        }
        val group = File(works[2].localPath!!)
        group.resolve("RJ98000001").mkdir()
        try {
            runBlocking {
                works.forEach { db.workDao().insertWork(it) }
                val coll = db.favoriteDao().create("Favorites")
                db.favoriteDao().setMembership(coll, works.map { it.id }, true)
            }
            compose.setContent {
                LibraryScreen(viewModel = vm)
                WorkDeletionDialog(vm.workDeletion.collectAsState().value, vm::confirmDeletion, vm::retryDeletion, vm::dismissDeletion)
            }
            compose.waitUntil(10000) { vm.uiState.value.filteredWorks.size == works.size }
            fun reveal(index: Int) {
                compose.onNode(hasScrollToIndexAction()).performScrollToKey(works[index].id)
            }
            reveal(0)
            compose.onNodeWithText("Alpha").performTouchInput { longClick() }
            reveal(1)
            compose.onNodeWithText("Beta").performClick()
            reveal(2)
            compose.onNodeWithText("Group").performClick()
            fun openDialog() {
                compose.onNodeWithContentDescription(context.getString(R.string.delete_local_more)).performClick()
                compose.onNodeWithText(context.getString(R.string.delete_local_action)).performClick()
                compose.onNodeWithText(context.getString(R.string.delete_local_confirm, 3)).assertIsDisplayed()
            }
            openDialog()
            compose.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
            assertTrue(works.all { File(it.localPath!!).isDirectory })
            openDialog()
            compose.onNodeWithText(context.getString(R.string.delete_local_files)).performClick()
            compose.waitUntil(15000) { vm.workDeletion.value is WorkDeletion.Result }
            val result = vm.workDeletion.value as WorkDeletion.Result
            assertEquals(setOf(works[0].id, works[1].id), result.deleted)
            assertEquals(listOf(works[2] to R.string.delete_local_unsafe), result.failures)
            assertTrue(works.take(2).none { File(it.localPath!!).exists() })
            assertTrue(group.resolve("RJ98000001").isDirectory)
            assertTrue(File(works.last().localPath!!, "audio.mp3").isFile)
            runBlocking {
                assertEquals(works.drop(2).map { it.id }.toSet(),
                    db.favoriteDao().backupGroups().single { it.collection.name == "Favorites" }.workIds.toSet())
            }
        } finally {
            vm.viewModelScope.cancel()
            works.forEach { File(it.localPath!!).deleteRecursively() }
            db.close()
        }
    }

    @Test fun detailDeletionSkipsBusyWorkThenStopsItsPlaybackOnConfirmedRetry() {
        val app = YogurtApplication.instance
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val stamp = UUID.randomUUID().toString()
        val folder = requireNotNull(context.getExternalFilesDir(null)).resolve("library/$stamp")
        check(folder.mkdirs())
        val work = Work(stamp, "Playing fixture", localPath = folder.path, allAudioFilesIndexed = true, attachmentsIndexed = true)
        val audio = folder.resolve("01.mp3")
        InstrumentationRegistry.getInstrumentation().context.assets.open("audio/cut-vbr.mp3").use { input ->
            val bytes = input.readBytes()
            audio.outputStream().use { output -> repeat(8) { output.write(bytes) } }
        }
        val track = Track(-System.nanoTime(), work.id, "Track", Uri.fromFile(audio).toString())
        val player = app.playbackManager
        val manager = WorkDeletionManager(app, repo, player)
        try {
            runBlocking {
                db.workDao().insertWork(work)
                db.trackDao().insertTrack(track)
                app.database.downloadDao().put(DownloadRecord(work.id, work.title, "Paused", stamp))
            }
            compose.setContent {
                WorkDetailScreen(work.id, {}, {}, repository = repo, onDeleteLocal = { manager.ask(listOf(it)) })
                WorkDeletionDialog(manager.state.collectAsState().value, { manager.confirm() },
                    { manager.recover() }, { manager.dismiss() })
            }
            compose.runOnUiThread { player.playWork(work, listOf(track)) }
            compose.waitUntil(10000) { player.playerState.value.isPlaying }
            compose.onNodeWithContentDescription(context.getString(R.string.delete_local_more)).performClick()
            compose.onNodeWithText(context.getString(R.string.delete_local_action)).performClick()
            compose.onNodeWithText(context.getString(R.string.delete_local_stop)).performClick()
            compose.waitUntil(10000) { manager.state.value is WorkDeletion.Result }
            compose.onNodeWithText(context.getString(R.string.delete_local_busy)).assertExists()
            assertTrue(audio.exists())
            assertEquals(track.id, player.playerState.value.currentTrack?.id)
            runBlocking { app.database.downloadDao().remove(work.id) }
            compose.onNodeWithText(context.getString(R.string.delete_local_retry)).performClick()
            compose.waitUntil(10000) {
                compose.onAllNodesWithText(context.getString(R.string.delete_local_stop)).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithText(context.getString(R.string.delete_local_stop)).performClick()
            compose.waitUntil(10000) { (manager.state.value as? WorkDeletion.Result)?.deleted?.contains(work.id) == true }
            assertFalse(folder.exists())
            assertTrue(player.playerState.value.tracks.none { it.workId == work.id })
        } finally {
            compose.runOnUiThread { player.removeExcludedTracks(setOf(track.id)) }
            runBlocking { app.database.downloadDao().remove(work.id) }
            db.close()
            folder.deleteRecursively()
        }
    }

    @Test fun refreshFindsOnlyWorksPlacedBackAfterDeletion() = runBlocking {
        val grant = InstrumentationRegistry.getArguments().getString("deletionTestTree")
        assumeNotNull(grant)
        val tree = Uri.parse(grant)
        val resolver = context.contentResolver
        val dirs = WorkDirectories(context)
        val registered = tree.toString() in dirs.roots.first()
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val group = requireNotNull(Docs.createDocument(resolver, treeDocument(tree), Docs.Document.MIME_TYPE_DIR,
            "Deletion refresh ${UUID.randomUUID()}"))
        val id = "RJ" + java.util.concurrent.ThreadLocalRandom.current().nextInt(97000000, 97999999)
        fun copyAlbum(): Uri {
            val album = requireNotNull(Docs.createDocument(resolver, group, Docs.Document.MIME_TYPE_DIR, id))
            val track = requireNotNull(Docs.createDocument(resolver, album, "audio/mpeg", "01.mp3"))
            InstrumentationRegistry.getInstrumentation().context.assets.open("audio/cut-vbr.mp3").use { input ->
                requireNotNull(resolver.openOutputStream(track)).use { output -> input.copyTo(output) }
            }
            return album
        }
        suspend fun refresh() = repo.scanRoots(context, setOf(tree.toString()), dirs, onlyNewWorks = true, pullToRefresh = true)
        try {
            if (!registered) dirs.addRoot(tree)
            val original = repo.importFromFolder(context, copyAlbum()).getOrThrow()
            repo.deleteLocalWork(context, original, listOf(tree.toString()))
            refresh()
            assertNull(repo.getWorkById(id))
            val next = copyAlbum()
            delay(AUDIO_WRITE_QUIET_MS + 100)
            refresh()
            val rediscovered = requireNotNull(repo.getWorkById(id))
            assertEquals(workPathForCopy(context, next.toString()), deletionPath(context, rediscovered.localPath!!))
            assertEquals(1, db.trackDao().scanRecords(id).size)
            repo.deleteLocalWork(context, rediscovered, listOf(tree.toString()))
            assertTrue(folderChildren(resolver, group).isEmpty())
        } finally {
            try {
                Docs.deleteDocument(resolver, group)
                if (!registered) dirs.removeRoot(tree.toString(), repo)
            } finally { db.close() }
        }
        Unit
    }

    @Test fun safDeletesOnlyConfirmedChildAndProtectsScanRoots() = runBlocking {
        val grant = InstrumentationRegistry.getArguments().getString("deletionTestTree")
        assumeNotNull(grant)
        val tree = Uri.parse(grant)
        val resolver = context.contentResolver
        fun folder(parent: Uri, name: String) = requireNotNull(Docs.createDocument(resolver,
            treeDocument(parent), Docs.Document.MIME_TYPE_DIR, name))
        val group = folder(tree, "Yogurt-delete-test-${UUID.randomUUID()}")
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        try {
            val target = folder(group, "RJ98000002")
            val sibling = folder(group, "RJ98000003")
            folder(target, "RJ98000002")
            val a = Work("a", "A", localPath = target.toString())
            val b = Work("b", "B", localPath = sibling.toString())
            db.workDao().insertWork(a)
            db.workDao().insertWork(b)
            try {
                repo.deleteLocalWork(context, a, listOf(target.toString()))
                fail("A selected scan root must be protected")
            } catch (e: WorkDeletionIssue) { assertEquals(R.string.delete_local_unsafe, e.messageId) }
            repo.deleteLocalWork(context, a, listOf(group.toString()))
            assertEquals(listOf(documentId(sibling)), folderChildren(resolver, group).map { documentId(it.uri) })
            assertNull(repo.getWorkById(a.id))
            assertEquals(b, repo.getWorkById(b.id))
        } finally {
            try { Docs.deleteDocument(resolver, group) } finally { db.close() }
        }
        Unit
    }
}
