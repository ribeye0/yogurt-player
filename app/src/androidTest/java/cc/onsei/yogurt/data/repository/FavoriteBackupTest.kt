package cc.onsei.yogurt.data.repository

import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class FavoriteBackupTest {
    @Test fun mergeAcrossLibrariesAndReadPreviousBackups() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val names = listOf("backup-src-", "backup-dest-").map { it + System.nanoTime() }
        val (src, dest) = names.map { YogurtDatabase.open(app, it) }
        suspend fun insert(db: YogurtDatabase, id: String, product: String? = null) {
            db.workDao().insertWork(Work(id, "Drama", dlsiteWorkId = product, lastPlayedAt = 1234))
            db.trackDao().insertTrack(Track(workId = id, title = "01", fileUri = "content://provider/$id",
                scanPath = "root#MP3%2F01.mp3", lastPositionMs = 777))
        }
        try {
            insert(src, "a")
            insert(src, "b", "RJ123456")
            insert(src, "c", "RJ999999")
            val group = src.favoriteDao().create("Night")
            src.favoriteDao().setMembership(group, listOf("a", "b", "c"), true)
            src.favoriteDao().setDefault(group)
            src.favoriteDao().create("Empty")
            insert(dest, "new-a")
            insert(dest, "new-b", "RJ123456")
            insert(dest, "existing", "RJ555555")
            val night = dest.favoriteDao().create("Night")
            dest.favoriteDao().setMembership(night, listOf("existing"), true)
            val bytes = ByteArrayOutputStream().also { FavoriteBackup(src).export(it) }.toByteArray()
            val json = JSONObject(String(bytes))
            assertFalse(json.getJSONArray("works").getJSONObject(0).has("positions"))
            repeat(2) {
                assertEquals(FavoriteRestoreResult(2, listOf(SkippedFavorite("Drama", "RJ999999", SkipReason.NOT_FOUND))), FavoriteBackup(dest).restore(bytes.inputStream()))
                val groups = dest.favoriteDao().backupGroups()
                assertEquals(setOf("new-a", "new-b", "existing"), groups.single { it.collection.isDefault }.workIds)
                assertTrue(groups.single { it.collection.name == "Empty" }.workIds.isEmpty())
            }
            insert(dest, "duplicate-a")
            json.put("format", "yogurt-library")
            for (i in 0 until json.getJSONArray("works").length()) json.getJSONArray("works").getJSONObject(i).put("played", 9999)
            val result = FavoriteBackup(dest).restore(json.toString().byteInputStream())
            assertEquals(1, result.matched)
            assertEquals(setOf(SkippedFavorite("Drama", null, SkipReason.AMBIGUOUS),
                SkippedFavorite("Drama", "RJ999999", SkipReason.NOT_FOUND)), result.skipped.toSet())
            val entries = json.getJSONArray("works")
            for (index in 0 until entries.length()) {
                entries.getJSONObject(index).takeIf { it.getString("id") == "a" }?.remove("signature")
            }
            val incomplete = FavoriteBackup(dest).restore(json.toString().byteInputStream())
            assertTrue(SkippedFavorite("Drama", null, SkipReason.INSUFFICIENT_ID) in incomplete.skipped)
            assertEquals(1234L, dest.workDao().getWorkById("new-b")!!.lastPlayedAt)
            assertEquals(777L, dest.trackDao().scanRecords("new-b").single().lastPositionMs)
        } finally {
            src.close()
            dest.close()
            names.forEach(app::deleteDatabase)
        }
    }
}
