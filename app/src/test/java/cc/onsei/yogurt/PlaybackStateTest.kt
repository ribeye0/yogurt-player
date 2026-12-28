package cc.onsei.yogurt

import androidx.media3.common.Player
import cc.onsei.yogurt.playback.audioFormatText
import cc.onsei.yogurt.playback.PlaybackMode
import cc.onsei.yogurt.ui.player.formatTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateTest {

    @Test
    fun `playback modes cycle back to sequential without sending unsupported repeat modes`() {
        val initial = cc.onsei.yogurt.playback.PlayerState().playbackMode
        assertEquals(PlaybackMode.SEQUENTIAL, initial)
        assertEquals(PlaybackMode.REPEAT_ALL, initial.next())
        assertEquals(PlaybackMode.REPEAT_ONE, PlaybackMode.REPEAT_ALL.next())
        val pause = PlaybackMode.REPEAT_ONE.next()
        assertEquals(PlaybackMode.PAUSE_AFTER_TRACK, pause)
        assertEquals(Player.REPEAT_MODE_OFF, pause.repeatMode)
        assertEquals(pause, pause.withRepeatMode(Player.REPEAT_MODE_OFF))
        assertEquals(PlaybackMode.REPEAT_ONE, pause.withRepeatMode(Player.REPEAT_MODE_ONE))
        assertEquals(initial, pause.next())
    }

    @Test
    fun `audio format indicator extraction`() {
        assertEquals("WAV (Lossless)", audioFormatText("/storage/emulated/0/onsei/RJ01543066/01.wav"))
        assertEquals("FLAC (Hi-Res)", audioFormatText("content://media/audio/123.flac"))
        assertEquals("MP3", audioFormatText("file:///path/to/track.mp3"))
        assertEquals("Opus", audioFormatText("track.opus"))
    }

    @Test
    fun `formatTime helper calculations`() {
        assertEquals("00:00", formatTime(0))
        assertEquals("00:05", formatTime(5_000))
        assertEquals("05:20", formatTime(320_000))
        assertEquals("65:42", formatTime(3_942_000))
    }

    @Test
    fun `stopAfterCurrentTrack defaults and state mutation`() {
        val state = cc.onsei.yogurt.playback.PlayerState()
        assertFalse(state.stopAfterCurrentTrack)

        val updated = state.copy(stopAfterCurrentTrack = true)
        assertTrue(updated.stopAfterCurrentTrack)
    }
}
