package cc.onsei.yogurt.data.db

import androidx.room.*
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import cc.onsei.yogurt.data.model.Work
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "favorite_collections", indices = [Index(value = ["name"], unique = true)])
internal data class FavoriteCollection(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    // The original collection uses a localized name until the user renames it.
    @ColumnInfo(collate = ColumnInfo.NOCASE) val name: String? = null,
    @ColumnInfo(name = "is_default") val isDefault: Boolean = false,
)

@Entity(tableName = "favorite_members", primaryKeys = ["collection_id", "work_id"],
    indices = [Index("work_id")], foreignKeys = [
        ForeignKey(entity = FavoriteCollection::class, parentColumns = ["id"], childColumns = ["collection_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = Work::class, parentColumns = ["id"], childColumns = ["work_id"], onDelete = ForeignKey.CASCADE),
    ])
internal data class FavoriteMember(
    @ColumnInfo(name = "collection_id") val collectionId: Long,
    @ColumnInfo(name = "work_id") val workId: String,
)

internal data class FavoriteGroup(
    @Embedded val collection: FavoriteCollection,
    @Relation(parentColumn = "id", entityColumn = "collection_id", entity = FavoriteMember::class, projection = ["work_id"])
    val workIds: Set<String>,
)

internal data class CollectionOption(@Embedded val collection: FavoriteCollection, val included: Boolean)

private fun seedCollection(db: SupportSQLiteDatabase) {
    db.execSQL("INSERT INTO favorite_collections (id, name, is_default) VALUES (1, NULL, 1)")
}

internal val createFavoriteCollection = object : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) = seedCollection(db)
}

internal class FavoriteMigration : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        seedCollection(db)
        db.execSQL("INSERT INTO favorite_members SELECT 1, id FROM works WHERE is_favorite = 1")
    }
}

@Dao
internal abstract class FavoriteDao {
    @Transaction
    @Query("SELECT * FROM favorite_collections ORDER BY id")
    abstract fun observe(): Flow<List<FavoriteGroup>>

    @Query("""SELECT c.*, EXISTS (SELECT 1 FROM favorite_members m
        WHERE m.collection_id = c.id AND m.work_id = :workId) AS included
        FROM favorite_collections c ORDER BY c.id""")
    abstract fun optionsForWork(workId: String): Flow<List<CollectionOption>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insert(collection: FavoriteCollection): Long

    @Query("SELECT id FROM favorite_collections WHERE name IS :name ORDER BY id LIMIT 1")
    protected abstract suspend fun findNamed(name: String?): Long?

    @Transaction
    open suspend fun findOrCreate(name: String?): Long =
        findNamed(name) ?: insert(FavoriteCollection(name = name)).also { check(it > 0) }

    @Transaction
    @Query("SELECT * FROM favorite_collections ORDER BY id")
    abstract suspend fun backupGroups(): List<FavoriteGroup>

    suspend fun create(name: String): Long {
        val trimmed = name.trim()
        return if (trimmed.isEmpty()) -1 else insert(FavoriteCollection(name = trimmed))
    }

    @Query("UPDATE OR IGNORE favorite_collections SET name = :name WHERE id = :id")
    protected abstract suspend fun updateName(id: Long, name: String): Int

    suspend fun rename(id: Long, name: String): Boolean =
        name.isNotBlank() && updateName(id, name.trim()) == 1

    @Query("""INSERT OR IGNORE INTO favorite_members (collection_id, work_id)
        SELECT collection_id, :to FROM favorite_members WHERE work_id = :from""")
    abstract suspend fun copyMemberships(from: String, to: String)

    @Query("UPDATE favorite_collections SET is_default = (id = :id) WHERE EXISTS (SELECT 1 FROM favorite_collections WHERE id = :id)")
    abstract suspend fun setDefault(id: Long)

    @Query("SELECT id FROM favorite_collections WHERE is_default = 1")
    protected abstract suspend fun defaultId(): Long

    @Query("SELECT id FROM favorite_collections WHERE id != :id ORDER BY id LIMIT 1")
    protected abstract suspend fun alternative(id: Long): Long?

    @Query("DELETE FROM favorite_collections WHERE id = :id")
    protected abstract suspend fun deleteCollection(id: Long)

    @Transaction
    open suspend fun delete(id: Long) {
        val other = alternative(id) ?: return
        if (defaultId() == id) setDefault(other)
        deleteCollection(id)
    }

    @Query("""INSERT OR IGNORE INTO favorite_members (collection_id, work_id)
        SELECT :id, works.id FROM works WHERE works.id IN (:workIds)
        AND EXISTS (SELECT 1 FROM favorite_collections WHERE id = :id)""")
    protected abstract suspend fun addMembers(id: Long, workIds: List<String>)

    @Query("DELETE FROM favorite_members WHERE collection_id = :id AND work_id IN (:workIds)")
    protected abstract suspend fun removeMembers(id: Long, workIds: List<String>): Int

    @Transaction
    open suspend fun setMembership(id: Long, workIds: Collection<String>, included: Boolean) {
        for (batch in workIds.chunked(900)) {
            if (included) addMembers(id, batch) else removeMembers(id, batch)
        }
    }

    @Transaction
    open suspend fun toggleDefault(workId: String) {
        val id = defaultId()
        val work = listOf(workId)
        if (removeMembers(id, work) == 0) addMembers(id, work)
    }
}
