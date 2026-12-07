package cc.onsei.yogurt.ui.library

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.SeekIntervals
import cc.onsei.yogurt.data.repository.dataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryPreferenceRestoreTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication

    @Test fun legacyPreferencesCarryOverUntilIndividuallyChanged() = runBlocking {
        val legacySeek = intPreferencesKey("seek_step_seconds")
        val legacyTags = booleanPreferencesKey("all_card_tags")
        val back = intPreferencesKey("seek_back_seconds")
        val forward = intPreferencesKey("seek_forward_seconds")
        val rows = intPreferencesKey("card_tag_rows")
        val original = app.dataStore.data.first()
        val prefs = app.preferencesRepository
        try {
            app.dataStore.edit {
                it[legacySeek] = 30
                it[legacyTags] = true
                it.remove(back)
                it.remove(forward)
                it.remove(rows)
            }
            assertEquals(SeekIntervals(30, 30), prefs.seekIntervals.first())
            assertEquals(Int.MAX_VALUE, prefs.cardTagRows.first())
            prefs.setSeekIntervals(back = 5)
            assertEquals(SeekIntervals(5, 30), prefs.seekIntervals.first())
            app.dataStore.edit { it[legacyTags] = false }
            assertEquals(4, prefs.cardTagRows.first())
            prefs.setCardTagRows(0)
            assertEquals(0, prefs.cardTagRows.first())
        } finally {
            app.dataStore.edit { prefs ->
                for (key in listOf(legacySeek, back, forward, rows)) {
                    prefs.remove(key)
                    original[key]?.let { prefs[key] = it }
                }
                prefs.remove(legacyTags)
                original[legacyTags]?.let { prefs[legacyTags] = it }
            }
        }
        Unit
    }

    @Test fun worksAndTracksRememberTheirOwnOrderAfterReopening() = runBlocking {
        val keys = listOf(stringPreferencesKey("work_sort_order"), stringPreferencesKey("track_sort_order"))
        val original = app.dataStore.data.first()
        val first = LibraryViewModel()
        try {
            withContext(Dispatchers.Main) {
                first.setSortOrder(LibrarySortOrder.TitleDesc)
                first.setTrackSortOrder(TrackSortOrder.TitleAsc)
            }
            withTimeout(5000) { first.uiState.first { it.sortOrder == LibrarySortOrder.TitleDesc && it.trackSortOrder == TrackSortOrder.TitleAsc } }
            first.viewModelScope.cancel()
            val reopened = LibraryViewModel()
            try {
                withTimeout(5000) { reopened.uiState.first { it.sortOrder == LibrarySortOrder.TitleDesc && it.trackSortOrder == TrackSortOrder.TitleAsc } }
            } finally { reopened.viewModelScope.cancel() }
        } finally {
            first.viewModelScope.cancel()
            app.dataStore.edit { prefs ->
                for (key in keys) {
                    prefs.remove(key)
                    original[key]?.let { prefs[key] = it }
                }
            }
        }
        Unit
    }
}
