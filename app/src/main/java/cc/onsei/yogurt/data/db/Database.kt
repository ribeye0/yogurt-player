package cc.onsei.yogurt.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.AutoMigration
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.model.WorkCredit
import cc.onsei.yogurt.data.model.GenreLabel
import cc.onsei.yogurt.data.model.WorkGenre
import cc.onsei.yogurt.data.model.WorkTag
import kotlinx.coroutines.flow.Flow

// Preserve pre-existing works with no tracks. Hide those whose tracks are all missing or filtered.
private const val VISIBLE_WORK = "(NOT EXISTS (SELECT 1 FROM tracks WHERE work_id = works.id) " +
    "OR EXISTS (SELECT 1 FROM tracks WHERE work_id = works.id AND available = 1 AND excluded = 0 AND below_duration_limit = 0))"

data class DocumentWork(val id: String, val path: String, val discoveryChangedAt: Long?,
    val folderKey: String?, val publishedImport: Boolean, val available: Boolean)

@Dao
interface WorkDao {
    @Query("SELECT * FROM works ORDER BY updated_at DESC")
    fun getAllWorks(): Flow<List<Work>>

    @Query("SELECT local_path FROM works WHERE id != :id AND local_path IS NOT NULL")
    suspend fun otherWorkLocations(id: String): List<String>

    @Query("SELECT * FROM works WHERE " + VISIBLE_WORK + " ORDER BY updated_at DESC")
    fun visibleWorks(): Flow<List<Work>>

    @Query("SELECT * FROM works WHERE id = :id")
    suspend fun getWorkById(id: String): Work?

    @Query("""SELECT id, local_path AS path, discovery_changed_at AS discoveryChangedAt,
        folder_key AS folderKey, published_import AS publishedImport,
        EXISTS (SELECT 1 FROM tracks WHERE work_id = works.id AND available = 1) AS available
        FROM works WHERE local_path LIKE 'content://%'""")
    suspend fun documentSources(): List<DocumentWork>

    @Query("SELECT * FROM works WHERE folder_key IS NULL AND local_path LIKE 'content://%'")
    suspend fun sourcesWithoutFolder(): List<Work>

    @Query("UPDATE works SET folder_key = :key, folder_name = :name WHERE id = :id AND local_path = :location AND folder_key IS NULL")
    suspend fun saveSourceFolder(id: String, location: String, key: String, name: String)

    @Query("SELECT * FROM works WHERE " + VISIBLE_WORK + " AND (title LIKE '%' || :query || '%' OR circle_name LIKE '%' || :query || '%') ORDER BY updated_at DESC")
    fun searchWorks(query: String): Flow<List<Work>>

    @Query("SELECT * FROM works WHERE last_played_at IS NOT NULL AND " + VISIBLE_WORK + " ORDER BY last_played_at DESC, id ASC LIMIT 100")
    fun getRecentlyPlayed(): Flow<List<Work>>

    @Insert
    suspend fun insertWork(work: Work)

    @Query("SELECT * FROM works WHERE local_path = :source ORDER BY created_at, id LIMIT 1")
    suspend fun findBySource(source: String): Work?

    @Query("SELECT * FROM works WHERE id = :id OR dlsite_work_id = :id ORDER BY (id = :id) DESC, created_at, id LIMIT 1")
    suspend fun findByProduct(id: String): Work?

    @Query("UPDATE works SET last_played_at = :time WHERE id = (SELECT work_id FROM tracks WHERE id = :trackId)")
    suspend fun recordPlayedTrack(trackId: Long, time: Long)

    @Query("UPDATE works SET last_track_id = :trackId WHERE id = (SELECT work_id FROM tracks WHERE id = :trackId)")
    suspend fun rememberTrack(trackId: Long)

    @Query("UPDATE works SET last_track_id = NULL, last_played_at = NULL WHERE id = :workId AND last_track_id = :trackId")
    suspend fun clearMovedResumeTrack(workId: String, trackId: Long)

    @Query("UPDATE works SET attachments_indexed = 1 WHERE id = :workId")
    suspend fun markAttachmentsIndexed(workId: String)

    @Update
    suspend fun updateWork(work: Work)

    @Delete
    suspend fun deleteWork(work: Work)

    @Delete
    suspend fun deleteWorks(works: List<Work>)
}

data class WorkTrackCount(val workId: String, val count: Int)

data class UnmeasuredTrack(val id: Long, val fileUri: String)

@Dao
interface TrackDao {
    @Query("SELECT work_id AS workId, COUNT(*) AS count FROM tracks WHERE available = 1 AND excluded = 0 AND below_duration_limit = 0 GROUP BY work_id ORDER BY work_id")
    fun countsByWork(): Flow<List<WorkTrackCount>>

