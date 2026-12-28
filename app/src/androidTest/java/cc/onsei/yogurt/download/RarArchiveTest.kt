package cc.onsei.yogurt.download

import androidx.test.platform.app.InstrumentationRegistry
import androidx.room.Room
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.dlsite.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.zip.CRC32

class RarArchiveTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val audio = byteArrayOf(1, 2, 3, 4, 5)

    // Minimal stored RAR5 member. All variable-length integers in this fixture fit in one byte.
    private fun rar(name: String, prefix: Int = 324192, corrupt: Boolean = false, volume: Boolean = false, last: Boolean = false): ByteArray {
        fun crc(bytes: ByteArray): ByteArray {
            val value = CRC32().apply { update(bytes) }.value
            return ByteArray(4) { (value ushr (8 * it)).toByte() }
        }
        val out = ByteArrayOutputStream()
        fun block(header: ByteArray) {
            require(header.size < 128)
            val bytes = byteArrayOf(header.size.toByte()) + header
            out.write(crc(bytes))
            out.write(bytes)
        }
        if (prefix > 0) out.write(ByteArray(prefix).apply { this[0] = 77; this[1] = 90 })
        out.write(byteArrayOf(82, 97, 114, 33, 26, 7, 1, 0))
        block(if (last) byteArrayOf(1, 0, 3, 1) else byteArrayOf(1, 0, if (volume) 1 else 0))
        val path = name.encodeToByteArray()
        val count = audio.size.toByte()
        block(byteArrayOf(2, 2, count, 4, count, 32) + crc(audio) +
            byteArrayOf(0, 0, path.size.toByte()) + path)
        out.write(if (corrupt) audio.reversedArray() else audio)
        block(byteArrayOf(5, 4, if (volume && !last) 1 else 0))
        return out.toByteArray()
    }

    @Test fun readsJapaneseRarWithOrWithoutExecutablePrefix() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "rar").toFile()
        try {
            for (sfx in listOf(0, 324192, 550123)) {
                val source = root.resolve("received.zip")
                source.writeBytes(rar("音声/挨拶.wav", sfx))
                val target = root.resolve("album-$sfx")
                var progressed = false
                unpackArchive(source, target) { progressed = true }
                assertTrue(progressed)
                assertArrayEquals(audio, target.resolve("音声/挨拶.wav").readBytes())
            }
        } finally { root.deleteRecursively() }
        Unit
    }

    @Test fun rejectsInvalidExecutablesCorruptionAndUnsafePaths() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "invalid-rar").toFile()
        try {
            val source = root.resolve("source.exe")
            val valid = rar("a.wav")
            source.writeBytes(rar("a.wav", volume = true))
            val split = runCatching { unpackArchive(source, root.resolve("split")) }.exceptionOrNull()
            assertTrue(split is TransferFailure && split.issue == DownloadIssue.Split)
            val bad = listOf(byteArrayOf(77, 90, 1, 2), rar("../outside.wav"), rar("..\\outside.wav"),
                rar("C:\\outside.wav"), rar("a.wav", corrupt = true), valid.copyOf(valid.size - 10))
            for ((index, bytes) in bad.withIndex()) {
                source.writeBytes(bytes)
                val error = runCatching { unpackArchive(source, root.resolve("album-$index")) }.exceptionOrNull()
                assertTrue("Case $index should reject invalid data, got $error", error is IOException)
                assertFalse(root.resolve("outside.wav").exists())
            }
        } finally { root.deleteRecursively() }
        Unit
    }

    @Test fun downloadSplitPageResumeAndExtract() = runBlocking {
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "split-http").toFile()
        try {
            val id = "RJ123456"
            val parts = listOf(rar("音声/01.wav", volume = true), rar("音声/02.wav", prefix = 0, volume = true, last = true))
            val total = parts.sumOf { it.size.toLong() }
            val target = root.resolve("work.zip")
            val fetched = mutableListOf<Int>()
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
                when {
                    "/split/" in path -> {
                        check(request.header("Range") == null)
                        val page = (2 downTo 1).joinToString("") { """<a href="/home/download/=/number/$it/product_id/$id.html">part</a>""" }
                        response.code(200).body(page.toResponseBody())
                    }
                    "/number/" in path -> {
                        val n = path.substringAfter("/number/").substringBefore("/").toInt()
                        val part = parts[n - 1]
                        response.header("ETag", "\"v$n\"")
                        when (request.header("Range")) {
                            "bytes=0-0" -> response.code(206).header("Content-Range","bytes 0-0/${part.size}")
                                .body(part.copyOf(1).toResponseBody())
                            "bytes=12-" -> {
                                check(n == 2 && request.header("If-Range") == "\"v2\"")
                                fetched.add(n)
                                response.code(206).header("Content-Range","bytes 12-${part.lastIndex}/${part.size}")
                                    .body(part.copyOfRange(12, part.size).toResponseBody())
                            }
                            else -> {
                                fetched.add(n)
                                response.code(200).body(part.toResponseBody())
                            }
                        }
                    }
                    else -> response.code(302).header("Location","/home/download/split/=/product_id/$id.html")
                        .body("".toResponseBody())
                }.build()
            }.build()
            val source = DlsiteDownloads(http, object : StoreCookies {
                override fun read(url: String) = "eridjp=fixture"
                override fun save(url: String, headers: List<String>) {}
            })
            org.junit.Assert.assertEquals(total, source.probe(id, null))
            val stop = runCatching {
                source.download(id, null, target) { received, _ ->
                    if (received == parts.first().size.toLong() && target.resolve("1").exists()) throw IOException("pause")
                }
            }
            assertTrue(stop.isFailure)
            val partial = target.resolve("2.partial")
            partial.writeBytes(parts.last().copyOf(12))
            ArchivePartial.reset(ArchivePartial.metadata(partial), "\"v2\"", parts.last().size.toLong())
            org.junit.Assert.assertEquals(parts.first().size + 12L, downloadProgress(target)?.size)
            var progress = 0L
            source.download(id, null, target) { received, expected ->
                assertTrue(expected == total && received >= progress && received <= total)
                progress = received
            }
            org.junit.Assert.assertEquals(total, progress)
            org.junit.Assert.assertEquals(listOf(1, 2), fetched)
            val out = root.resolve("work")
            unpackArchive(target, out)
            for (i in 1..2) assertArrayEquals(audio, out.resolve("音声/0$i.wav").readBytes())
            // Also exercise the manager's staging-directory rename, publication and cleanup.
            val context = object : android.content.ContextWrapper(app) {
                override fun getExternalFilesDir(type: String?) = root
            }
            val db = Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            try {
                val repo = LibraryRepository(db)
                val manager = DownloadManager(context, repo, db.downloadDao(), flowOf(NetworkPermit(false)), source, scope)
                manager.enqueue(id).join()
                val task = withTimeout(10000) {
                    manager.tasks.first { it.singleOrNull()?.status in setOf(DownloadStatus.Completed, DownloadStatus.Failed) }.single()
                }
                org.junit.Assert.assertEquals(DownloadStatus.Completed, task.status)
                org.junit.Assert.assertEquals(total, task.totalBytes)
                org.junit.Assert.assertEquals(2, repo.getTracksForWork(id).first().size)
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
                db.close()
            }
            target.resolve("2").writeBytes(parts.first())
            val incomplete = runCatching { unpackArchive(target, root.resolve("incomplete")) }.exceptionOrNull()
            assertTrue(incomplete is TransferFailure && incomplete.issue == DownloadIssue.Split)
        } finally { root.deleteRecursively() }
        Unit
    }

    // Optional libarchive test corpus: numbered directories of volumes, each with
    // a sibling .txt listing the independently verified CRC32 of every file.
    @Test fun compressedVolumeFixtures() = runBlocking {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("volumeFixtures") == "true")
        val fixtures = app.cacheDir.resolve("test-fixtures")
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "volumes").toFile()
        try {
            val sets = fixtures.listFiles()!!.filter { it.isDirectory }
            assertTrue(sets.isNotEmpty())
            for (set in sets) {
                val out = root.resolve(set.name)
                if (fixtures.resolve("${set.name}.reject").isFile) {
                    assertTrue(runCatching { unpackArchive(set, out) }.exceptionOrNull() is IOException)
                    continue
                }
                try { unpackArchive(set, out) }
                catch (e: Exception) { throw AssertionError("Failed volume fixture ${set.name}", e) }
                val actual = out.walk().filter { it.isFile }.map { file ->
                    val crc = CRC32()
                    file.inputStream().use { stream ->
                        val buffer = ByteArray(65536)
                        while (true) {
                            val n = stream.read(buffer)
                            if (n < 0) break
                            crc.update(buffer, 0, n)
                        }
                    }
                    "%08X".format(crc.value)
                }.sorted().toList()
                org.junit.Assert.assertEquals(set.name, fixtures.resolve("${set.name}.txt").readLines().sorted(), actual)
            }
        } finally { root.deleteRecursively() }
        Unit
    }
}
