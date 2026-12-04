package cc.onsei.yogurt.translation

import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.sqrt

class AudioSliceTest {
    /** Compare the seeked decoder against the complete decode, including their absolute time origin. */
    @Test fun compressedSliceMatchesFullTrackClock() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val path = InstrumentationRegistry.getArguments().getString("seekFixture")
        assumeTrue(path != null)
        val uri = Uri.fromFile(File(requireNotNull(path)))
        val pcm = File.createTempFile("subtitle-reference-", ".pcm", app.cacheDir)
        try {
            decodeTrack(app, uri, pcm)
            RandomAccessFile(pcm, "r").use { reader ->
                val middle = (reader.length() / 640).toInt()
                val range = Window(middle - 300, middle + 300)
                val actual = requireNotNull(readAudioSlice(app, uri, range))
                assertTrue(abs(actual.start - range.start) <= 1)
                assertTrue(abs(actual.end - range.end) <= 1)
                val common = Window(range.start + 10, range.end - 10)
                fun envelope(values: ShortArray) = DoubleArray(values.size / 160) { frame ->
                    var energy = 0.0
                    for (i in frame * 160 until (frame + 1) * 160) energy += values[i].toDouble() * values[i]
                    sqrt(energy / 160)
                }
                val ref = envelope(reader.samples(common.start, common.end))
                val got = envelope(actual.samples(common))
                val mean = ref.average()
                val energy = ref.sumOf { (it - mean) * (it - mean) }
                val error = ref.indices.sumOf { (ref[it] - got[it]) * (ref[it] - got[it]) }
                assertTrue("Seeked and full decode disagree at the same timestamp: error ratio ${error / energy}", error / energy < 0.2)
                val tail = requireNotNull(readAudioSlice(app, uri, Window(middle * 2 - 50, middle * 2 + 200)))
                assertTrue(tail.atEnd)
                assertTrue(abs(tail.end - middle * 2) <= 6)
            }
        } finally {
            pcm.delete()
        }
    }
}