    @Query("SELECT * FROM tracks WHERE available = 1 AND excluded = 0 AND below_duration_limit = 0 ORDER BY id ASC")
    fun getAllTracks(): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE work_id = :workId AND available = 1 AND excluded = 0 AND below_duration_limit = 0 ORDER BY track_number ASC")
    fun getTracksForWork(workId: String): Flow<List<Track>>

    @Query("SELECT * FROM tracks WHERE id = :trackId AND excluded = 0 AND below_duration_limit = 0")
    suspend fun getTrackById(trackId: Long): Track?

    @Query("SELECT id, file_uri AS fileUri FROM tracks WHERE available = 1 AND duration_checked = 0 ORDER BY id LIMIT 64")
    suspend fun unmeasuredTracks(): List<UnmeasuredTrack>

    @Query("UPDATE tracks SET duration_ms = :durationMs, duration_checked = 1 WHERE id = :id")
    suspend fun saveDuration(id: Long, durationMs: Long?)

    @Query("UPDATE tracks SET below_duration_limit = (COALESCE(duration_ms, 0) > 0 AND duration_ms < :minimumMs) " +
        "WHERE below_duration_limit != (COALESCE(duration_ms, 0) > 0 AND duration_ms < :minimumMs)")
    suspend fun applyDurationLimit(minimumMs: Long)

    @Insert
    suspend fun insertTrack(track: Track)

    @Insert
    suspend fun insertTracks(tracks: List<Track>)

    @Update
    suspend fun updateTrack(track: Track)

    @Query("UPDATE tracks SET last_position_ms = :positionMs WHERE id = :trackId")
    suspend fun updatePlaybackPosition(trackId: Long, positionMs: Long)

    @Delete
    suspend fun deleteTrack(track: Track)

    @Query("SELECT * FROM tracks WHERE work_id = :workId ORDER BY id")
    suspend fun scanRecords(workId: String): List<Track>

    @Query("SELECT * FROM tracks WHERE work_id = :workId AND id = :id AND available = 1")
    suspend fun trackInWork(workId: String, id: Long): Track?

    @Query("""SELECT EXISTS(SELECT 1 FROM tracks WHERE work_id = :id)
        AND NOT EXISTS(SELECT 1 FROM tracks WHERE work_id = :id AND available = 1)""")
    suspend fun allMissing(id: String): Boolean

    @Query("SELECT id FROM tracks WHERE available = 1 AND id IN (:ids)")
    suspend fun availableIds(ids: List<Long>): List<Long>

    @Query("UPDATE tracks SET available = 0 WHERE work_id IN (:workIds) AND available = 1")
    suspend fun markWorksMissing(workIds: List<String>)

    @Query("UPDATE tracks SET available = 0 WHERE id = :id")
    suspend fun markMissing(id: Long)
}

@Database(
    entities = [WorkDeletionRequest::class, ExcludedFolder::class, FavoriteCollection::class, FavoriteMember::class, Work::class, Track::class, WorkCredit::class, WorkTag::class, WorkAttachment::class, WorkGenre::class, GenreLabel::class, BatchRecord::class, BatchTrack::class, DownloadRecord::class],
    version = 22,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9), AutoMigration(from = 9, to = 10), AutoMigration(from = 11, to = 12), AutoMigration(from = 12, to = 13, spec = FavoriteMigration::class), AutoMigration(from = 13, to = 14), AutoMigration(from = 14, to = 15), AutoMigration(from = 15, to = 16), AutoMigration(from = 16, to = 17), AutoMigration(from = 17, to = 18), AutoMigration(from = 18, to = 19), AutoMigration(from = 19, to = 20), AutoMigration(from = 20, to = 21), AutoMigration(from = 21, to = 22)],
    exportSchema = true,
)
abstract class YogurtDatabase : RoomDatabase() {
    companion object {
        fun open(context: Context, name: String): YogurtDatabase =
            Room.databaseBuilder(context, YogurtDatabase::class.java, name).addMigrations(genreMigration)
                .addCallback(createFavoriteCollection).build()
    }

    internal abstract fun workDeletionDao(): WorkDeletionDao
    internal abstract fun exclusionDao(): ExclusionDao
    internal abstract fun favoriteDao(): FavoriteDao
    internal abstract fun attachmentDao(): AttachmentDao
    internal abstract fun workMetadataDao(): WorkMetadataDao
    internal abstract fun downloadDao(): DownloadDao
    internal abstract fun subtitleBatchDao(): SubtitleBatchDao
    abstract fun workDao(): WorkDao
    abstract fun trackDao(): TrackDao
}
