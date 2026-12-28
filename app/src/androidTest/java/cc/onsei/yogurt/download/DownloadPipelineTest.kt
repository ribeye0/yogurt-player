package cc.onsei.yogurt.download

import android.content.Context
import android.content.ContextWrapper
import android.net.Network
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.*
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.dlsite.DlsiteDownloads
import cc.onsei.yogurt.dlsite.StoreCookies
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.*
import java.nio.file.Files
import java.util.UUID
import java.util.zip.*

class DownloadPipelineTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private fun archive(text: String = "audio") = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("Disc1/01.wav"))
            zip.write(text.encodeToByteArray())
            zip.closeEntry()
        }
    }.toByteArray()

    @Test fun japaneseArchiveNamesSurviveExtraction() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "zip-names").toFile()
        try {
            for (encoding in listOf("UTF-8", "MS932")) {
                val source = root.resolve("$encoding.zip")
                val name = "音声/挨拶.wav"
                ZipOutputStream(source.outputStream(), charset(encoding)).use {
                    it.putNextEntry(ZipEntry(name))
                    it.write(byteArrayOf(1, 2, 3))
                    it.closeEntry()
                }
                val output = root.resolve(encoding)
                unpackArchive(source, output)
                assertArrayEquals(byteArrayOf(1, 2, 3), output.resolve(name).readBytes())
            }
        } finally { root.deleteRecursively() }
        Unit
    }

    @Test fun webMessagesRequireCurrentPlayPageAndMainFrame() {
        val url = "https://play.dlsite.com/work/RJ123456"
        val origin = android.net.Uri.parse("https://play.dlsite.com")
        val message = org.json.JSONObject().put("url", url).toString()
        fun accepts(frame: Boolean = true, at: String = url, data: String = message,
                    from: android.net.Uri = origin) =
            cc.onsei.yogurt.ui.dlsiteplay.playPageMessage(from, frame, at, data) != null
        assertTrue(accepts())
        assertFalse(accepts(frame = false))
        assertFalse(accepts(from = android.net.Uri.parse("https://www.dlsite.com")))
        assertFalse(accepts(at = "$url/next"))
        assertFalse(accepts(data = " ".repeat(8193)))
    }

    @Test fun redirectsUseDestinationCookiesAndValidateEveryHop() = runBlocking {
        val requests = mutableListOf<Pair<String,String?>>()
        val bytes = archive()
        var redirect = "https://download.dlsite.com/files/archive"
        val http = OkHttpClient.Builder().followRedirects(false).addInterceptor { chain ->
            val req = chain.request()
            requests.add(req.url.host to req.header("Cookie"))
            val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("fixture")
            if (req.url.host == "www.dlsite.com") response.code(302).header("Location", redirect).body(byteArrayOf().toResponseBody()).build()
            else response.code(200).body(bytes.toResponseBody()).build()
        }.build()
        val cookies = object : StoreCookies {
            override fun read(url: String) = if (url.startsWith("https://www.dlsite.com/")) "eridjp=fixture" else null
            override fun save(url: String, headers: List<String>) {}
        }
        val source = DlsiteDownloads(http, cookies)
        val file = File.createTempFile("transfer", ".zip", app.cacheDir)
        try {
            source.download("RJ123456", null, file) { _,_ -> }
            assertArrayEquals(bytes, file.readBytes())
            assertEquals(listOf("www.dlsite.com" to "eridjp=fixture", "download.dlsite.com" to null), requests)
            redirect = "https://example.org/other"
            assertEquals(DownloadIssue.Redirect, (runCatching { source.probe("RJ123456", null) }.exceptionOrNull() as TransferFailure).issue)
            assertEquals(3, requests.size)
        } finally { file.delete() }
        Unit
    }

    @Test fun downloadPreservesPreviouslyImportedSource() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "source-conflict").toFile()
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        try {
            val repo = LibraryRepository(db)
            val id = "RJ123456"
            val local = root.resolve("existing/$id").apply { mkdirs() }
            local.resolve("01.wav").writeText("original")
            repo.importFromDirectory(app, local).getOrThrow()
            val staged = root.resolve("staged").apply { mkdir() }
            staged.resolve("01.wav").writeText("download")
            val failure = runCatching { publishWork(app, repo, root, staged, id, id) }.exceptionOrNull()
            assertEquals(DownloadIssue.Conflict, (failure as TransferFailure).issue)
            assertEquals(local.absolutePath, repo.getWorkById(id)?.localPath)
            assertFalse(root.resolve("library/$id").exists())
        } finally { db.close(); root.deleteRecursively() }
        Unit
    }

    @Test fun processRestartResumesBytesAndWaitsForSourceApproval() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "range-restore").toFile()
        val context = object : ContextWrapper(app) { override fun getExternalFilesDir(type: String?) = root }
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        var owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val id = "RJ123456"
        try {
            val repo = LibraryRepository(db)
            val old = root.resolve("original/$id")
            old.resolve("Disc1").mkdirs()
            old.resolve("Disc1/01.wav").writeText("audio")
            repo.importFromDirectory(context, old).getOrThrow()
            val track = repo.getTracksForWork(id).first().single()
            repo.savePlaybackProgress(track.id, 5000)
            val record = DownloadRecord(id, id, "Downloading", UUID.randomUUID().toString())
            db.downloadDao().put(record)
            val received = archive()
            val half = received.size / 2
            val part = root.resolve(".yogurt-downloads/${record.attempt}/work.zip")
            part.parentFile!!.mkdirs()
            part.writeBytes(received.copyOf(half))
            cc.onsei.yogurt.dlsite.ArchivePartial.reset(cc.onsei.yogurt.dlsite.ArchivePartial.metadata(part), "\"v1\"", received.size.toLong())
            var calls = 0
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                val request = chain.request()
                check(request.header("Range") == "bytes=$half-" && request.header("If-Range") == "\"v1\"")
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
                    .code(206).header("ETag", "\"v1\"").header("Content-Range", "bytes $half-${received.lastIndex}/${received.size}")
                    .body(received.copyOfRange(half, received.size).toResponseBody()).build()
            }.build()
            val source = DlsiteDownloads(http, object : StoreCookies {
                override fun read(url: String) = "eridjp=fixture"
                override fun save(url: String, headers: List<String>) {}
            })
            fun manager() = DownloadManager(context, repo, db.downloadDao(), flowOf(NetworkPermit(false)), source, owner)
            var manager = manager()
            suspend fun state(status: DownloadStatus) = withTimeout(10000) {
                manager.tasks.first { it.singleOrNull()?.status == status }.single()
            }
            assertEquals(half.toLong(), state(DownloadStatus.Paused).bytesDownloaded)
            manager.resume(id).join()
            assertEquals(old.path, state(DownloadStatus.Failed).conflictingSource)
            assertEquals(old.path, repo.getWorkById(id)?.localPath)
            owner.coroutineContext.job.cancelAndJoin()
            owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            manager = manager()
            assertEquals(old.path, state(DownloadStatus.Failed).conflictingSource)
            manager.approveSource(id, "stale").join()
            assertEquals(old.path, repo.getWorkById(id)?.localPath)
            manager.approveSource(id, old.path).join()
            state(DownloadStatus.Completed)
            assertEquals(1, calls)
            assertEquals(root.resolve("library/$id").path, repo.getWorkById(id)?.localPath)
            assertEquals(track.id, repo.getWorkById(id)?.lastTrackId)
            assertEquals(5000L, repo.getTracksForWork(id).first().single().lastPositionMs)
            assertTrue(old.resolve("Disc1/01.wav").isFile)
        } finally { owner.coroutineContext.job.cancelAndJoin(); db.close(); root.deleteRecursively() }
        Unit
    }

    @Test fun commandsNetworkChangesAndPublicationRecovery() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(),"download-tests").toFile()
        val context = object : ContextWrapper(app) { override fun getExternalFilesDir(type: String?) = root }
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val repo = LibraryRepository(db)
        val policy = MutableStateFlow(NetworkPermit(false))
        val id = "RJ123456"
        val second = "RJ123457"
        var waitForCancellation = true
        val entered = kotlinx.coroutines.channels.Channel<String>(8)
        var payload = archive()
        var storageFull = false
        val source = object : ArchiveSource {
            override suspend fun probe(id: String, network: Network?) = 10L
            override suspend fun download(id: String, network: Network?, file: File, progress: (Long,Long)->Unit) {
                entered.send(id)
                if (waitForCancellation && id == "RJ123456") {
                    file.writeText("incomplete")
                    awaitCancellation()
                }
                if (storageFull) throw TransferFailure(DownloadIssue.Storage)
                file.writeBytes(payload)
            }
        }
        var owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        fun manager() = DownloadManager(context,repo,db.downloadDao(),policy,source,owner)
        var manager = manager()
        suspend fun status(id: String, value: DownloadStatus) = withTimeoutOrNull(10000) {
            manager.tasks.first { list -> list.any { it.workId == id && it.status == value } }.single { it.workId == id }
        } ?: error("Expected $id $value, got ${manager.tasks.value}")
        try {
            manager.enqueue(id).join()
            assertEquals(id, entered.receive())
            manager.enqueue(second).join()
            status(second,DownloadStatus.Completed)
            assertEquals(second, entered.receive())
            assertFalse(root.resolve("library/$id").exists())
            policy.value = NetworkPermit(true)
            assertEquals(DownloadIssue.Wifi,status(id,DownloadStatus.Paused).issue)
            manager.resume(id).join()
            status(id,DownloadStatus.Paused)
            assertTrue(entered.tryReceive().isFailure)
            policy.value = NetworkPermit(false)
            manager.resume(id).join()
            assertEquals(id, entered.receive())
            val cancel = manager.cancel(id)
            val retry = manager.enqueue(id)
            cancel.join(); retry.join()
            assertEquals(id, entered.receive())
            manager.pause(id).join()
            waitForCancellation = false
            storageFull = true
            manager.resume(id).join()
            assertEquals(DownloadIssue.Storage,status(id,DownloadStatus.Failed).issue)
            storageFull = false
            manager.resume(id).join()
            status(id,DownloadStatus.Completed)
            val track = repo.getTracksForWork(id).first().single()
            repo.updateTrackPosition(track.id,12345)
            val sub = root.resolve("library/$id/Disc1/sub/01.wav.ja.vtt").apply { parentFile!!.mkdirs(); writeText("user") }
            manager.cancel(id).join()
            payload = archive("different")
            manager.enqueue(id).join()
            assertEquals(DownloadIssue.Conflict,status(id,DownloadStatus.Failed).issue)
            assertEquals("audio", root.resolve("library/$id/Disc1/01.wav").readText())
            assertEquals("user",sub.readText())
            manager.cancel(id).join()
            payload = byteArrayOf(1,2,3)
            manager.enqueue(id).join()
            status(id,DownloadStatus.Failed)
            assertEquals(12345L,repo.getTracksForWork(id).first().single().lastPositionMs)

            owner.coroutineContext.job.cancelAndJoin()
            // Process died after the rename but before the Room import acknowledgement.
            db.downloadDao().put(DownloadRecord(id,id,"Unpacking",UUID.randomUUID().toString(),publishing=true))
            db.downloadDao().put(DownloadRecord("RJ123458","pending","Downloading",UUID.randomUUID().toString()))
            owner = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            manager = manager()
            status(id,DownloadStatus.Completed)
            status("RJ123458",DownloadStatus.Paused)
            assertEquals(track.id,repo.getTracksForWork(id).first().single().id)
            assertEquals("user",sub.readText())
        } finally { owner.coroutineContext.job.cancelAndJoin(); db.close(); root.deleteRecursively() }
        Unit
    }

    /** Exercise the signed-in download with a disposable library and the production publisher. */
    @Test fun purchasedWorkSmoke() = runBlocking {
        val argument = InstrumentationRegistry.getArguments().getString("purchasedWork")
        assumeNotNull(argument)
        val id = requireNotNull(argument)
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "purchased-smoke").toFile()
        val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        try {
            // An optional device fixture avoids re-downloading a large purchased work on each run.
            val archive = if (InstrumentationRegistry.getArguments().getString("useLocalArchive") == "true") {
                require(id.matches(Regex("(RJ|BJ|VJ)[0-9]+")))
                requireNotNull(app.getExternalFilesDir(null)).resolve("$id.exe")
            } else root.resolve("work.zip").also { DlsiteDownloads().download(id, null, it) { _, _ -> } }
            val archiveBytes = archive.length()
            val album = root.resolve("album")
            unpackArchive(archive, album)
            val fileCount = album.walkTopDown().count { it.isFile }
            val repository = LibraryRepository(db)
            publishWork(app, repository, root, album, id, id)
            val tracks = repository.getTracksForWork(id).first()
            assertTrue("Expected imported tracks", tracks.isNotEmpty())
            for (track in tracks) {
                val metadata = android.media.MediaMetadataRetriever()
                try {
                    metadata.setDataSource(app, android.net.Uri.parse(track.fileUri))
                    val duration = metadata.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                    assertTrue("Expected readable audio with a duration", (duration?.toLongOrNull() ?: 0) > 0)
                } finally { metadata.release() }
            }
            InstrumentationRegistry.getInstrumentation().sendStatus(0, android.os.Bundle().apply {
                putLong("archiveBytes", archiveBytes)
                putInt("extractedFiles", fileCount)
                putInt("readableTracks", tracks.size)
            })
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
