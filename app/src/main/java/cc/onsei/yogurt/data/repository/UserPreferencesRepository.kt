package cc.onsei.yogurt.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "yogurt_settings")

internal const val DEFAULT_SHORT_AUDIO_SECONDS = 5

data class SeekIntervals(val back: Int = 10, val forward: Int = 10)

enum class SubtitleTextSize(val scale: Float) { SMALL(0.875f), STANDARD(1f), LARGE(1.25f) }

data class SubtitleAppearance(
    val player: SubtitleTextSize = SubtitleTextSize.STANDARD,
    val desktop: SubtitleTextSize = SubtitleTextSize.STANDARD,
    val backgroundTransparency: Int = 0,
)

enum class MiniPlayerAction { REWIND, FAST_FORWARD, PREVIOUS, NEXT, HIDDEN }

/**
 * Manages user preferences stored via Jetpack DataStore Preferences,
 * referencing Salt Player's customization architecture for doujin voice playback.
 */
class UserPreferencesRepository(private val context: Context) {

    private object PreferencesKeys {
        val PRIVACY_MODE = booleanPreferencesKey("privacy_mode")
        val THEME_MODE = stringPreferencesKey("theme_mode") // "system", "dark", "light"
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val AMBIENT_GLOW = booleanPreferencesKey("ambient_glow")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val MINI_PLAYER_ACTION = stringPreferencesKey("mini_player_action")
        val SEEK_STEP_SECONDS = intPreferencesKey("seek_step_seconds")
        val SEEK_BACK = intPreferencesKey("seek_back_seconds")
        val SEEK_FORWARD = intPreferencesKey("seek_forward_seconds")
        val TAG_ROWS = intPreferencesKey("card_tag_rows")
        val WORK_SORT = stringPreferencesKey("work_sort_order")
        val TRACK_SORT = stringPreferencesKey("track_sort_order")
        val PLAYER_SUBTITLE_SIZE = stringPreferencesKey("player_subtitle_size")
        val DESKTOP_SUBTITLE_SIZE = stringPreferencesKey("desktop_subtitle_size")
        val DESKTOP_TRANSPARENCY = intPreferencesKey("desktop_subtitle_transparency")
        val PAUSE_ON_UNPLUG = booleanPreferencesKey("pause_on_unplug")
        val ALL_CARD_TAGS = booleanPreferencesKey("all_card_tags")
        val NOTIFICATION_SUBTITLES = booleanPreferencesKey("notification_subtitles")
        val DESKTOP_SUBTITLES = booleanPreferencesKey("desktop_subtitles")
        val FOLLOW_TRANSCRIPT = booleanPreferencesKey("follow_transcript")
        val REMEMBER_PROGRESS = booleanPreferencesKey("remember_progress")
        val AUDIO_FADE = booleanPreferencesKey("audio_fade")
        val DEFAULT_SLEEP_MINUTES = intPreferencesKey("default_sleep_minutes")
        val STOP_AFTER_TRACK = booleanPreferencesKey("stop_after_track")
        val FILTER_SHORT_AUDIO = intPreferencesKey("filter_short_audio")
        val DOWNLOAD_RATE = doublePreferencesKey("download_rate_mib")
        val WIFI_ONLY_DOWNLOAD = booleanPreferencesKey("wifi_only_download")
    }

