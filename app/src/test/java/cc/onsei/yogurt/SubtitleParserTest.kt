package cc.onsei.yogurt.subtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import cc.onsei.yogurt.subtitle.readSuppliedSubtitles
import org.junit.Test

class SubtitleParserTest {
    @Test fun nestedCuesReturnToTheLatestStillActiveLine() {
        val cues = listOf(Cue(0.0, 20.0, "A"), Cue(2.0, 15.0, "B"),
            Cue(2.0, 4.0, "C"), Cue(8.0, 12.0, "D"), Cue(21.0, 23.0, "E"))
        val timeline = CueTimeline(cues)
        for (tick in -1..240) {
            val time = tick / 10.0
            val expected = cues.indexOfLast { it.startSeconds <= time && time < it.endSeconds }
            assertEquals("at $time", expected, timeline.activeAt(time))
        }
    }

    @Test fun opaqueSubtitleStreamUsesItsContents() {
        val content = "\uFEFF1\r\n00:00:00,100 --> 00:00:01,500\r\n字幕"
        assertEquals("字幕", readSuppliedSubtitles(content.byteInputStream()).single().text)
    }

    @Test(expected = java.io.IOException::class) fun oversizedSubtitleStopsReading() {
        val oversized = object : java.io.InputStream() {
            override fun read(): Int = 'a'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b.fill('a'.code.toByte(), off, off + len)
                return len
            }
        }
        readSuppliedSubtitles(oversized)
    }

    @Test fun choosesChineseSidecarWithoutConfusingTrackNumbers() {
        val names = listOf("Track 10.vtt", "Track 1.ja.vtt", "Track 1.mp3.vtt", "Track 1.zh-TW.srt")
        assertEquals("Track 1.zh-TW.srt", cc.onsei.yogurt.subtitle.matchingSidecar("Track 1.mp3", names) { it })
        assertEquals(null, cc.onsei.yogurt.subtitle.matchingSidecar("Track 1.mp3", names.take(1)) { it })
    }


    @Test
    fun `parse valid WebVTT`() {
        val vtt = """
            WEBVTT

            1
            00:00:01.000 --> 00:00:03.000
            こんにちは

            2
            00:00:05.000 --> 00:00:08.500
            今日はいい天気ですね
        """.trimIndent()

        val cues = SubtitleParser.parseVtt(vtt)
        assertEquals(2, cues.size)
        assertEquals(1.0, cues[0].startSeconds, 0.001)
        assertEquals(3.0, cues[0].endSeconds, 0.001)
        assertEquals("こんにちは", cues[0].text)
        assertEquals(5.0, cues[1].startSeconds, 0.001)
        assertEquals(8.5, cues[1].endSeconds, 0.001)
    }

    @Test
    fun `parse VTT with hours`() {
        val vtt = """
            WEBVTT

            01:30:00.000 --> 01:30:05.000
            Long track cue
        """.trimIndent()

        val cues = SubtitleParser.parseVtt(vtt)
        assertEquals(1, cues.size)
        assertEquals(5400.0, cues[0].startSeconds, 0.001)
    }

    @Test
    fun `parse VTT strips HTML tags`() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:03.000
            <b>Bold</b> and <i>italic</i>
        """.trimIndent()

        val cues = SubtitleParser.parseVtt(vtt)
        assertEquals(1, cues.size)
        assertEquals("Bold and italic", cues[0].text)
    }

    @Test
    fun `parse VTT with BOM`() {
        val vtt = "\uFEFFWEBVTT\n\n00:01.000 --> 00:03.000\nTest"
        val cues = SubtitleParser.parseVtt(vtt)
        assertEquals(1, cues.size)
    }

    @Test
    fun `parse SRT format`() {
        val srt = """
            1
            00:00:01,000 --> 00:00:03,000
            First subtitle

            2
            00:00:05,500 --> 00:00:08,000
            Second subtitle
        """.trimIndent()

        val cues = SubtitleParser.parseSrt(srt)
        assertEquals(2, cues.size)
        assertEquals(1.0, cues[0].startSeconds, 0.001)
        assertEquals("First subtitle", cues[0].text)
        assertEquals(5.5, cues[1].startSeconds, 0.001)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `reject invalid VTT header`() {
        SubtitleParser.parseVtt("NOT A WEBVTT FILE\n\n00:01.000 --> 00:03.000\nTest")
    }

    @Test
    fun `skip empty cues`() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:03.000
            

            00:00:05.000 --> 00:00:08.000
            Actual content
        """.trimIndent()

        val cues = SubtitleParser.parseVtt(vtt)
        assertEquals(1, cues.size)
        assertEquals("Actual content", cues[0].text)
    }

    @Test
    fun `findActiveCue returns correct index`() {
        val cues = listOf(
            Cue(1.0, 3.0, "first"),
            Cue(5.0, 8.0, "second"),
            Cue(10.0, 15.0, "third"),
        )

        assertEquals(-1, SubtitleParser.findActiveCue(cues, 0.5))
        assertEquals(0, SubtitleParser.findActiveCue(cues, 2.0))
        assertEquals(-1, SubtitleParser.findActiveCue(cues, 4.0))
        assertEquals(1, SubtitleParser.findActiveCue(cues, 6.0))
        assertEquals(2, SubtitleParser.findActiveCue(cues, 12.0))
        assertEquals(-1, SubtitleParser.findActiveCue(cues, 20.0))
    }

    @Test
    fun `decode HTML entities`() {
        val vtt = """
            WEBVTT

            00:00:01.000 --> 00:00:03.000
            A &amp; B &lt;C&gt;
        """.trimIndent()

        val cues = SubtitleParser.parseVtt(vtt)
        assertEquals("A & B <C>", cues[0].text)
    }
}
