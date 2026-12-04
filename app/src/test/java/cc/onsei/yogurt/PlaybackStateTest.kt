package cc.onsei.yogurt

import androidx.media3.common.Player
import cc.onsei.yogurt.playback.audioFormatText
import cc.onsei.yogurt.playback.nextRepeatMode
import cc.onsei.yogurt.ui.player.formatTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStateTest {

    @Test
    fun `repeat mode cycle progression`() {
        assertEquals(Player.REPEAT_MODE_OFF, cc.onsei.yogurt.playback.PlayerState().repeatMode)
        assertEquals(Player.REPEAT_MODE_ONE, nextRepeatMode(Player.REPEAT_MODE_ALL))
        assertEquals(Player.REPEAT_MODE_OFF, nextRepeatMode(Player.REPEAT_MODE_ONE))
        assertEquals(Player.REPEAT_MODE_ALL, nextRepeatMode(Player.REPEAT_MODE_OFF))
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