    // --- Appearance & Personalization (Salt Player Style) ---
    val themeMode: Flow<String> = context.dataStore.data.map { it[PreferencesKeys.THEME_MODE] ?: "system" }
    val isDynamicColor: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.DYNAMIC_COLOR] ?: true }
    val isAmbientGlow: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.AMBIENT_GLOW] ?: true }
    val isKeepScreenOn: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.KEEP_SCREEN_ON] ?: false }
    val isHapticFeedback: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.HAPTIC_FEEDBACK] ?: true }

    // --- Audio & Playback ---
    val isPrivacyMode: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.PRIVACY_MODE] ?: false }
    val miniPlayerAction = context.dataStore.data.map { preferences ->
        val saved = preferences[PreferencesKeys.MINI_PLAYER_ACTION]
        MiniPlayerAction.entries.find { it.name == saved } ?: MiniPlayerAction.REWIND
    }
    val seekIntervals = context.dataStore.data.map {
        val legacy = it[PreferencesKeys.SEEK_STEP_SECONDS] ?: 10
        SeekIntervals(it[PreferencesKeys.SEEK_BACK] ?: legacy, it[PreferencesKeys.SEEK_FORWARD] ?: legacy)
    }
    val subtitleAppearance = context.dataStore.data.map { prefs ->
        fun size(key: Preferences.Key<String>) =
            SubtitleTextSize.entries.find { it.name == prefs[key] } ?: SubtitleTextSize.STANDARD
        SubtitleAppearance(size(PreferencesKeys.PLAYER_SUBTITLE_SIZE), size(PreferencesKeys.DESKTOP_SUBTITLE_SIZE),
            prefs[PreferencesKeys.DESKTOP_TRANSPARENCY] ?: 0)
    }
    val workSortOrder = context.dataStore.data.map { it[PreferencesKeys.WORK_SORT] }
    val trackSortOrder = context.dataStore.data.map { it[PreferencesKeys.TRACK_SORT] }
    val isPauseOnUnplug: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.PAUSE_ON_UNPLUG] ?: true }
    val cardTagRows = context.dataStore.data.map {
        it[PreferencesKeys.TAG_ROWS] ?: if (it[PreferencesKeys.ALL_CARD_TAGS] == true) Int.MAX_VALUE else 4
    }
    val subtitleNotificationShortcut = context.dataStore.data.map { it[PreferencesKeys.NOTIFICATION_SUBTITLES] != false }
    val desktopSubtitles: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.DESKTOP_SUBTITLES] ?: false }
    val followTranscript: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.FOLLOW_TRANSCRIPT] ?: true }
    val isRememberProgress: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.REMEMBER_PROGRESS] ?: true }
    val isAudioFade: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.AUDIO_FADE] ?: true }

    // --- Sleep Timer ---
    val defaultSleepMinutes: Flow<Int> = context.dataStore.data.map { it[PreferencesKeys.DEFAULT_SLEEP_MINUTES] ?: 30 }
    val isStopAfterTrack: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.STOP_AFTER_TRACK] ?: false }

    // --- Library & Scan ---
    val filterShortAudioSeconds: Flow<Int> = context.dataStore.data.map { it[PreferencesKeys.FILTER_SHORT_AUDIO] ?: DEFAULT_SHORT_AUDIO_SECONDS }

    // --- Download ---
    val downloadRateMiB: Flow<Double> = context.dataStore.data.map { it[PreferencesKeys.DOWNLOAD_RATE] ?: 0.0 }
    suspend fun setDownloadRateMiB(rate: Double) {
        require(rate.isFinite() && (rate == 0.0 || rate >= 0.01))
        context.dataStore.edit { it[PreferencesKeys.DOWNLOAD_RATE] = rate }
    }

    val isWifiOnlyDownload: Flow<Boolean> = context.dataStore.data.map { it[PreferencesKeys.WIFI_ONLY_DOWNLOAD] ?: false }

    // --- Setters ---
    suspend fun setThemeMode(mode: String) {
        context.dataStore.edit { it[PreferencesKeys.THEME_MODE] = mode }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setAmbientGlow(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.AMBIENT_GLOW] = enabled }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setHapticFeedback(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setPrivacyMode(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.PRIVACY_MODE] = enabled }
    }

    suspend fun setMiniPlayerAction(action: MiniPlayerAction) {
        context.dataStore.edit { it[PreferencesKeys.MINI_PLAYER_ACTION] = action.name }
    }

    suspend fun setSeekIntervals(back: Int? = null, forward: Int? = null) {
        context.dataStore.edit {
            if (back != null) it[PreferencesKeys.SEEK_BACK] = back
            if (forward != null) it[PreferencesKeys.SEEK_FORWARD] = forward
        }
    }

    suspend fun setSubtitleTextSize(size: SubtitleTextSize, desktop: Boolean) {
        val key = if (desktop) PreferencesKeys.DESKTOP_SUBTITLE_SIZE else PreferencesKeys.PLAYER_SUBTITLE_SIZE
        context.dataStore.edit { it[key] = size.name }
    }

    suspend fun setDesktopSubtitleTransparency(percent: Int) {
        require(percent in 0..100)
        context.dataStore.edit { it[PreferencesKeys.DESKTOP_TRANSPARENCY] = percent }
    }

    suspend fun setWorkSortOrder(name: String) {
        context.dataStore.edit { it[PreferencesKeys.WORK_SORT] = name }
    }

    suspend fun setTrackSortOrder(name: String) {
        context.dataStore.edit { it[PreferencesKeys.TRACK_SORT] = name }
    }

    suspend fun setPauseOnUnplug(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.PAUSE_ON_UNPLUG] = enabled }
    }

    suspend fun setCardTagRows(rows: Int) {
        require(rows in 0..4 || rows == Int.MAX_VALUE)
        context.dataStore.edit { it[PreferencesKeys.TAG_ROWS] = rows }
    }

    suspend fun setSubtitleNotificationShortcut(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.NOTIFICATION_SUBTITLES] = enabled }
    }

    suspend fun setDesktopSubtitlesFromNotification(enabled: Boolean): Boolean {
        val updated = context.dataStore.edit {
            if (it[PreferencesKeys.NOTIFICATION_SUBTITLES] != false) it[PreferencesKeys.DESKTOP_SUBTITLES] = enabled
        }
        return updated[PreferencesKeys.NOTIFICATION_SUBTITLES] != false
    }

    suspend fun setDesktopSubtitles(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.DESKTOP_SUBTITLES] = enabled }
    }

    suspend fun setFollowTranscript(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.FOLLOW_TRANSCRIPT] = enabled }
    }

    suspend fun setRememberProgress(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.REMEMBER_PROGRESS] = enabled }
    }

    suspend fun setAudioFade(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.AUDIO_FADE] = enabled }
    }

    suspend fun setDefaultSleepMinutes(minutes: Int) {
        context.dataStore.edit { it[PreferencesKeys.DEFAULT_SLEEP_MINUTES] = minutes }
    }

    suspend fun setStopAfterTrack(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.STOP_AFTER_TRACK] = enabled }
    }

    suspend fun setFilterShortAudioSeconds(seconds: Int) {
        context.dataStore.edit { it[PreferencesKeys.FILTER_SHORT_AUDIO] = seconds }
    }

    suspend fun setWifiOnlyDownload(enabled: Boolean) {
        context.dataStore.edit { it[PreferencesKeys.WIFI_ONLY_DOWNLOAD] = enabled }
    }
}
