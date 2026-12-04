package cc.onsei.yogurt.translation

import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.SubtitleParser
import cc.onsei.yogurt.subtitle.matchingSidecar
import org.junit.Assert.*
import org.junit.Test

class GeneratedVttTest {
    @Test fun portableWebVttRestoresMidTrackProgressAndSilence() {
        val speech = Window(360001, 360150)
        val silence = Window(360151, 360160)
        val cue = Cue(3600.01, 3601.5, "日本語 <字幕>\n中文 &amp;")
        val saved = Checkpoint(mutableMapOf(speech to listOf(cue), silence to emptyList()), false,
            listOf(Window(100, 200), speech, silence), 3601600)
        for (task in SubtitleTask.entries) {
            val text = GeneratedVtt.encode(task, saved)
            assertTrue(text.contains("01:00:00.010 --> 01:00:01.500"))
            assertEquals(listOf(cue), SubtitleParser.parseVtt(text))
            assertEquals(saved, GeneratedVtt.decode(task, text))
            assertThrows(SubtitleFileConflict::class.java) { GeneratedVtt.decode(task, text.replace("日本語", "英文")) }
        }
    }

    @Test fun fullySilentTrackAndEarlyResultsRoundTrip() {
        val silent = Checkpoint(complete = true, plan = emptyList(), durationMs = 35000)
        val partial = Checkpoint(mutableMapOf(Window(0, 100) to emptyList()))
        for (saved in listOf(silent, partial)) {
            val task = SubtitleTask.JAPANESE
            assertEquals(saved, GeneratedVtt.decode(task, GeneratedVtt.encode(task, saved)))
        }
    }

    @Test fun keepGeneratedFilesOutOfSuppliedSubtitleSelection() {
        val files = listOf("一.wav.yogurt.zh.vtt", "一.wav.yogurt.ja.vtt")
        assertNull(matchingSidecar("一.wav", files) { it })
        assertEquals("一.wav.zh.vtt", matchingSidecar("一.wav", files + "一.wav.zh.vtt") { it })
    }
}
