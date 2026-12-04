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
