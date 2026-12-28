package cc.onsei.yogurt.playback

import androidx.media3.common.Player

enum class PlaybackMode(val repeatMode: Int) {
    SEQUENTIAL(Player.REPEAT_MODE_OFF),
    REPEAT_ALL(Player.REPEAT_MODE_ALL),
    REPEAT_ONE(Player.REPEAT_MODE_ONE),
    PAUSE_AFTER_TRACK(Player.REPEAT_MODE_OFF);

    fun next() = entries[(ordinal + 1) % entries.size]

    // Media3 reports OFF for both non-repeating modes.
    internal fun withRepeatMode(mode: Int): PlaybackMode = when (mode) {
        repeatMode -> this
        Player.REPEAT_MODE_ALL -> REPEAT_ALL
        Player.REPEAT_MODE_ONE -> REPEAT_ONE
        else -> SEQUENTIAL
    }
}
