package cc.onsei.yogurt.data.repository

import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract as Docs
import android.util.Log
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test

/** Run with writable SAF grants in an isolated device-test installation. */
class LibraryDiscoveryTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context = runner.targetContext
    private val resolver = context.contentResolver
    private val dirs = WorkDirectories(context)
    private val sample by lazy { runner.context.assets.open("audio/cut-vbr.mp3").use { it.readBytes() } }

    private fun grant(argument: String): Uri {
        val value = InstrumentationRegistry.getArguments().getString(argument)
        assumeNotNull(value)
        return Uri.parse(value)
    }

    private fun folder(parent: Uri, name: String): Uri = requireNotNull(
        Docs.createDocument(resolver, treeDocument(parent), Docs.Document.MIME_TYPE_DIR, name))

    private fun audio(parent: Uri, name: String): Uri {
        val uri = requireNotNull(Docs.createDocument(resolver, treeDocument(parent), "audio/mpeg", name))
        requireNotNull(resolver.openOutputStream(uri)).use { it.write(sample) }
        return uri
    }

    @Test fun refreshAfterCopyOpensOnlyNewOrGrowingAudio() = runBlocking {
        val root = grant("bulkTestTree")
        val roots = setOf(root.toString())
        check(dirs.roots.first().containsAll(roots))
        val opened = mutableListOf<Uri>()
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db, readAudioDuration = { ctx, uri ->
            opened.add(uri)
            audioDurationMs(ctx, uri)
        })
        suspend fun discover() = repo.scanRoots(context, roots, dirs, onlyNewWorks = true, pullToRefresh = true)
        val group = folder(root, "Bulk discovery test")
        try {
            for (i in 1..300) audio(folder(group, "RJ${98980000 + i}"), "01.mp3")
            delay(AUDIO_WRITE_QUIET_MS + 150)
            assertTrue(discover().scanned >= 300)
            assertTrue(opened.size >= 300)
            opened.clear()
            val start = SystemClock.elapsedRealtime()
            assertEquals(0, discover().scanned)
            val unchangedMs = SystemClock.elapsedRealtime() - start
            assertTrue(opened.isEmpty())

            val newWork = folder(group, "RJ98980301")
            val first = audio(newWork, "01.mp3")
            delay(AUDIO_WRITE_QUIET_MS + 150)
            val nextStart = SystemClock.elapsedRealtime()
            assertEquals(1, discover().scanned)
            val addedMs = SystemClock.elapsedRealtime() - nextStart
            assertEquals(listOf(first), opened)
            Log.i("YogurtDiscoveryTest", "300 works: unchangedMs=$unchangedMs oldOpens=0 addedMs=$addedMs newOpens=1")
            val initial = db.trackDao().scanRecords("RJ98980301").single()
            repo.savePlaybackProgress(initial.id, 1234)
            // A later pull must still find the rest after the automatic follow-up window.
            val old = requireNotNull(repo.getWorkById("RJ98980301"))
            db.workDao().updateWork(old.copy(discoveryChangedAt = 1))
            val second = audio(newWork, "02.mp3")
            delay(AUDIO_WRITE_QUIET_MS + 150)
            opened.clear()
            assertEquals(0, repo.scanRoots(context, roots, dirs, onlyNewWorks = true).scanned)
            assertEquals(1, discover().scanned)
            assertEquals(listOf(second), opened)
            assertEquals(1234L, db.trackDao().scanRecords(old.id).single { it.id == initial.id }.lastPositionMs)

            requireNotNull(resolver.openOutputStream(first, "wa")).use { it.write(sample) }
            delay(AUDIO_WRITE_QUIET_MS + 150)
            opened.clear()
            assertEquals(1, discover().scanned)
            assertEquals(listOf(first), opened)
        } finally {
            try { Docs.deleteDocument(resolver, group) } finally { db.close() }
        }
        Unit
    }

    @Test fun overlappingGrantsDuplicateProductAndExcludedBonus() = runBlocking {
        val parent = grant("scanTestTree")
        val nested = grant("overlappingTestTree")
        val other = grant("alternativeTestTree")
        val roots = setOf(parent, nested, other).map { it.toString() }.toSet()
        check(dirs.roots.first().containsAll(roots))
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val original = folder(nested, "RJ98980999")
        val copy = folder(other, "RJ98980999")
        try {
            val audible = audio(original, "01.mp3")
            val bonus = folder(original, "Bonus")
            audio(bonus, "02.mp3")
            audio(copy, "different.mp3")
            repo.setFolderExcluded(context, bonus, true)
            repo.scanRoots(context, setOf(nested.toString()), dirs)
            val initial = db.trackDao().scanRecords("RJ98980999")
            val track = initial.single { !it.excluded }
            assertEquals(documentId(audible), documentId(Uri.parse(track.fileUri)))
            assertEquals(1, initial.count { it.excluded })
            repo.savePlaybackProgress(track.id, 1234)
            val collection = db.favoriteDao().create("Overlap")
            db.favoriteDao().setMembership(collection, listOf(track.workId), true)
            delay(AUDIO_WRITE_QUIET_MS + 150)
            val result = repo.scanRoots(context, roots, dirs, onlyNewWorks = true)
            assertTrue(result.skippedSources >= 1)
            val rows = db.trackDao().scanRecords(track.workId)
            assertEquals(initial.map { it.fileUri }, rows.map { it.fileUri })
            assertEquals(listOf(track.id), rows.filterNot { it.excluded }.map { it.id })
            dirs.removeRoot(parent.toString(), repo)
            assertEquals(1234L, db.trackDao().scanRecords(track.workId).single { it.id == track.id }.lastPositionMs)
            assertTrue(db.favoriteDao().observe().first().any { track.workId in it.workIds })
            resolver.openInputStream(Uri.parse(track.fileUri))!!.use { assertTrue(it.read() >= 0) }
        } finally {
            try {
                dirs.addRoot(parent)
                Docs.deleteDocument(resolver, original)
                Docs.deleteDocument(resolver, copy)
            } finally { db.close() }
        }
        Unit
    }
}
