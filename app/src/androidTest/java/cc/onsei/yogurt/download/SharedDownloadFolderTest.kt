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
import java.nio.file.Files
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SharedDownloadFolderTest {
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
