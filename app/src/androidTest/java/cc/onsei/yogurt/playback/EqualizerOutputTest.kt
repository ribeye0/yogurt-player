package cc.onsei.yogurt.playback

import android.media.audiofx.Equalizer
import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class EqualizerOutputTest {
    // A quiet stereo PCM fixture with a reference tone on the left and a 1 kHz tone on the right.
    private fun writeTones(file: File) {
        val rate = 48000
        val pcm = ByteBuffer.allocate(44 + rate * 4).order(ByteOrder.LITTLE_ENDIAN)
        pcm.put("RIFF".toByteArray()).putInt(pcm.capacity() - 8).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4)
            .putShort(16).put("data".toByteArray()).putInt(rate * 4)
        for (i in 0 until rate) {
            pcm.putShort((800 * sin(2 * PI * 100 * i / rate)).toInt().toShort())
            pcm.putShort((800 * sin(2 * PI * 1000 * i / rate)).toInt().toShort())
        }
        file.writeBytes(pcm.array())
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test fun appliesAndBypassesEffectOnARealPlaybackSession() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val file = File.createTempFile("equalizer-", ".wav", context.cacheDir)
        val dwell = InstrumentationRegistry.getArguments().getString("eqDwellMs")?.toLong() ?: 250L
        var output: EqOutput = EqOutput.Waiting
        val engine = SessionEqualizer { output = it }
        var reader: Equalizer? = null
        var player: ExoPlayer? = null
        try {
            writeTones(file)
            withContext(Dispatchers.Main) {
                val audio = ExoPlayer.Builder(context).build()
                player = audio
                audio.repeatMode = Player.REPEAT_MODE_ONE
                audio.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                audio.prepare()
                audio.play()
                withTimeout(15000) { while (!audio.isPlaying || audio.audioSessionId <= 0) delay(50) }
                val id = audio.audioSessionId
                delay(dwell)
                engine.update(id, EqSettings(enabled = true))
                val bands = (output as? EqOutput.Active)?.bands
                assertNotNull("Platform equalizer unavailable for session $id", bands)
                val hz = bands!!.hz.minBy { abs(it - 1000) }
                reader = Equalizer(-1, id)
                val cut = (-900).coerceIn(bands.min, bands.max)
                val custom = bands.hz.associateWith { if (it == hz) cut else 0 }
                engine.update(id, EqSettings(true, EqPreset.CUSTOM, custom))
                assertEquals(cut, reader!!.getBandLevel(bands.hz.indexOf(hz).toShort()).toInt())
                assertTrue(reader!!.enabled)
                Log.i("YogurtEqTest", "Bands ${bands.hz} Hz, ${bands.min}..${bands.max} mB, cut $hz Hz to $cut mB")
                delay(dwell)
                engine.update(id, EqSettings())
                assertFalse(reader!!.enabled)
                assertEquals(EqOutput.Waiting, output)
                delay(dwell)

                // Simulate an invalidated session, then recover the desired curve.
                val desired = EqSettings(true, EqPreset.CUSTOM, custom)
                engine.update(0, desired)
                assertEquals(EqOutput.Waiting, output)
                engine.update(id, desired)
                engine.outputChanged()
                assertTrue(reader!!.enabled)
                assertEquals(cut, reader!!.getBandLevel(bands.hz.indexOf(hz).toShort()).toInt())
                val competingEffect = Equalizer(1, id)
                try {
                    withTimeout(5000) { while (output != EqOutput.Unavailable) delay(20) }
                    assertTrue(audio.isPlaying)
                } finally {
                    competingEffect.release()
                }
                withTimeout(5000) { while (output !is EqOutput.Active) delay(20) }
                assertEquals(cut, reader!!.getBandLevel(bands.hz.indexOf(hz).toShort()).toInt())
            }
        } finally {
            withContext(Dispatchers.Main) {
                engine.release()
                reader?.release()
                player?.release()
            }
            file.delete()
        }
        Unit
    }
}
