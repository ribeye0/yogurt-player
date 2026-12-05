package cc.onsei.yogurt.data.db

import androidx.room.*
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.model.WorkCredit
import cc.onsei.yogurt.data.model.WorkGenre
import cc.onsei.yogurt.data.model.GenreLabel
import cc.onsei.yogurt.data.model.WorkTag
import kotlinx.coroutines.flow.Flow

internal data class WorkGenreDetails(
    @Embedded val genre: WorkGenre,
    @Relation(parentColumn = "genre_id", entityColumn = "genre_id") val labels: List<GenreLabel>,
)

internal data class WorkDetails(
    @Embedded val work: Work,
    @Relation(parentColumn = "id", entityColumn = "work_id") val credits: List<WorkCredit>,
    @Relation(parentColumn = "id", entityColumn = "work_id") val tags: List<WorkTag>,
    @Relation(entity = WorkGenre::class, parentColumn = "id", entityColumn = "work_id") val genres: List<WorkGenreDetails>,
)

internal const val DLSITE_GENRE = "dlsite_genre"
internal const val DLSITE_TRANSLATOR = "dlsite_translator"
internal const val DLSITE_VOICE_ACTOR = "dlsite_voice_actor"
internal val voiceRoles = listOf(DLSITE_VOICE_ACTOR, "voice_actor", "actor")

internal enum class MetadataNameKind { Voice, Tag, DlsiteGenre, Translator }

internal data class CardMetadataName(
    val workId: String,
    val name: String,
    val kind: MetadataNameKind,
    val genreId: Int,
    @Relation(parentColumn = "genreId", entityColumn = "genre_id") val labels: List<GenreLabel>,
)

@Dao
internal interface WorkMetadataDao {
    @Query("SELECT EXISTS(SELECT 1 FROM work_genres)")
    fun observeHasGenres(): Flow<Boolean>

    @Transaction
    @Query("SELECT * FROM works WHERE id = :id")
    fun observe(id: String): Flow<WorkDetails?>

    @Transaction
    @Query("""SELECT DISTINCT work_id AS workId, name,
        CASE WHEN role = '$DLSITE_TRANSLATOR' THEN 'Translator' ELSE 'Voice' END AS kind, 0 AS genreId
        FROM work_credits WHERE role IN (:roles) OR role = '$DLSITE_TRANSLATOR'
        UNION ALL SELECT work_id AS workId, name, 'Tag' AS kind, 0 AS genreId FROM work_tags
        UNION ALL SELECT work_id AS workId, name, 'DlsiteGenre' AS kind, genre_id AS genreId FROM work_genres
        ORDER BY workId, name""")
    fun observeCardNames(roles: List<String>): Flow<List<CardMetadataName>>

    @Query("""UPDATE works SET title = CASE WHEN title = id OR title = dlsite_work_id OR title = :rj OR title = dlsite_title
        THEN :title ELSE title END, dlsite_title = :title, circle_name = CASE WHEN :replaceCircle THEN :circle ELSE COALESCE(:circle, circle_name) END,
        dlsite_work_id = :rj, dlsite_cover_uri = :coverUri,
        metadata_locale = :locale, metadata_version = :version WHERE id = :id""")
    suspend fun updateProduct(id: String, rj: String, title: String, circle: String?, locale: String?, version: Int, replaceCircle: Boolean, coverUri: String?)

    @Query("DELETE FROM work_credits WHERE work_id = :id AND role = :role")
    suspend fun clearCredits(id: String, role: String)

    @Query("DELETE FROM work_tags WHERE work_id = :id AND category = '$DLSITE_GENRE'")
    suspend fun clearLiteralDlsiteTags(id: String)

    @Query("DELETE FROM work_genres WHERE work_id = :id")
    suspend fun clearGenres(id: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addGenres(rows: List<WorkGenre>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun updateGenreLabels(rows: List<GenreLabel>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addCredits(rows: List<WorkCredit>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addTags(rows: List<WorkTag>)
}
