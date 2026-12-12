package cc.onsei.yogurt.data.repository

import android.content.Context
import android.content.ContextWrapper
import android.system.Os
import android.net.Uri
import android.provider.DocumentsContract as Docs
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.dlsite.WorkIdParser
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.translation.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.nio.file.Files
import java.util.UUID

class LibraryImportTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private inline fun YogurtDatabase.useDatabase(block: (YogurtDatabase) -> Unit) {
        try { block(this) } finally { close() }
    }

    /** Pass -e scanTestTree a writable, empty scan folder previously granted to Yogurt. */
    @Test fun rescanSplitsNestedProductFoldersAndKeepsTrackIdentity() = runBlocking {
        val location = InstrumentationRegistry.getArguments().getString("scanTestTree")
        assumeNotNull(location)
        val root = Uri.parse(location)
        val dirs = WorkDirectories(context)
        val selectedBefore = location in dirs.roots.first()
        val resolver = context.contentResolver
        fun create(parent: Uri, name: String, mime: String = Docs.Document.MIME_TYPE_DIR): Uri =
            requireNotNull(Docs.createDocument(resolver, treeDocument(parent), mime, name))
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val created = mutableListOf<Uri>()
        try {
            assertTrue(folderChildren(resolver, root).isEmpty())
            dirs.addRoot(root)
            val container = create(root, "ABC").also { created.add(it) }
            val first = create(container, "RJ001")
            create(create(first, "MP3"), "01.mp3", "audio/mpeg")
            val wav = create(first, "WAV")
            create(wav, "01.wav", "audio/wav")
            val subtitle = create(wav, "01.wav.vtt", "text/vtt")
            val second = create(container, "RJ002")
            create(create(second, "Disc 2"), "02.wav", "audio/wav")
            val deep = create(create(container, "more"), "[bj123456] Title")
            create(create(deep, "BJ123456"), "03.wav", "audio/wav")
            val local = create(root, "Local album").also { created.add(it) }
            create(create(local, "Disc 1"), "bonus.wav", "audio/wav")

            // Reproduce the old importer, which indexed ABC and all its descendants as one work.
            val old = repo.importFromFolder(context, container).getOrThrow()
            val oldTracks = repo.getTracksForWork(old.id).first()
            assertEquals(4, oldTracks.size)
            val resume = oldTracks.single { it.title == "02" }
            repo.savePlaybackProgress(resume.id, 3456)
            repo.recordPlayedTrack(resume.id, 12345)
            val collection = db.favoriteDao().create("Saved")
            db.favoriteDao().setMembership(collection, listOf(old.id), true)

            suspend fun scan() = repo.scanRoots(context, setOf(root.toString()), dirs)
            assertEquals(RescanResult(4, 0, removed = 1), scan())
            assertNull(repo.getWorkById(old.id))
            assertEquals(setOf("RJ001", "RJ002", "BJ123456", "Local album"), repo.getAllWorks().first()
                .map { it.dlsiteWorkId ?: it.title }.toSet())
            val formats = repo.getTracksForWork("RJ001").first()
            assertEquals(setOf("MP3/01.mp3", "WAV/01.wav"), formats.map { it.relativeAudioPath() }.toSet())
            assertTrue(formats.all { it.subtitleUri == subtitle.toString() })
            val migrated = repo.getTracksForWork("RJ002").first().single()
            assertEquals(resume.id, migrated.id)
            assertEquals(3456L, migrated.lastPositionMs)
            assertEquals(resume.id, repo.getWorkById("RJ002")!!.lastTrackId)
            assertEquals(12345L, repo.getWorkById("RJ002")!!.lastPlayedAt)
            assertEquals(setOf("RJ001", "RJ002", "BJ123456"), db.favoriteDao().observe().first().single().workIds)
            assertEquals(5, repo.getAllTracks().first().size)

            db.favoriteDao().setMembership(collection, listOf("RJ001"), false)
            assertEquals(RescanResult(4, 0), scan())
            assertEquals(formats, repo.getTracksForWork("RJ001").first())
            assertEquals(setOf("RJ002", "BJ123456"), db.favoriteDao().observe().first().single().workIds)

            // Loose audio can coexist with numbered works without importing their tracks twice.
            create(container, "extra.mp3", "audio/mpeg")
            assertEquals(RescanResult(5, 0), scan())
            val loose = repo.getAllWorks().first().single { it.title == "ABC" }
            assertEquals(listOf("extra"), repo.getTracksForWork(loose.id).first().map { it.title })
            assertEquals(6, repo.getAllTracks().first().size)

            // Fresh import and recovery from a duplicate product at another source.
            dirs.removeRoot(root.toString(), repo)
            dirs.addRoot(root)
            assertTrue(repo.getAllWorks().first().isEmpty())
            val copy = Files.createTempDirectory(context.cacheDir.toPath(), "other-source").toFile()
            try {
                val other = copy.resolve("RJ001").apply { mkdir(); resolve("different.wav").createNewFile() }
                val separate = repo.importFromDirectory(context, other).getOrThrow()
                assertEquals(RescanResult(4, 0, skippedSources = 1), scan())
                assertEquals(other.path, repo.getWorkById("RJ001")!!.localPath)
                repo.deleteWork(separate)
                assertEquals(RescanResult(5, 0), scan())
                assertEquals(6, repo.getAllTracks().first().size)
            } finally { copy.deleteRecursively() }
        } finally {
            try {
                if (!selectedBefore) dirs.removeRoot(root.toString(), repo)
                created.forEach { Docs.deleteDocument(resolver, it) }
            } finally { db.close() }
        }
        Unit
    }

    @Test fun discoveryAddsNestedWorksWithoutReindexingKnownAudio() = runBlocking {
        val location = InstrumentationRegistry.getArguments().getString("scanTestTree")
        assumeNotNull(location)
        val root = Uri.parse(location)
        val dirs = WorkDirectories(context)
        val resolver = context.contentResolver
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        val indexed = mutableListOf<String>()
        val repo = LibraryRepository(db) { indexed += it.id }
        val selectedBefore = location in dirs.roots.first()
        fun create(parent: Uri, name: String, mime: String = Docs.Document.MIME_TYPE_DIR): Uri =
            requireNotNull(Docs.createDocument(resolver, treeDocument(parent), mime, name))
        suspend fun checkNew() = repo.scanRoots(context, setOf(location!!), dirs, onlyNewWorks = true)
        val group = create(root, "Discovery group")
        try {
            dirs.addRoot(root)
            val first = create(group, "RJ00000001")
            create(first, "01.wav", "audio/wav")
            create(group, "loose.mp3", "audio/mpeg")
            repo.scanRoots(context, setOf(location!!), dirs)
            val old = repo.getTracksForWork("RJ00000001").first().single()
            repo.savePlaybackProgress(old.id, 4321)
            indexed.clear()
            // This sentinel appears only if the old work is fully reindexed.
            create(first, "extra.wav", "audio/wav")
            val empty = create(create(group, "nested"), "RJ00000002")
            assertEquals(0, checkNew().scanned)
            assertTrue(indexed.isEmpty())
            create(create(empty, "MP3"), "02.mp3", "audio/mpeg")
            kotlinx.coroutines.delay(AUDIO_WRITE_QUIET_MS + 100)
            assertEquals(1, checkNew().scanned)
            assertEquals(listOf("RJ00000002"), indexed)
            assertEquals(1, repo.getTracksForWork("RJ00000002").first().size)
            assertEquals(old.id, repo.getTracksForWork("RJ00000001").first().single().id)
            assertEquals(4321L, repo.getTracksForWork("RJ00000001").first().single().lastPositionMs)
            assertEquals(0, checkNew().scanned)
            assertEquals(listOf("RJ00000002"), indexed)
            repo.scanRoots(context, setOf(location), dirs)
            assertEquals(2, repo.getTracksForWork("RJ00000001").first().size)
        } finally {
            try {
                if (!selectedBefore) dirs.removeRoot(root.toString(), repo)
                Docs.deleteDocument(resolver, group)
            } finally { db.close() }
        }
        Unit
    }

    @Test fun excludedFoldersHideAudioAcrossImportsAndRestoreItsIdentity() = runBlocking {
        val root = Files.createTempDirectory(context.getExternalFilesDir(null)!!.toPath(), "exclusions").toFile()
        val name = "blacklist-${UUID.randomUUID()}.db"
        var db = YogurtDatabase.open(context, name)
        val storage = android.os.Environment.getExternalStorageDirectory()
        fun tree(dir: File) = Docs.buildTreeDocumentUri("com.android.externalstorage.documents",
            "primary:" + dir.relativeTo(storage).invariantSeparatorsPath)
        try {
            val album = root.resolve("Work")
            val blocked = album.resolve("Disc")
            val disc = blocked.resolve("nested/01.wav")
            val keep = album.resolve("Disc 2/02.wav")
            for (file in listOf(disc, keep)) {
                file.parentFile!!.mkdirs()
                file.createNewFile()
            }
            var repo = LibraryRepository(db)
            val work = repo.importFromDirectory(context, album).getOrThrow()
            val first = repo.getTracksForWork(work.id).first().single { it.title == "01" }
            repo.savePlaybackProgress(first.id, 3500)
            repo.recordPlayedTrack(first.id, 5)
            repo.setFolderExcluded(context, tree(blocked), true)
            assertEquals(listOf("02"), repo.getTracksForWork(work.id).first().map { it.title })
            assertNull(db.trackDao().getTrackById(first.id))
            repo.setFolderExcluded(context, tree(root), true)
            assertTrue(repo.getAllWorks().first().isEmpty())
            assertTrue(repo.recentlyPlayed().first().isEmpty())
            assertTrue(repo.getAllTracks().first().isEmpty())
            assertTrue(repo.trackCounts().first().isEmpty())
            blocked.resolve("nested/03.wav").createNewFile()
            repo.importFromDirectory(context, album).getOrThrow()
            db.close()
            db = YogurtDatabase.open(context, name)
            repo = LibraryRepository(db)
            assertTrue(repo.getAllWorks().first().isEmpty())
            repo.setFolderExcluded(context, tree(root), false)
            assertEquals(listOf("02"), repo.getAllTracks().first().map { it.title })
            repo.setFolderExcluded(context, tree(blocked), false)
            assertEquals(setOf("01", "02", "03"), repo.getAllTracks().first().map { it.title }.toSet())
            assertEquals(3500L, db.trackDao().getTrackById(first.id)?.lastPositionMs)
            assertEquals(work.id, repo.recentlyPlayed().first().single().id)
            assertTrue(disc.isFile)
            val trackViaParent = Docs.buildDocumentUriUsingTree(tree(album), documentId(tree(blocked)) + "/nested/01.wav").toString()
            assertTrue(locationUnderRoot(context, tree(blocked), trackViaParent))
            assertFalse(locationUnderRoot(context, tree(keep.parentFile!!), trackViaParent))
        } finally { db.close(); context.deleteDatabase(name); root.deleteRecursively() }
        Unit
    }

    @Test fun fullRescanReconcilesRetiredOverlappingAndLegacySources() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        fun tree(path: String) = Docs.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:$path")
        fun child(root: Uri, name: String) = Docs.buildDocumentUriUsingTree(root, documentId(root) + "/" + name)
        val retired = tree("Music/Old")
        val keep = tree("Music/Old/Kept")
        val unknown = tree("Music/OldBackup")
        val direct = tree("Music/Single")
        try {
            val repo = LibraryRepository(db)
            val sources = mapOf("retired" to child(retired, "A"), "kept" to child(keep, "B"),
                "local_scanned" to child(unknown, "C"), "single" to direct,
                "downloaded" to child(defaultDownloadTree, "D"))
            for ((id, uri) in sources) db.workDao().insertWork(cc.onsei.yogurt.data.model.Work(id, id, localPath = uri.toString()))
            fun ids(items: List<ScanReviewItem>) = items.map { it.id }
            val first = repo.reconcileScanSources(context, listOf(keep), listOf(retired), defaultDownloadTree, emptySet())
            assertEquals(1, first.removed)
            assertEquals(listOf("local_scanned", "single"), ids(first.review))
            assertEquals(setOf("kept", "local_scanned", "single", "downloaded"), repo.getAllWorks().first().map { it.id }.toSet())
            // The selection may change while a user is reviewing old entries.
            val protected = repo.reconcileScanSources(context, listOf(keep, direct), listOf(retired), defaultDownloadTree, first.review.toSet())
            assertEquals(1, protected.removed)
            val noneSelected = repo.reconcileScanSources(context, emptyList(), listOf(retired), defaultDownloadTree, first.review.toSet())
            assertEquals(2, noneSelected.removed)
            assertEquals("downloaded", repo.getAllWorks().first().single().id)
        } finally { db.close() }
        Unit
    }

    @Test fun removingScanFolderPrunesOnlyItsWorksAndKeepsSourceFiles() = runBlocking {
        val root = Files.createTempDirectory(context.getExternalFilesDir(null)!!.toPath(), "remove-root").toFile()
        val storage = android.os.Environment.getExternalStorageDirectory()
        fun tree(dir: File): Uri = Docs.buildTreeDocumentUri("com.android.externalstorage.documents",
            "primary:" + dir.relativeTo(storage).invariantSeparatorsPath)
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        try {
            val repo = LibraryRepository(db)
            val scan = root.resolve("Music")
            val keep = scan.resolve("independent/RJ123456")
            val raw = scan.resolve("First")
            val sibling = root.resolve("Music 2/Separate")
            for (dir in listOf(keep, raw, sibling)) {
                dir.mkdirs()
                dir.resolve("01.wav").createNewFile()
            }
            val removed = repo.importFromDirectory(context, raw).getOrThrow()
            val kept = repo.importFromDirectory(context, keep).getOrThrow()
            val separate = repo.importFromDirectory(context, sibling).getOrThrow()
            val child = scan.resolve("Second")
            val viaTree = Docs.buildDocumentUriUsingTree(tree(scan), documentId(tree(child)))
            val retainedViaParent = Docs.buildDocumentUriUsingTree(tree(scan), documentId(tree(keep)))
            fun entry(id: String, uri: Uri) = cc.onsei.yogurt.data.model.Work(id, id, localPath = uri.toString())
            db.workDao().insertWork(entry("tree-child", viaTree))
            db.workDao().insertWork(entry("other-grant", tree(child)))
            db.workDao().insertWork(entry("retained", retainedViaParent))
            val collection = db.favoriteDao().create("Saved")
            db.favoriteDao().setMembership(collection, listOf(removed.id), true)

            repo.removeWorksUnderRoot(context, tree(scan), listOf(tree(keep)))
            assertEquals(setOf(kept.id, separate.id, "retained"), repo.getAllWorks().first().map { it.id }.toSet())
            assertTrue(repo.getTracksForWork(removed.id).first().isEmpty())
            assertFalse(db.favoriteDao().observe().first().any { removed.id in it.workIds })
            assertTrue(raw.resolve("01.wav").isFile)

            repo.removeWorksUnderRoot(context, tree(keep), emptyList())
            assertEquals(separate.id, repo.getAllWorks().first().single().id)
            assertTrue(keep.resolve("01.wav").isFile)
        } finally { db.close(); root.deleteRecursively() }
        Unit
    }

    @Test fun replacingSourceRequiresCurrentConfirmationAndKeepsResumeTrack() = runBlocking {
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "replace-source").toFile()
        val db = Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build()
        try {
            val repo = LibraryRepository(db)
            val source = root.resolve("original/RJ123456")
            val copy = root.resolve("library/RJ123456")
            for (dir in listOf(source, copy)) {
                dir.mkdirs()
                dir.resolve("02.wav").createNewFile()
                dir.resolve("08.wav").createNewFile()
            }
            val work = repo.importFromDirectory(context, source).getOrThrow()
            val (two, eight) = repo.getTracksForWork(work.id).first()
            repo.savePlaybackProgress(eight.id, 8000)
            repo.savePlaybackProgress(two.id, 2400)
            val other = root.resolve("other").apply { mkdir(); resolve("a.wav").createNewFile() }
            val next = repo.importFromDirectory(context, other).getOrThrow()
            val otherId = repo.getTracksForWork(next.id).first().single().id
            repo.savePlaybackProgress(otherId, 1000)
            val before = repo.getTracksForWork(work.id).first()
            val saved = repo.getWorkById(work.id)!!.lastTrackId
            assertEquals(two.id, saved)
            assertEquals(two.id, cc.onsei.yogurt.ui.library.resumeTrackFor(before, saved, otherId)?.id)
            for (expected in listOf(null, "stale confirmation")) {
                assertTrue(repo.importFromDirectory(context, copy, replaceSource = expected).exceptionOrNull() is LibrarySourceConflict)
                assertEquals(before, repo.getTracksForWork(work.id).first())
                assertEquals(source.path, repo.getWorkById(work.id)?.localPath)
            }
            val scoped = object : ContextWrapper(context) { override fun getExternalFilesDir(type: String?) = root }
            assertEquals(RescanResult(2, 0, 1), repo.rescan(scoped))
            assertEquals(source.path, repo.getWorkById(work.id)?.localPath)
            val changed = repo.importFromDirectory(context, copy, replaceSource = source.path).getOrThrow()
            val after = repo.getTracksForWork(work.id).first()
            assertEquals(copy.path, changed.localPath)
            assertEquals(saved, changed.lastTrackId)
            assertEquals(before.map { it.id to it.lastPositionMs }, after.map { it.id to it.lastPositionMs })
            assertTrue(after.all { Uri.parse(it.fileUri).path!!.startsWith(copy.path + "/") })
            assertTrue(source.resolve("02.wav").isFile)
        } finally { db.close(); root.deleteRecursively() }
        Unit
    }

    /** Build an actual v1 file from the exported schema, before opening it with production Room. */
    private fun seedV1(name: String, directory: File, audio: File) {
        val schema = instrumentation.context.assets.open("cc.onsei.yogurt.data.db.YogurtDatabase/1.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (index in 0 until entities.length()) {
                val entity = entities.getJSONObject(index)
                val table = entity.getString("tableName")
                fun create(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table))
                create(entity.getString("createSql"))
                val indices = entity.getJSONArray("indices")
                for (i in 0 until indices.length()) create(indices.getJSONObject(i).getString("createSql"))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("""INSERT INTO works(id,title,local_path,is_favorite,last_played_at,created_at,updated_at)
                VALUES ('local_old','Original title',?,1,33,11,22)""", arrayOf(directory.path))
            db.execSQL("""INSERT INTO works(id,title,is_favorite,created_at,updated_at)
                VALUES ('RJ123456','RJ work',1,11,22)""")
            db.execSQL("INSERT INTO work_tags VALUES ('local_old','tag','genre')")
            db.execSQL("INSERT INTO work_credits VALUES ('local_old','voice','actor')")
            db.execSQL("""INSERT INTO tracks(id,work_id,title,file_uri,track_number,last_position_ms)
                VALUES (42,'local_old','01',?,1,12345)""", arrayOf(Uri.fromFile(audio).toString()))
            db.version = 1
        }
    }

    @Test fun v1MigrationAndRecoveryAcrossScans() = runBlocking {
        val directory = Files.createTempDirectory(context.cacheDir.toPath(), "library-v1").toFile()
        val dbName = "migration-${UUID.randomUUID()}.db"
        val audio = directory.resolve("Disc1/01.wav").apply { parentFile!!.mkdirs(); createNewFile() }
        val key = MessageDigest.getInstance("SHA-256").digest("42:${Uri.fromFile(audio)}".encodeToByteArray()).toHex()
        val generator = TrackSubtitleGenerator(context)
        val chinese = TranslationCache(File(context.noBackupFilesDir, "${SubtitleTask.CHINESE.cacheDirectory}/$key.json"))
        val part = Window(0, 20)
        val partial = Checkpoint(mutableMapOf(part to listOf(Cue(0.0, 0.2, "部分"))))
        val portable = Checkpoint(complete = true)
        try {
            seedV1(dbName, directory, audio)
            chinese.save(partial)
            subtitleDirectory(context, Uri.fromFile(audio), SubtitleTask.JAPANESE)!!
                .write(GeneratedVtt.encode(SubtitleTask.JAPANESE, portable))
            directory.resolve("Disc2/01.wav").apply { parentFile!!.mkdirs(); createNewFile() }
            for (disc in listOf("Disc1", "Disc2")) directory.resolve("$disc/01.wav.vtt").writeText("WEBVTT\n")
            YogurtDatabase.open(context, dbName).useDatabase { db ->
                val repo = LibraryRepository(db)
                assertFalse(repo.getWorkById("local_old")!!.allAudioFilesIndexed)
                assertTrue(repo.ensureAllAudioIndexed(context, "local_old"))
                assertTrue(repo.getWorkById("local_old")!!.allAudioFilesIndexed)
                val works = List(2) { async { repo.importFromDirectory(context, directory).getOrThrow() } }.awaitAll()
                assertEquals(listOf("local_old", "local_old"), works.map { it.id })
                val work = works.last()
                assertEquals(setOf("local_old", "RJ123456"), repo.favorites.observe().first().single { it.collection.isDefault }.workIds)
                assertEquals("Original title", work.title)
                assertEquals(11L, work.createdAt)
                assertEquals(33L, work.lastPlayedAt)
                assertEquals(2, repo.getAllWorks().first().size)
                val tracks = repo.getTracksForWork(work.id).first()
                assertEquals(2, tracks.size)
                assertEquals(42L, tracks.first().id)
                assertEquals(12345L, tracks.first().lastPositionMs)
                assertEquals(tracks.map { it.fileUri + ".vtt" }, tracks.map { it.subtitleUri })
                for (table in listOf("work_tags", "work_credits")) {
                    db.openHelper.readableDatabase.query("SELECT count(*) FROM $table").use {
                        assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
                    }
                }
                assertEquals(partial, generator.storeFor(tracks.first(), SubtitleTask.CHINESE).restore())
                assertTrue(generator.storeFor(tracks.first(), SubtitleTask.JAPANESE).isComplete())

                // A missing file can be restored with its original ID and progress.
                assertTrue(audio.delete())
                repo.importFromDirectory(context, directory).getOrThrow()
                assertEquals(1, repo.getTracksForWork(work.id).first().size)
                audio.createNewFile()
                repo.importFromDirectory(context, directory).getOrThrow()
                assertEquals(tracks, repo.getTracksForWork(work.id).first())

                // A new format must not orphan the portable Japanese VTT beside the existing WAV.
                directory.resolve("Disc1/01.mp3").createNewFile()
                repo.importFromDirectory(context, directory).getOrThrow()
                val expanded = repo.getTracksForWork(work.id).first()
                assertEquals(3, expanded.size)
                val existingWav = expanded.single { it.id == tracks.first().id }
                assertEquals(tracks.first().lastPositionMs, existingWav.lastPositionMs)
                assertTrue(generator.storeFor(tracks.first(), SubtitleTask.JAPANESE).isComplete())

                // Simulate a provider replacing a document ID while the relative path stays the same.
                val old = tracks.first().copy(fileUri = "content://fixture/${UUID.randomUUID()}")
                db.trackDao().updateTrack(old)
                val oldCache = TranslationCache(File(context.noBackupFilesDir,
                    "${SubtitleTask.CHINESE.cacheDirectory}/${subtitleKey(old)}.json"))
                try {
                    oldCache.save(partial)
                    repo.importFromDirectory(context, directory).getOrThrow()
                    val restored = repo.getTracksForWork(work.id).first().single { it.id == old.id }
                    assertEquals(old.id, restored.id)
                    assertEquals(subtitleKey(old), subtitleKey(restored))
                    assertEquals(partial, generator.storeFor(restored, SubtitleTask.CHINESE).restore())
                } finally {
                    oldCache.delete()
                }
                val stable = repo.getTracksForWork(work.id).first()
                db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER fail_scan BEFORE INSERT ON tracks
                    BEGIN SELECT RAISE(ABORT, 'test interruption'); END""")
                directory.resolve("99.wav").createNewFile()
                directory.resolve("Disc1/01.wav.vtt").delete()
                assertTrue(repo.importFromDirectory(context, directory, "Interrupted").isFailure)
                assertEquals(stable, repo.getTracksForWork(work.id).first())
                assertEquals("Original title", repo.getWorkById(work.id)?.title)
                db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_scan")
            }
            YogurtDatabase.open(context, dbName).useDatabase { db ->
                val repo = LibraryRepository(db)
                val work = repo.importFromDirectory(context, directory).getOrThrow()
                assertEquals(4, repo.getTracksForWork(work.id).first().size)
                assertTrue("RJ123456" in repo.favorites.observe().first().single().workIds)
            }
        } finally {
            chinese.delete()
            context.deleteDatabase(dbName)
            directory.deleteRecursively()
        }
        Unit
    }

    @Test fun settingsRescanIncludesKnownSourcesAndKeepsPartialListingOutOfRoom() = runBlocking {
        val external = Files.createTempDirectory(context.cacheDir.toPath(), "rescan").toFile()
        val testContext = object : ContextWrapper(context) {
            override fun getExternalFilesDir(type: String?) = external
        }
        val imported = external.resolve("picked")
        val nested = imported.resolve("Disc2").apply { mkdirs() }
        nested.resolve("02.wav").createNewFile()
        imported.resolve("01.wav").createNewFile()
        try {
            Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build().useDatabase { db ->
                val repo = LibraryRepository(db)
                val work = repo.importFromDirectory(testContext, imported).getOrThrow()
                val original = repo.getTracksForWork(work.id).first()
                val downloaded = external.resolve("library/RJ123456").apply { mkdirs() }
                downloaded.resolve("track.wav").createNewFile()
                imported.resolve("03.wav").createNewFile()
                Os.chmod(nested.path, 0)
                try {
                    assertEquals(RescanResult(1, 1), repo.rescan(testContext))
                    assertEquals(original, repo.getTracksForWork(work.id).first())
                    assertNotNull(repo.getWorkById("RJ123456"))
                } finally {
                    Os.chmod(nested.path, 448) // 0700
                }
                assertEquals(RescanResult(2, 0), repo.rescan(testContext))
                assertEquals(3, repo.getTracksForWork(work.id).first().size)
            }
        } finally {
            external.deleteRecursively()
        }
        Unit
    }

    @Test fun playUrlsOnDevice() {
        assertEquals("RJ123456", WorkIdParser.fromPlayUrl("https://play.dlsite.com/admin/dllibrary/work/RJ123456"))
        assertNull(WorkIdParser.fromPlayUrl("https://play.dlsite.com/admin/dllibrary/work/unknown"))
    }

    @Test fun opaqueDocumentIdsStayDistinctWhenFoldersShareAName() {
        fun folder(id: String) = sourceFolder(Docs.buildTreeDocumentUri("test.documents", id).toString(), "Audio")
        val first = folder("volume:a/01")
        val second = folder("volume:a/02")
        assertEquals("Audio", first.name)
        assertEquals(first.name, second.name)
        assertNotEquals(first.key, second.key)
    }

    @Test fun safRescanWithDuplicateDiscNames() = runBlocking {
        val grant = InstrumentationRegistry.getArguments().getString("sidecarTestTree")
        assumeNotNull(grant)
        val tree = Uri.parse(grant)
        val provider = context.contentResolver
        val parent = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
        fun create(at: Uri, type: String, name: String) = requireNotNull(Docs.createDocument(provider, at, type, name))
        val dirType = Docs.Document.MIME_TYPE_DIR
        val root = create(parent, dirType, "scan-${UUID.randomUUID()}")
        try {
            val folders = listOf("Disc#1 + 100%", "Disc2")
            val bonusFolder = create(root, dirType, "Bonus")
            val bonus = create(bonusFolder, "video/mp4", "clip.mp4")
            val audio = folders.map {
                val disc = create(root, dirType, it)
                create(disc, "text/vtt", "01.wav.vtt")
                create(disc, "audio/wav", "01.wav")
            }
            Room.inMemoryDatabaseBuilder(context, YogurtDatabase::class.java).build().useDatabase { db ->
                val repo = LibraryRepository(db)
                val work = repo.importFromFolder(context, root).getOrThrow()
                val video = repo.getAttachments(work.id).first().single()
                val handoff = cc.onsei.yogurt.ui.library.videoViewIntent(context, video)
                assertEquals(bonus, handoff.data)
                assertEquals("video/mp4", handoff.type)
                assertEquals(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION, handoff.flags)
                val expectedFolder = LibraryFolder(Docs.buildDocumentUri(tree.authority, Docs.getTreeDocumentId(tree)).toString(),
                    requireNotNull(documentName(provider, parent)))
                assertEquals(expectedFolder, LibraryFolder(requireNotNull(work.folderKey), requireNotNull(work.folderName)))
                db.workDao().updateWork(work.copy(folderKey = null, folderName = null))
                repo.backfillSourceFolders(context)
                val restored = requireNotNull(repo.getWorkById(work.id))
                assertEquals(expectedFolder.key, restored.folderKey)
                assertEquals(expectedFolder.name, restored.folderName)
                val tracks = repo.getTracksForWork(work.id).first()
                assertEquals(audio.map { it.toString() }, tracks.map { it.fileUri })
                assertEquals(folders.map { "$it/01.wav" }, tracks.map { it.relativeAudioPath(work.localPath) })
                assertEquals(tracks.map { it.fileUri + ".vtt" }, tracks.map { it.subtitleUri })
                assertEquals(work.id, repo.importFromFolder(context, root).getOrThrow().id)
                assertEquals(tracks, repo.getTracksForWork(work.id).first())
                assertTrue(Docs.deleteDocument(provider, root))
                assertTrue(runCatching { cc.onsei.yogurt.ui.library.videoViewIntent(context, video) }.isFailure)
                assertTrue(repo.importFromFolder(context, root).isFailure)
                assertEquals(tracks, repo.getTracksForWork(work.id).first())
            }
        } finally {
            runCatching { Docs.deleteDocument(provider, root) }
        }
        Unit
    }
}
