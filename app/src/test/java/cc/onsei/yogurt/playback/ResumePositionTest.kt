package cc.onsei.yogurt.playback

import cc.onsei.yogurt.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class ResumePositionTest {
    private val track = Track(workId = "work", title = "track", fileUri = "file:///track.wav", durationMs = 8_000L)

    @Test fun restartInFinalSecondOrPastEnd() {
        for (position in listOf(7_000L, 7_999L, 8_000L, 9_000L)) {
            assertEquals(0L, track.copy(lastPositionMs = position).resumePositionMs)
        }
    }

    @Test fun keepPartialProgressAndAllowUnknownDurations() {
        val partial = track.copy(lastPositionMs = 6_999L)
        assertEquals(6_999L, partial.resumePositionMs)
        assertEquals(6_999L, partial.copy(durationMs = null).resumePositionMs)
        assertEquals(6_999L, partial.copy(durationMs = 0L).resumePositionMs)
    }
}
