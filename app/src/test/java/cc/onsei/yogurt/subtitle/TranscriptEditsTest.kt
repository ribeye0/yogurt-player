package cc.onsei.yogurt.subtitle

import cc.onsei.yogurt.data.repository.ManualSubtitle
import cc.onsei.yogurt.translation.*
import org.junit.Assert.*
import org.junit.Test

class TranscriptEditsTest {
    private val script = listOf(Cue(0.0, 1.0, "A.a A.a"), Cue(1.0, 2.0, "A.a"), Cue(1.0, 2.0, "A.a"))

    @Test fun literalReplacementCountsMultipleMatchesAndKeepsTimestamps() {
        val preview = previewReplacements(script, "a.a", "$1", false)!!
        assertEquals(4, preview.sumOf { it.occurrences })
        assertEquals("$1 A.a", preview.first().first)
        assertEquals("$1 $1", preview.first().all)
        assertTrue(previewReplacements(script, "a.a", "B", true)!!.isEmpty())
        val edited = script.revised(preview.associate { it.index to it.all })
        assertEquals(script.map { it.startSeconds to it.endSeconds }, edited.map { it.startSeconds to it.endSeconds })
        assertEquals(script.map { it.text }, edited.map { it.originalText })
    }

    @Test fun repeatedEditsRestoreFirstWordingAndDisambiguateIdenticalRows() {
        val edit = script.revised(mapOf(2 to "第一版")).revised(mapOf(2 to "第二版"))
        assertEquals(script[1], edit[1])
        assertEquals(script[2].text, edit[2].originalText)
        assertEquals(script, edit.revised(mapOf(2 to edit[2].originalText!!)))
    }

    @Test fun manualOffsetDoesNotMoveAnEditToAnotherRow() {
        val manual = ManualSubtitle("A", script, "hash", -1250)
        assertEquals(2, manual.displayCues.size)
        val updated = manual.reviseDisplayed(mapOf(1 to "Last"))
        assertEquals(0.0, updated.displayCues.last().startSeconds, 0.001)
        assertEquals(listOf("A.a A.a", "A.a", "Last"), updated.copy(offsetMs = 0).displayCues.map { it.text })
    }

    @Test fun rejectsInvalidChangesBeforeWriting() {
        assertThrows(IllegalArgumentException::class.java) { script.revised(mapOf(1 to " \n ")) }
        assertThrows(IllegalArgumentException::class.java) { script.revised(mapOf(3 to "new")) }
        assertNull(previewReplacements(script, "A", "x".repeat(MAX_CUE_CHARS), false))
        assertEquals("", previewReplacements(script, "A.a", "", false)!!.last().all)
    }

    @Test fun copiedVttRetainsRevisionsAfterBackfillAndDisplaysOnlyTheNewText() {
        val window = Window(100, 200)
        val earlier = Window(0, 100)
        val saved = Checkpoint(mutableMapOf(window to script.drop(1).revised(mapOf(1 to "雨 <天>\n & "))),
            plan = listOf(earlier, window), durationMs = 2000, revision = 1)
        for (task in SubtitleTask.entries) {
            val moved = GeneratedVtt.decode(task, GeneratedVtt.encode(task, saved))
            assertEquals(saved, moved)
            moved.windows[earlier] = listOf(script.first())
            moved.complete = true
            val text = GeneratedVtt.encode(task, moved)
            assertEquals("雨 <天>\n &", SubtitleParser.parseVtt(text).last().text)
            val decoded = GeneratedVtt.decode(task, text)
            assertEquals(moved, decoded)
            assertEquals(script, decoded.cues().revised(mapOf(2 to "A.a")))
            assertThrows(SubtitleFileConflict::class.java) {
                GeneratedVtt.decode(task, text.replace("雨", "雪"))
            }
        }
    }
}
