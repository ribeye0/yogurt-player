package cc.onsei.yogurt.data.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A voice work in the local library.
 *
 * This is the primary organizational unit. A work contains one or more audio tracks,
 * optional subtitle files, and metadata. Works may come from DLsite purchases or
 * be imported from local files.
 */
@Entity(tableName = "works")
data class Work(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,  // e.g. "RJ01760323" or UUID for local imports

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "circle_name")
    val circleName: String? = null,

    @ColumnInfo(name = "cover_uri")
    val localCoverUri: String? = null,

    @ColumnInfo(name = "work_type")
    val workType: String? = null,  // e.g. "SOU" for voice/audio

    @ColumnInfo(name = "age_category")
    val ageCategory: String? = null,

    @ColumnInfo(name = "dlsite_work_id")
    val dlsiteWorkId: String? = null,  // RJ/BJ/VJ ID, null for local imports

    @ColumnInfo(name = "local_path")
    val localPath: String? = null,

    // Read by the v12 migration. Memberships are now stored in favorite_members.
    @ColumnInfo(name = "is_favorite")
    val legacyFavorite: Boolean = false,

    @ColumnInfo(name = "last_played_at")
    val lastPlayedAt: Long? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "dlsite_title")
    val dlsiteTitle: String? = null,

    @ColumnInfo(name = "metadata_locale")
    val metadataLocale: String? = null,

    @ColumnInfo(name = "metadata_version", defaultValue = "0")
    val metadataVersion: Int = 0,

    @ColumnInfo(name = "all_audio_files_indexed", defaultValue = "0")
    val allAudioFilesIndexed: Boolean = false,

    @ColumnInfo(name = "attachments_indexed", defaultValue = "0")
    val attachmentsIndexed: Boolean = false,

    @ColumnInfo(name = "last_track_id")
    val lastTrackId: Long? = null,

    @ColumnInfo(name = "folder_key")
    val folderKey: String? = null,

    @ColumnInfo(name = "folder_name")
    val folderName: String? = null,

    @ColumnInfo(name = "dlsite_cover_uri")
    val dlsiteCoverUri: String? = null,

    @ColumnInfo(name = "published_import", defaultValue = "0")
    val publishedImport: Boolean = false,

    // First seen by discovery or last extended by a multi-file copy.
    @ColumnInfo(name = "discovery_changed_at")
    val discoveryChangedAt: Long? = null,
) {
    @get:androidx.room.Ignore
    val coverUri: String? get() = dlsiteCoverUri ?: localCoverUri
}

/**
 * An audio track within a work.
 */
@Entity(
    tableName = "tracks",
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = Work::class,
            parentColumns = ["id"],
            childColumns = ["work_id"],
            onDelete = androidx.room.ForeignKey.CASCADE,
        )
    ],
    indices = [
        androidx.room.Index(value = ["work_id"]),
    ]
)
data class Track(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0,

    @ColumnInfo(name = "work_id")
    val workId: String,

    @ColumnInfo(name = "title")
    val title: String,

    @ColumnInfo(name = "file_uri")
    val fileUri: String,

    @ColumnInfo(name = "duration_ms")
    val durationMs: Long? = null,

    @ColumnInfo(name = "track_number")
    val trackNumber: Int = 0,

    @ColumnInfo(name = "subtitle_uri")
    val subtitleUri: String? = null,

    @ColumnInfo(name = "last_position_ms")
    val lastPositionMs: Long = 0,

    @ColumnInfo(name = "scan_path")
    val scanPath: String? = null,

    @ColumnInfo(name = "available", defaultValue = "1")
    val available: Boolean = true,

    // Keep the original private subtitle and preference keys when a provider changes its URI.
    @ColumnInfo(name = "subtitle_identity_uri")
    val subtitleIdentityUri: String? = null,

    @ColumnInfo(defaultValue = "0")
    val excluded: Boolean = false,

    @ColumnInfo(name = "below_duration_limit", defaultValue = "0")
    val belowDurationLimit: Boolean = false,

    @ColumnInfo(name = "duration_checked", defaultValue = "0")
    val durationChecked: Boolean = false,

    @ColumnInfo(name = "discovery_size")
    val discoverySize: Long? = null,
)

/**
 * Voice actor / performer credit for a work.
 */
@Entity(
    tableName = "work_credits",
    primaryKeys = ["work_id", "name", "role"],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = Work::class,
            parentColumns = ["id"],
            childColumns = ["work_id"],
            onDelete = androidx.room.ForeignKey.CASCADE,
        )
    ],
    indices = [
        androidx.room.Index(value = ["work_id"]),
    ]
)
data class WorkCredit(
    @ColumnInfo(name = "work_id")
    val workId: String,

    @ColumnInfo(name = "name")
    val name: String,

    @ColumnInfo(name = "role")
    val role: String = "voice_actor",  // voice_actor, illustrator, scenario, etc.
)

/**
 * Tag / genre attached to a work.
 */
@Entity(
    tableName = "work_tags",
    primaryKeys = ["work_id", "name", "category"],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = Work::class,
            parentColumns = ["id"],
            childColumns = ["work_id"],
            onDelete = androidx.room.ForeignKey.CASCADE,
        )
    ],
    indices = [
        androidx.room.Index(value = ["work_id"]),
    ]
)
data class WorkTag(
    @ColumnInfo(name = "work_id")
    val workId: String,

    @ColumnInfo(name = "name")
    val name: String,

    @ColumnInfo(name = "category")
    val category: String = "genre",
)

@Entity(
    tableName = "work_genres",
    primaryKeys = ["work_id", "genre_id"],
    foreignKeys = [androidx.room.ForeignKey(entity = Work::class, parentColumns = ["id"],
        childColumns = ["work_id"], onDelete = androidx.room.ForeignKey.CASCADE)],
)
internal data class WorkGenre(
    @ColumnInfo(name = "work_id") val workId: String,
    @ColumnInfo(name = "genre_id") val genreId: Int,
    val name: String,
)

@Entity(tableName = "genre_labels", primaryKeys = ["genre_id", "locale"])
internal data class GenreLabel(@ColumnInfo(name = "genre_id") val genreId: Int, val locale: String, val name: String)
