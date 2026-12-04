package cc.onsei.yogurt.translation

import org.junit.Assert.*
import org.junit.Test

class TranslationWindowsTest {
    @Test fun preservesShortPausesAndSplitsLongSpeechAtFullContext() {
        val frames = ByteArray(6500)
        frames.fill(1, 5, 45)
        frames.fill(1, 235, 280)
        frames.fill(1, 802, 4002)
        assertEquals(listOf(Window(0, 295), Window(787, 3587), Window(3587, 4017)),
            speechWindows(frames, frames.size))
    }

    @Test fun priorityStartsWithTheCurrentUtteranceAndKeepsUnfinishedEdgesForLater() {
        val flags = ByteArray(1800)
        flags.fill(1, 0, 210)       // started before this seek
        flags.fill(1, 450, 700)     // contains the playhead
        flags.fill(1, 805, 1020)    // ready in the same pass
        flags.fill(1, 1680, 1800)   // continues beyond this block
        assertNull(firstNearbyWindow(flags, 30100, 30200, false))
        assertEquals(Window(30535, 31135), firstNearbyWindow(flags, 30100, 30600, false))
        assertNull(firstNearbyWindow(flags, 30100, 31800, false))
        assertEquals(Window(31765, 31900), firstNearbyWindow(flags, 30100, 31800, true))
    }

    @Test fun longUtterancesUseABoundedWindowDespiteBriefVadGaps() {
        val flags = ByteArray(6000) { if (it % 81 == 0) 0 else 1 }
        assertEquals(Window(12900, 15700), firstNearbyWindow(flags, 10000, 13000, false))
    }

    @Test fun fullScanBackfillsAroundEarlyCaptionsEvenWhenWindowBoundariesDiffer() {
        val plan = listOf(Window(100, 300), Window(350, 600), Window(700, 900))
        val done = setOf(Window(220, 400), Window(450, 500), Window(620, 650))
        val merged = includeCompleted(plan, done)
        assertEquals(listOf(Window(100, 220), Window(220, 400), Window(400, 450), Window(450, 500),
            Window(500, 600), Window(620, 650), Window(700, 900)), merged)
        assertEquals(merged, includeCompleted(merged, done))
    }

    @Test fun seekingAheadLeavesAnUntranslatedHoleInTheTimeline() {
        val plan = listOf(Window(100, 300), Window(400, 600), Window(700, 800))
        assertEquals(listOf(SubtitleSpan(0, 1000), SubtitleSpan(3000, 7000), SubtitleSpan(8000, 10000)),
            readySpans(plan, setOf(plan[1]), 10000))
        assertEquals(listOf(SubtitleSpan(0, 10000)), readySpans(plan, plan.toSet(), 10000))
        assertEquals(listOf(SubtitleSpan(0, 10000)), readySpans(emptyList(), emptySet(), 10000))
    }

    @Test fun legacyPartialCacheClaimsOnlyItsCompletedWindows() {
        val done = setOf(Window(500, 700), Window(100, 250))
        assertEquals(listOf(SubtitleSpan(1000, 2500), SubtitleSpan(5000, 7000)), readySpans(null, done, 0))
    }

    @Test fun skipsNoiseAndClampsToTrackBounds() {
        assertTrue(speechWindows(ByteArray(8) { 1 }, 8).isEmpty())
        assertEquals(listOf(Window(0, 16)), speechWindows(ByteArray(16) { 1 }, 16))
    }

    @Test fun seekChoosesContainingOrNextUnfinishedWindowThenWraps() {
        val pending = listOf(Window(10, 20), Window(70, 90))
        assertEquals(pending[1], nextWindow(pending, 25))
        assertEquals(pending[1], nextWindow(pending, 89))
        assertEquals(pending[0], nextWindow(pending, 90))
    }

    @Test fun restoresTimestampsAndUnicodeAndDiscardsEmptySegments() {
        val cues = translatedCues(Window(1000, 1200), "0\t212\t 中文🎵\n205\t220\t重複\n".encodeToByteArray())
        assertEquals(1, cues.size)
        assertEquals("中文🎵", cues.single().text)
        assertEquals(10.0, cues.single().startSeconds, 0.0)
        assertEquals(12.0, cues.single().endSeconds, 0.0)
    }
}
