package cc.onsei.yogurt.data.repository

import androidx.room.withTransaction
import cc.onsei.yogurt.data.db.DLSITE_GENRE
import cc.onsei.yogurt.data.db.DLSITE_TRANSLATOR
import cc.onsei.yogurt.data.db.DLSITE_VOICE_ACTOR
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.model.WorkCredit
import cc.onsei.yogurt.data.model.WorkGenre
import cc.onsei.yogurt.data.model.GenreLabel
import cc.onsei.yogurt.data.model.WorkTag
import cc.onsei.yogurt.dlsite.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import java.io.IOException

internal val Work.rjId: String?
    get() = WorkIdParser.parse(dlsiteWorkId ?: id)?.takeIf { it.startsWith("RJ") }

private const val METADATA_VERSION = 5
internal fun Work.hasCurrentMetadata(locale: String) = metadataVersion == METADATA_VERSION && metadataLocale == locale

internal enum class LookupResult { Ready, OriginalUnavailable, NotFound, Unavailable }

internal class WorkMetadataRepository(
    private val database: YogurtDatabase,
    private val cacheCover: suspend (String) -> String = { url ->
        DlsiteCovers.cache(cc.onsei.yogurt.YogurtApplication.instance.filesDir, url)
    },
    private val fetch: suspend (String, String) -> ProductMetadata = DlsiteMetadata()::fetch,
) {
    private val dao = database.workMetadataDao()
    // Bound concurrent lookups during a library rescan and serialize updates for each work.
    private val locks = Array(4) { Mutex() }

    suspend fun refresh(id: String, locale: String, force: Boolean = false, linkRj: String? = null): LookupResult =
        try {
            lookup(id, locale, force, linkRj)
        } catch (_: android.database.sqlite.SQLiteException) {
            LookupResult.Unavailable
        }

    private suspend fun lookup(id: String, locale: String, force: Boolean, linkRj: String?): LookupResult =
        locks[Math.floorMod(id.hashCode(), locks.size)].withLock {
            val work = database.workDao().getWorkById(id) ?: return LookupResult.NotFound
            if (linkRj != null && (!id.startsWith("local_") || WorkIdParser.parse(linkRj) != linkRj || !linkRj.startsWith("RJ"))) {
                return LookupResult.NotFound
            }
            val rj = linkRj ?: work.rjId ?: return LookupResult.NotFound
            val relink = linkRj != null && work.rjId != rj
            if (!force && !relink && work.hasCurrentMetadata(locale)) return LookupResult.Ready
            val metadata = try {
                fetch(rj, locale)
            } catch (_: ProductNotFound) {
                return LookupResult.NotFound
            } catch (_: IOException) {
                return LookupResult.Unavailable
            } catch (_: JSONException) {
                return LookupResult.Unavailable
            }
            // Keep the purchased edition's title, tags and voices. Only its circle comes from the original.
            val circle = if (metadata.translation == null) metadata.circle else metadata.translation.originalId?.let { original ->
                try {
                    fetch(original, locale).takeIf { it.translation == null }?.circle
                } catch (_: IOException) {
                    null
                } catch (_: JSONException) {
                    null
                }
            }
            val coverUri = metadata.coverUrl?.let { url ->
                try { cacheCover(url) } catch (_: IOException) { null }
            }
            val retryCover = metadata.coverUrl != null && coverUri == null
            val originalUnavailable = metadata.translation != null && circle == null
            database.withTransaction {
                val current = database.workDao().getWorkById(id) ?: return@withTransaction LookupResult.NotFound
                if (current.rjId != work.rjId) return@withTransaction LookupResult.NotFound
                val staleEditionCredit = metadata.translation != null && current.metadataVersion == 0 &&
                    (current.dlsiteTitle != null || current.circleName == metadata.circle)
                dao.updateProduct(id, rj, metadata.title, circle, locale.takeUnless { originalUnavailable || retryCover },
                    METADATA_VERSION,
                    replaceCircle = relink || staleEditionCredit,
                    coverUri = coverUri ?: current.dlsiteCoverUri.takeUnless { relink })
                dao.clearCredits(id, DLSITE_TRANSLATOR)
                metadata.translation?.translator?.let { name ->
                    dao.addCredits(listOf(WorkCredit(id, name, DLSITE_TRANSLATOR)))
                }
                if (metadata.voices != null || relink) {
                    dao.clearCredits(id, DLSITE_VOICE_ACTOR)
                    dao.addCredits(metadata.voices.orEmpty().map { WorkCredit(id, it, DLSITE_VOICE_ACTOR) })
                }
                if (metadata.genres != null || relink) {
                    val (identified, literals) = metadata.genres.orEmpty().partition { it.id > 0 }
                    dao.clearGenres(id)
                    dao.clearLiteralDlsiteTags(id)
                    dao.addTags(literals.map { WorkTag(id, it.name, DLSITE_GENRE) })
                    dao.addGenres(identified.map { WorkGenre(id, it.id, it.name) })
                    dao.updateGenreLabels(identified.map { GenreLabel(it.id, it.labelLocale ?: locale, it.name) })
                }
                if (originalUnavailable) LookupResult.OriginalUnavailable else LookupResult.Ready
            }
        }
}
