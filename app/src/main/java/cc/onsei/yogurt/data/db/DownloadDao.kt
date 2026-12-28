package cc.onsei.yogurt.data.db

import androidx.room.*

@Entity(tableName = "download_tasks")
internal data class DownloadRecord(@PrimaryKey val workId: String, val title: String, val phase: String,
    val attempt: String, val total: Long = 0L, val issue: String? = null, val publishing: Boolean = false,
    val conflictingSource: String? = null, val approvedSource: String? = null, val destination: String? = null,
    @ColumnInfo(defaultValue = "0") val addedAt: Long = System.currentTimeMillis())

@Dao
internal interface DownloadDao {
    @Query("SELECT * FROM download_tasks ORDER BY rowid") suspend fun all(): List<DownloadRecord>
    @Query("SELECT * FROM download_tasks WHERE workId = :id") suspend fun get(id: String): DownloadRecord?
    @Upsert suspend fun put(record: DownloadRecord)
    @Query("DELETE FROM download_tasks WHERE workId = :id") suspend fun remove(id: String)
}
