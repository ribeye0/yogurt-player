package cc.onsei.yogurt.ui.library

import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.DownloadRecord
import cc.onsei.yogurt.data.db.WorkDeletionRequest
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.translation.SubtitleTask
import cc.onsei.yogurt.translation.subtitleKey
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

class WorkDeletionRecoveryTest {
    @Test fun interruptedRequestCannotDeleteAReplacementAtTheSamePath() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val stamp = UUID.randomUUID().toString()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val db = androidx.room.Room.inMemoryDatabaseBuilder(app, YogurtDatabase::class.java).build()
        val folder = File(app.getExternalFilesDir(null), "library/$stamp")
        check(folder.mkdirs())
        val audio = File(folder, "new.mp3").apply { writeText("replacement") }
        try {
            val work = Work(stamp, "New copy", localPath = folder.path)
            db.workDao().insertWork(work)
            db.workDeletionDao().begin(listOf(WorkDeletionRequest(stamp, "Old copy", folder.path, work.createdAt - 1000, 0)))
            val manager = withContext(Dispatchers.Main) { WorkDeletionManager(app, LibraryRepository(db), app.playbackManager, scope) }
            withTimeout(5000) { manager.state.first { it is WorkDeletion.Confirm } }
            manager.confirm().join()
            val issue = (manager.state.value as WorkDeletion.Result).failures.single().second
            assertEquals(cc.onsei.yogurt.R.string.delete_local_changed, issue)
            assertEquals("replacement", audio.readText())
            assertEquals(work, db.workDao().getWorkById(stamp))
        } finally {
            scope.cancel()
            db.close()
            folder.deleteRecursively()
        }
        Unit
    }

    @Test fun reopenAfterFilesystemDeleteCleansOnlyRemainingOriginalWork() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val stamp = UUID.randomUUID().toString()
        val folder = File(app.getExternalFilesDir(null), "library/$stamp")
        check(folder.mkdirs())
        val work = Work(stamp, "Pending", localPath = folder.path)
        val track = Track(id = -System.nanoTime(), workId = work.id, title = "Audio", fileUri = Uri.fromFile(File(folder, "01.wav")).toString())
        val key = subtitleKey(track)
        val copies = SubtitleTask.entries.map { File(app.noBackupFilesDir, "${it.cacheDirectory}/$key.json") } +
            File(app.noBackupFilesDir, "manual-subtitles/$key")
        val outside = File(app.cacheDir, "$stamp-original.srt")
        val prefs = app.getSharedPreferences("subtitle-source", Context.MODE_PRIVATE)
        val dbName = "delete-$stamp.db"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        var db = YogurtDatabase.open(app, dbName)
        val replacement = work.copy(id = "$stamp-other", createdAt = work.createdAt + 20, title = "Replacement")
        try {
            copies.forEach { it.parentFile!!.mkdirs(); it.writeText("private fixture") }
            outside.writeText("Original third-party subtitles")
            prefs.edit().putString("$key.manual", outside.name).putInt("$key.offset.test", 100).commit()
            db.workDao().insertWork(work)
            db.trackDao().insertTrack(track)
            val done = WorkDeletionRequest(replacement.id, "Previous work", folder.path + "-other", work.createdAt, 0, true)
            db.workDao().insertWork(replacement.copy(localPath = done.location))
            db.downloadDao().put(DownloadRecord(work.id, work.title, "Completed", stamp))
            db.workDeletionDao().begin(listOf(done, WorkDeletionRequest(work.id, work.title, work.localPath, work.createdAt, 1)))
            // Simulate process death after folder removal and before the Room transaction.
            assertTrue(folder.delete())
            db.close()
            db = YogurtDatabase.open(app, dbName)
            val manager = withContext(Dispatchers.Main) { WorkDeletionManager(app, LibraryRepository(db), app.playbackManager, scope) }
            val review = withTimeout(5000) { manager.state.first { it is WorkDeletion.Confirm } } as WorkDeletion.Confirm
            assertTrue(review.interrupted)
            assertEquals(listOf(work.id), review.works.map { it.id })
            assertNotNull(db.workDao().getWorkById(work.id))
            manager.confirm().join()
            val result = manager.state.value as WorkDeletion.Result
            assertTrue(result.failures.isEmpty())
            assertNull(db.workDao().getWorkById(work.id))
            assertNull(db.downloadDao().get(work.id))
            assertNotNull(db.workDao().getWorkById(replacement.id))
            assertTrue(db.workDeletionDao().read().all { it.completed })
            assertTrue(copies.none { it.exists() })
            assertFalse(prefs.contains("$key.manual"))
            assertFalse(prefs.contains("$key.offset.test"))
            assertEquals("Original third-party subtitles", outside.readText())
            manager.dismiss().join()
            assertTrue(db.workDeletionDao().read().isEmpty())
        } finally {
            scope.cancel()
            db.close()
            app.deleteDatabase(dbName)
            outside.delete()
            copies.forEach { it.delete() }
            folder.deleteRecursively()
            prefs.edit().remove("$key.manual").remove("$key.offset.test").commit()
        }
        Unit
    }
}
