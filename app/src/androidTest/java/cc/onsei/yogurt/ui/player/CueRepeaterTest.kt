package cc.onsei.yogurt.ui.player

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.playback.CueRepeater
import cc.onsei.yogurt.subtitle.Cue
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CueRepeaterTest {
    @Test fun repeatsAudioAndRestoresNormalPlaybackOnSeek() = runBlocking {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        val audio = File.createTempFile("repeat-test", ".mp3", ctx.cacheDir)
        inst.context.assets.open("audio/cut-vbr.mp3").use { src -> audio.outputStream().use(src::copyTo) }
        try {
            withContext(Dispatchers.Main) {
                val player = ExoPlayer.Builder(ctx).build()
                val repeat = CueRepeater()
                try {
                    player.volume = 0f
                    repeat.bind(player)
                    player.setMediaItem(MediaItem.Builder().setMediaId("1").setUri(Uri.fromFile(audio)).build())
                    player.prepare()
                    withTimeout(10000) { while (player.playbackState != Player.STATE_READY) delay(20) }
                    val cue = Cue(.1, .6, "Line")
                    player.seekTo(900)
                    repeat.preview(1, cue, loop = false)
                    assertTrue(repeat.previewing.value)
                    withTimeout(5000) { while (repeat.previewing.value) delay(20) }
                    assertFalse(player.playWhenReady)
                    assertEquals(900L, player.currentPosition)
                    repeat.preview(1, cue, loop = true)
                    delay(1200)
                    assertTrue(repeat.previewing.value)
                    assertTrue(player.currentPosition < 800)
                    repeat.stopPreview()
                    assertFalse(player.playWhenReady)
                    assertEquals(900L, player.currentPosition)
                    repeat.repeat(1, cue)
                    var wraps = 0
                    var previous = 0L
                    withTimeout(6000) {
                        while (wraps < 2) {
                            delay(30)
                            val pos = player.currentPosition
                            if (previous - pos > 200) wraps++
                            previous = pos
                        }
                    }
                    assertEquals(cue, repeat.cue.value)
                    player.seekTo(800)
                    assertNull(repeat.cue.value)
                    withTimeout(3000) { while (player.currentPosition < 1000) delay(20) }
                    val endMs = player.duration
                    player.addMediaItem(MediaItem.Builder().setMediaId("2").setUri(Uri.fromFile(audio)).build())
                    val last = Cue((endMs - 550) / 1000.0, endMs / 1000.0, "Last line")
                    repeat.repeat(1, last)
                    wraps = 0
                    previous = player.currentPosition
                    withTimeout(5000) {
                        while (wraps < 2) {
                            delay(30)
                            assertEquals(0, player.currentMediaItemIndex)
                            val pos = player.currentPosition
                            if (previous - pos > 200) wraps++
                            previous = pos
                        }
                    }
                    player.seekToNextMediaItem()
                    assertNull(repeat.cue.value)
                } finally { repeat.bind(null); player.release() }
            }
        } finally { audio.delete() }
        Unit
    }
}
