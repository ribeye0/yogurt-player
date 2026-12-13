package cc.onsei.yogurt.translation

import cc.onsei.yogurt.subtitle.Cue
import org.junit.Assert.*
import org.junit.Test

class LineRecognitionTest {
    private val cues = listOf(Cue(0.1, 1.8, "before"), Cue(2.0, 3.0, "target"), Cue(3.7, 4.0, "after"))

    @Test fun paddingStaysOutOfAdjacentLinesAndPreservesTarget() {
        val range = lineRange(cues, 1, 500)
        assertEquals(Window(200, 300), range.target)
        assertEquals(Window(180, 350), range.input)
        assertEquals(Window(180, 370), lineRange(cues, 1, 1000).input)
        assertEquals(range.target, lineRange(cues, 1, 0).input)
        assertEquals(Window(0, 200), lineRange(cues, 0, 500).input)
        assertEquals(Window(320, 450), lineRange(cues, 2, 500).input)
    }

    @Test fun handlesTouchingLinesAndCapsWhisperInput() {
        val continuous = listOf(Cue(0.0, 2.0, "a"), cues[1], Cue(3.0, 4.0, "b"))
        assertEquals(Window(200, 300), lineRange(continuous, 1, 1000).input)
        val long = listOf(Cue(20.0, 47.8, "long"))
        assertEquals(Window(1990, 4790), lineRange(long, 0, 1000).input)
        assertThrows(IllegalArgumentException::class.java) {
            lineRange(listOf(Cue(0.0, 50.0, "too long")), 0, 500)
        }
    }

    @Test fun onlyOffersDifferentTextOverlappingTheOriginalLine() {
        val target = Window(200, 300)
        assertEquals(LineResult.Unchanged, lineResult("target", target, cues))
        assertEquals(LineResult.NoSpeech, lineResult("old", target, listOf(cues.first(), cues.last())))
        val decoded = listOf(Cue(1.5, 2.0, "ignore"), Cue(2.0, 2.4, "今日"), Cue(2.4, 3.1, "は"),
            Cue(3.3, 3.5, "ignore"))
        assertEquals(LineResult.Candidate("今日は"), lineResult("old", target, decoded))
    }
}
