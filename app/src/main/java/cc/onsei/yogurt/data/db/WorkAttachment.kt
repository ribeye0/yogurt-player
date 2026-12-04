package cc.onsei.yogurt.data.db

import androidx.room.*
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "work_attachments", primaryKeys = ["work_id", "path"],
    foreignKeys = [ForeignKey(entity = Work::class, parentColumns = ["id"], childColumns = ["work_id"], onDelete = ForeignKey.CASCADE)])
internal data class WorkAttachment(
    @ColumnInfo(name = "work_id") val workId: String,
    val path: String,
    val uri: String,
    val mime: String,
) {
    @Ignore val name: String = path.substringAfterLast('/')
    val isImage: Boolean get() = mime.startsWith("image/")
}

@Dao
internal interface AttachmentDao {
    @Query("SELECT * FROM work_attachments WHERE work_id = :workId ORDER BY path")
    fun observe(workId: String): Flow<List<WorkAttachment>>

    @Query("SELECT * FROM work_attachments WHERE work_id = :workId")
    suspend fun indexed(workId: String): List<WorkAttachment>

    @Query("DELETE FROM work_attachments WHERE work_id = :workId AND path IN (:paths)")
    suspend fun remove(workId: String, paths: List<String>)

    @Update
    suspend fun update(attachments: List<WorkAttachment>)

    @Insert
    suspend fun insert(attachments: List<WorkAttachment>)
}
