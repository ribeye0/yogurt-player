package cc.onsei.yogurt.download

import android.net.Network
import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.repository.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SharedDownloadFolderTest {
    @Test fun localZipUsesSelectedDocumentAndProtectsExistingAudio() = runBlocking {
        val location = InstrumentationRegistry.getArguments().getString("testMusicTree")
        assumeTrue(location != null)
        val music = Uri.parse(location)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        fun create(parent: Uri, mime: String, name: String) =
            requireNotNull(Docs.createDocument(resolver, treeDocument(parent), mime, name))
        val root = create(music, Docs.Document.MIME_TYPE_DIR, "Yogurt-zip-test-${UUID.randomUUID()}")
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        try {
            val destination = create(root, Docs.Document.MIME_TYPE_DIR, "Albums")
            val id = "RJ98763215"
            val input = create(root, "application/zip", "voice.zip")
            val audio = "$id/音声/01.mp3"
            fun writeZip(path: String, data: ByteArray) {
                ZipOutputStream(requireNotNull(resolver.openOutputStream(input, "wt"))).use { zip ->
                    zip.putNextEntry(ZipEntry(path))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
            writeZip(audio, byteArrayOf(1, 2, 3))
            repeat(2) { assertEquals(id, LocalWorkArchive.import(context, repo, input, destination)) }
            val track = repo.getTracksForWork(id).first().single()
            assertEquals(audio, track.relativeAudioPath())
            writeZip(audio, byteArrayOf(4, 5, 6))
            val conflict = runCatching { LocalWorkArchive.import(context, repo, input, destination) }.exceptionOrNull()
            assertEquals(DownloadIssue.Conflict, (conflict as? TransferFailure)?.issue)
            assertArrayEquals(byteArrayOf(1, 2, 3), resolver.openInputStream(Uri.parse(track.fileUri))!!.use { it.readBytes() })
            writeZip("notes.txt", byteArrayOf(1))
            val empty = runCatching { LocalWorkArchive.import(context, repo, input, destination) }.exceptionOrNull()
            assertEquals(DownloadIssue.Archive, (empty as? TransferFailure)?.issue)
            resolver.openOutputStream(input, "wt")!!.use { it.write(byteArrayOf(0)) }
            assertTrue(runCatching { LocalWorkArchive.import(context, repo, input, destination) }.isFailure)
            assertEquals(listOf(id), folderChildren(resolver, destination).map { it.name })
            assertEquals(listOf(track), repo.getTracksForWork(id).first())
        } finally {
            Docs.deleteDocument(resolver, root)
            db.close()
        }
        Unit
    }

    @Test fun unnumberedZipKeepsFavoritesAndFiltersOnlyKnownShortTracks() = runBlocking {
        val tree = InstrumentationRegistry.getArguments().getString("testMusicTree")
        assumeTrue(tree != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        fun create(parent: Uri, mime: String, name: String) =
            requireNotNull(Docs.createDocument(resolver, treeDocument(parent), mime, name))
        val root = create(Uri.parse(tree), Docs.Document.MIME_TYPE_DIR, "Yogurt-ownership-${UUID.randomUUID()}")
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val prefs = UserPreferencesRepository(context)
        val initial = prefs.filterShortAudioSeconds.first()
        try {
            prefs.setFilterShortAudioSeconds(5)
            val old = create(root, Docs.Document.MIME_TYPE_DIR, "Old")
            val next = create(root, Docs.Document.MIME_TYPE_DIR, "New")
            val input = create(root, "application/zip", "Local album.zip")
            ZipOutputStream(requireNotNull(resolver.openOutputStream(input))).use { zip ->
                for (seconds in listOf(1, 5, 6)) {
                    val size = 16000 * seconds
                    val wav = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
                    wav.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                        .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
                        .put("data".toByteArray()).putInt(size)
                    zip.putNextEntry(ZipEntry("$seconds.wav"))
                    zip.write(wav.array())
                }
                zip.putNextEntry(ZipEntry("unknown.wav"))
                zip.write(byteArrayOf(0))
            }
            val phases = mutableListOf<ArchivePhase>()
            LocalWorkArchive.import(context, repo, input, old, onPhase = phases::add)
            assertEquals(ArchivePhase.entries.toList(), phases)
            val work = repo.getAllWorks().first().single()
            val tracks = repo.getTracksForWork(work.id).first()
            assertEquals(setOf("5", "6", "unknown"), tracks.map { it.title }.toSet())
            val track = tracks.single { it.title == "5" }
            val album = db.favoriteDao().create("Favorites")
            db.favoriteDao().setMembership(album, listOf(work.id), true)
            repo.savePlaybackProgress(track.id, 2500)
            repo.importFromFolder(context, Uri.parse(work.localPath)).getOrThrow()
            repo.removeWorksUnderRoot(context, old, emptyList())
            assertEquals(ScanCleanup(), repo.reconcileScanSources(context, emptyList(), listOf(old), next, emptySet()))
            assertEquals(setOf(work.id), db.favoriteDao().observe().first().single().workIds)
            assertEquals(2500L, repo.availableTrack(track.id)?.lastPositionMs)
            repo.refreshDurationLimit(context, 0)
            assertEquals(setOf("1", "5", "6", "unknown"), repo.getAllTracks().first().map { it.title }.toSet())
            repo.refreshDurationLimit(context, 6)
            assertEquals(setOf("6", "unknown"), repo.getAllTracks().first().map { it.title }.toSet())
            assertNull(repo.availableTrack(track.id))
            repo.refreshDurationLimit(context, 5)
            assertEquals(2500L, repo.availableTrack(track.id)?.lastPositionMs)
        } finally {
            prefs.setFilterShortAudioSeconds(initial)
            db.close()
            Docs.deleteDocument(resolver, root)
        }
        Unit
    }

    /** Run against a real provider by selecting Music in the app and passing -e testMusicTree <tree URI>. */
    @Test fun archiveAndSidecarsArePublishedAndIndexedInSelectedTrees() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.containsKey("testMusicTree"))
        val music = Uri.parse(args.getString("testMusicTree"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val dirs = WorkDirectories(context)
        val prior = dirs.downloadFolder.first()
        // This opt-in test may only modify the selected Music folder or its default.
        assumeTrue(prior == defaultDownloadTree || prior == music)
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val custom = requireNotNull(Docs.createDocument(resolver, treeDocument(music),
            Docs.Document.MIME_TYPE_DIR, "Yogurt-test-${UUID.randomUUID()}"))
        val created = mutableListOf<Uri>()
        try {
            val default = dirs.selectDownloadFolder(music, useMusicDefault = true)
            assertEquals("primary:Music/yogurt", documentId(default))
            for (destination in listOf(default, custom)) {
                val names = listOf("本編/01.wav", "本編/sub/01.wav.zh.vtt", "特典/cover.jpg")
                val source = object : ArchiveSource {
                    override suspend fun probe(id: String, network: Network?) = null
                    override suspend fun download(id: String, network: Network?, file: File, progress: (Long, Long) -> Unit) {
                        ZipOutputStream(file.outputStream()).use { zip ->
                            for (name in names) {
                                zip.putNextEntry(ZipEntry(name))
                                zip.write(name.encodeToByteArray())
                                zip.closeEntry()
                            }
                        }
                    }
                }
                val id = "RJ" + kotlin.random.Random.nextInt(10000000, 99999999)
                assertFalse(folderChildren(resolver, destination).any { it.name == id })
                val manager = DownloadManager(context, repo, db.downloadDao(), flowOf(NetworkPermit(false)), source, owner,
                    newDestination = { destination.toString() })
                manager.enqueue(id).join()
                manager.awaitTransfer(id)
                val task = manager.tasks.value.single { it.workId == id }
                assertEquals(task.toString(), DownloadStatus.Completed, task.status)
                val target = folderChildren(resolver, destination).single { it.name == id }.uri
                created += target
                val files = readTree(resolver, target).files
                assertEquals(names.toSet(), files.map { it.path }.toSet())
                for (file in files) assertEquals(file.path,
                    resolver.openInputStream(Uri.parse(file.uri))!!.bufferedReader().use { it.readText() })
                val record = requireNotNull(db.downloadDao().get(id))
                assertEquals(destination.toString(), record.destination)
                val scratch = Files.createTempDirectory(context.cacheDir.toPath(), "replay").toFile()
                try {
                    val album = scratch.resolve("album")
                    for (name in names) album.resolve(name).also { it.parentFile!!.mkdirs(); it.writeText(name) }
                    publishTreeWork(context, repo, album, record)
                    album.resolve(names.first()).writeText("different audio")
                    val conflict = runCatching { publishTreeWork(context, repo, album, record) }.exceptionOrNull()
                    assertEquals(DownloadIssue.Conflict, (conflict as? TransferFailure)?.issue)
                    assertEquals(names.first(), resolver.openInputStream(Uri.parse(files.single { it.path == names.first() }.uri))!!
                        .bufferedReader().use { it.readText() })
                } finally { scratch.deleteRecursively() }
                assertEquals(target.toString(), repo.getWorkById(id)?.localPath)
                assertEquals(files.single { it.name == "01.wav" }.uri, repo.getTracksForWork(id).first().single().fileUri)
            }
        } finally {
            owner.coroutineContext.job.cancelAndJoin()
            created.forEach { Docs.deleteDocument(resolver, it) }
            Docs.deleteDocument(resolver, custom)
            if (prior == defaultDownloadTree) dirs.resetDownloadFolder() else dirs.selectDownloadFolder(music, false)
            db.close()
        }
        Unit
    }
}
