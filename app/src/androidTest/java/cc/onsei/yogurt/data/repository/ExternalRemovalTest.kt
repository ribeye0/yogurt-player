package cc.onsei.yogurt.data.repository

import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.util.UUID

/** Pass -e scanTestTree a writable scan root in an isolated test installation. */
class ExternalRemovalTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val dirs = WorkDirectories(context)
    private val root by lazy {
        val tree = InstrumentationRegistry.getArguments().getString("scanTestTree")
        assumeNotNull(tree)
        Uri.parse(tree)
    }
    private fun create(parent: Uri, name: String, type: String = Docs.Document.MIME_TYPE_DIR) =
        requireNotNull(Docs.createDocument(resolver, treeDocument(parent), type, name))

    @Test fun nestedDeletionAndRestoreKeepFavoritesAndProgress() = runBlocking {
        val roots = setOf(root.toString())
        check(dirs.roots.first().containsAll(roots))
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val opened = mutableListOf<Uri>()
        val repo = LibraryRepository(db, readAudioDuration = { _, uri -> opened.add(uri); 60000L })
        suspend fun scan(discover: Boolean = false, pull: Boolean = false) =
            repo.scanRoots(context, roots, dirs, onlyNewWorks = discover, pullToRefresh = pull)
        val group = create(root, "Group-${UUID.randomUUID()}")
        try {
            val first = create(group, "RJ98510001")
            create(first, "01.mp3", "audio/mpeg")
            val second = create(group, "RJ98510002")
            create(second, "02.mp3", "audio/mpeg")
            scan()
            val id = "RJ98510001"
            val track = repo.getTracksForWork(id).first().single()
            repo.savePlaybackProgress(track.id, 3456)
            repo.recordPlayedTrack(track.id, 12345)
            db.favoriteDao().setMembership(db.favoriteDao().create("Saved"), listOf(id), true)
            opened.clear()
            assertTrue(Docs.deleteDocument(resolver, first))
            assertEquals(1, scan(discover = true).removed)
            assertTrue(opened.isEmpty())
            assertFalse(repo.getAllWorks().first().any { it.id == id })
            assertTrue(repo.searchWorks(id).first().isEmpty())
            assertTrue(repo.recentlyPlayed().first().isEmpty())
            assertNull(repo.availableTrack(track.id))
            assertEquals(setOf(track.id), repo.unavailableTracks(listOf(track.id)))
            assertEquals(1, repo.getTracksForWork("RJ98510002").first().size)
            assertEquals(0, scan().removed)
            val restored = create(group, "RJ98510001")
            create(restored, "01.mp3", "audio/mpeg")
            delay(AUDIO_WRITE_QUIET_MS + 150)
            assertEquals(1, scan(discover = true, pull = true).scanned)
            assertEquals(track.id, repo.getTracksForWork(id).first().single().id)
            assertEquals(3456L, repo.availableTrack(track.id)?.lastPositionMs)
            assertTrue(db.favoriteDao().observe().first().single().workIds.contains(id))
            assertEquals(id, repo.recentlyPlayed().first().single().id)
            assertTrue(Docs.deleteDocument(resolver, group))
            assertEquals(2, scan(discover = true, pull = true).removed)
            assertTrue(repo.getAllWorks().first().none { it.id in setOf(id, "RJ98510002") })
        } finally {
            runCatching { Docs.deleteDocument(resolver, group) }
            db.close()
        }
        Unit
    }

    @Test fun fullScanPrunesOnlyMissingWorksAndHandlesAnEmptyAlbum() = runBlocking {
        val roots = setOf(root.toString())
        check(dirs.roots.first().containsAll(roots))
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db, readAudioDuration = { _, _ -> 60000L })
        suspend fun scan() = repo.scanRoots(context, roots, dirs)
        val group = create(root, "Local-${UUID.randomUUID()}")
        val first = create(root, "RJ98510003")
        try {
            val file = create(group, "01.mp3", "audio/mpeg")
            val bonus = create(group, "02.mp3", "audio/mpeg")
            create(first, "01.mp3", "audio/mpeg")
            scan()
            val local = repo.getAllWorks().first().single { it.localPath == group.toString() }
            assertTrue(Docs.deleteDocument(resolver, first))
            assertTrue(Docs.deleteDocument(resolver, bonus))
            assertEquals(1, scan().removed)
            assertEquals(1, repo.getTracksForWork(local.id).first().size)
            assertFalse(repo.getAllWorks().first().any { it.id == "RJ98510003" })
            assertTrue(Docs.deleteDocument(resolver, file))
            assertEquals(1, scan().removed)
            assertFalse(repo.getAllWorks().first().any { it.id == local.id })
            create(group, "01.mp3", "audio/mpeg")
            scan()
            assertTrue(repo.getAllWorks().first().any { it.id == local.id })
        } finally {
            runCatching { Docs.deleteDocument(resolver, first) }
            Docs.deleteDocument(resolver, group)
            db.close()
        }
        Unit
    }

    @Test fun movingAnRjWithinTheRootReusesTheTrackOnTheFirstScan() = runBlocking {
        val roots = setOf(root.toString())
        check(dirs.roots.first().containsAll(roots))
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db, readAudioDuration = { _, _ -> 60000L })
        val group = create(root, "Move-${UUID.randomUUID()}")
        try {
            val id = "RJ98510005"
            val original = create(group, id)
            create(original, "01.mp3", "audio/mpeg")
            repo.scanRoots(context, roots, dirs)
            val track = repo.getTracksForWork(id).first().single()
            repo.savePlaybackProgress(track.id, 1234)
            val destination = create(group, "New location")
            val moved = requireNotNull(Docs.moveDocument(resolver, original, group, destination))
            val result = repo.scanRoots(context, roots, dirs)
            assertEquals(0, result.skippedSources)
            assertEquals(moved.toString(), repo.getWorkById(id)?.localPath)
            val restored = repo.getTracksForWork(id).first().single()
            assertEquals(track.id, restored.id)
            assertEquals(1234L, restored.lastPositionMs)
        } finally {
            Docs.deleteDocument(resolver, group)
            db.close()
        }
        Unit
    }

    @Test fun inaccessibleParentDoesNotProveDeletion() {
        val uri = Docs.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:NoSuchGrant")
        val work = Docs.buildDocumentUriUsingTree(uri, "primary:NoSuchGrant/Albums/RJ98510004")
        val row = cc.onsei.yogurt.data.db.DocumentWork("RJ98510004", work.toString(), null, null, false, true)
        assertNull(SourcePresence(resolver).present(row, setOf(uri.toString())))
    }

    @Test fun publishedWorkOutsideScanRootsIsCheckedThroughItsParent() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db, readAudioDuration = { _, _ -> 60000L })
        val target = create(root, "RJ98510004")
        try {
            create(target, "01.mp3", "audio/mpeg")
            repo.publishTreeAndImport(context, null, null) { target }.getOrThrow()
            assertTrue(Docs.deleteDocument(resolver, target))
            assertEquals(1, repo.scanRoots(context, emptySet(), dirs).removed)
            assertTrue(repo.getAllWorks().first().isEmpty())
            val restored = create(root, "RJ98510004")
            create(restored, "01.mp3", "audio/mpeg")
            repo.scanRoots(context, emptySet(), dirs)
            assertEquals("RJ98510004", repo.getAllWorks().first().single().id)
        } finally {
            runCatching { Docs.deleteDocument(resolver, target) }
            db.close()
        }
        Unit
    }
}
