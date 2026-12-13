package cc.onsei.yogurt.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import cc.onsei.yogurt.data.model.Work

// Independent of works: a completed row retains its original path until the whole batch is dismissed.
@Entity(tableName = "work_deletion_requests")
internal data class WorkDeletionRequest(@PrimaryKey val id: String, val title: String, val location: String?,
    val createdAt: Long, val ordinal: Int, val completed: Boolean = false, val resolvedPath: String? = null) {
    fun expectedWork() = Work(id = id, title = title, localPath = location, createdAt = createdAt)
}

@Dao
internal interface WorkDeletionDao {
    @Insert suspend fun begin(rows: List<WorkDeletionRequest>)
    @Query("SELECT * FROM work_deletion_requests ORDER BY ordinal") suspend fun read(): List<WorkDeletionRequest>
    @Query("UPDATE work_deletion_requests SET completed = 1 WHERE id = :id") suspend fun finish(id: String)
    @Query("UPDATE work_deletion_requests SET resolvedPath = :path WHERE id = :id")
    suspend fun rememberPath(id: String, path: String)
    @Query("SELECT resolvedPath FROM work_deletion_requests WHERE id = :id") suspend fun savedPath(id: String): String?
    @Query("SELECT EXISTS(SELECT 1 FROM work_deletion_requests WHERE id = :id AND completed = 0)") suspend fun pending(id: String): Boolean
    @Query("DELETE FROM work_deletion_requests") suspend fun clear()
}
