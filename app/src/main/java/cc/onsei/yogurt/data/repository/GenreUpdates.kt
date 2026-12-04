package cc.onsei.yogurt.data.repository

import android.content.SharedPreferences
import cc.onsei.yogurt.data.db.WorkMetadataDao
import cc.onsei.yogurt.data.model.GenreLabel
import cc.onsei.yogurt.dlsite.genres.DlsiteGenreIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.TimeUnit

internal class GenreUpdates(
    private val dao: WorkMetadataDao,
    private val preferences: SharedPreferences,
    private val fetch: (String) -> Map<Int, String> = DlsiteGenreIndex()::fetchLocale,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()

    suspend fun refreshIfDue() = withContext(Dispatchers.IO) {
        lock.withLock {
            val time = now()
            val next = preferences.getLong("next_check", 0)
            if (next - time in 1..TimeUnit.DAYS.toMillis(7)) return@withLock
            val retryAfter = try {
                val labels = mutableListOf<GenreLabel>()
                for (locale in DlsiteGenreIndex.localeKeys.keys) {
                    currentCoroutineContext().ensureActive()
                    fetch(locale).forEach { (id, name) -> labels.add(GenreLabel(id, locale, name)) }
                }
                currentCoroutineContext().ensureActive()
                // A Room batch insert is transactional. Unlisted IDs and languages retain their last name.
                dao.updateGenreLabels(labels)
                TimeUnit.DAYS.toMillis(7)
            } catch (_: IOException) {
                TimeUnit.HOURS.toMillis(1)
            } catch (_: JSONException) {
                TimeUnit.HOURS.toMillis(1)
            } catch (_: android.database.sqlite.SQLiteException) {
                TimeUnit.HOURS.toMillis(1)
            }
            preferences.edit().putLong("next_check", now() + retryAfter).apply()
        }
    }
}
