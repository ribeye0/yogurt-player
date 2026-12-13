package cc.onsei.yogurt.data.db

import androidx.room.*

@Entity(tableName = "subtitle_batches")
internal data class BatchRecord(@PrimaryKey val id: String, val workId: String, val title: String, val language: String, val waitingModel: String? = null,
    val attemptPid: Int? = null, val attemptStarted: Long? = null, val interruption: String? = null,
    @ColumnInfo(defaultValue = "0") val recoveryPending: Boolean = false)

internal enum class BatchOutcome { PENDING, DONE, FAILED, EXPORT_PENDING }

@Entity(tableName = "subtitle_batch_tracks", primaryKeys = ["batchId", "trackId"],
    foreignKeys = [ForeignKey(entity = BatchRecord::class, parentColumns = ["id"],
        childColumns = ["batchId"], onDelete = ForeignKey.CASCADE)])
internal data class BatchTrack(val batchId: String, val trackId: Long, val ordinal: Int, val title: String,
    val outcome: BatchOutcome = BatchOutcome.PENDING)

internal data class SavedBatch(val record: BatchRecord, val tracks: List<BatchTrack>)

@Dao
internal abstract class SubtitleBatchDao {
    @Insert protected abstract suspend fun insert(record: BatchRecord)
    @Insert protected abstract suspend fun insert(tracks: List<BatchTrack>)
    @Query("SELECT * FROM subtitle_batches LIMIT 1") protected abstract suspend fun current(): BatchRecord?
    @Query("SELECT * FROM subtitle_batch_tracks WHERE batchId = :id ORDER BY ordinal")
    protected abstract suspend fun tracks(id: String): List<BatchTrack>

    @Transaction open suspend fun create(batch: SavedBatch) {
        check(current() == null) { "A subtitle batch is already saved" }
        insert(batch.record)
        insert(batch.tracks)
    }

    @Transaction open suspend fun load(): SavedBatch? = current()?.let { SavedBatch(it, tracks(it.id)) }

    @Query("UPDATE subtitle_batch_tracks SET outcome = :outcome WHERE batchId = :batch AND trackId = :track")
    abstract suspend fun finishTrack(batch: String, track: Long, outcome: BatchOutcome)

    @Query("""UPDATE subtitle_batches SET waitingModel = NULL, attemptPid = :pid, attemptStarted = :started,
        interruption = NULL, recoveryPending = 0 WHERE id = :id""")
    abstract suspend fun beginAttempt(id: String, pid: Int, started: Long)

    @Query("UPDATE subtitle_batches SET attemptPid = NULL, attemptStarted = NULL, interruption = :reason, recoveryPending = (:reason IS NOT NULL) WHERE id = :id")
    abstract suspend fun endAttempt(id: String, reason: String?)

    @Query("UPDATE subtitle_batches SET recoveryPending = 0 WHERE id = :id")
    abstract suspend fun acknowledge(id: String)

    @Query("DELETE FROM subtitle_batches WHERE id = :id")
    abstract suspend fun remove(id: String)
}
