package cc.onsei.yogurt.data.db

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "excluded_folders")
internal data class ExcludedFolder(@PrimaryKey val uri: String)

internal data class IndexedAudio(val id: Long, @ColumnInfo(name = "file_uri") val fileUri: String, val excluded: Boolean)

@Dao
internal interface ExclusionDao {
    @Query("SELECT uri FROM excluded_folders ORDER BY uri")
    fun folders(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(folder: ExcludedFolder)

    @Query("DELETE FROM excluded_folders WHERE uri = :uri")
    suspend fun remove(uri: String)

    @Query("SELECT id, file_uri, excluded FROM tracks")
    suspend fun audio(): List<IndexedAudio>

    @Query("UPDATE tracks SET excluded = :excluded WHERE id IN (:ids)")
    suspend fun setExcluded(ids: List<Long>, excluded: Boolean)
}
