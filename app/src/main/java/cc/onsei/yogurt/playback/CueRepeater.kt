package cc.onsei.yogurt.playback

import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import cc.onsei.yogurt.subtitle.Cue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.roundToLong

/** Owned by the playback service. A position message follows pause, buffering and playback speed. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class CueRepeater : Player.Listener {
    private var player: ExoPlayer? = null
    private var message: PlayerMessage? = null
    private val active = MutableStateFlow<Cue?>(null)
    val cue = active.asStateFlow()
    private var mediaId: String? = null
    private data class ReturnPoint(val position: Long, val playing: Boolean)
    private var returnPoint: ReturnPoint? = null
    private val audition = MutableStateFlow(false)
    val previewing = audition.asStateFlow()
    private var start = 0L
    private var end = 0L

    fun bind(next: ExoPlayer?) {
        clear()
        player?.removeListener(this)
        player = next
        next?.addListener(this)
    }

    fun repeat(trackId: Long, line: Cue) = playRange(trackId, line, preview = false, loop = true)

    fun preview(trackId: Long, line: Cue, loop: Boolean) = playRange(trackId, line, preview = true, loop = loop)

    fun stopPreview() {
        val exo = player ?: return
        val point = returnPoint ?: return
        val sameItem = exo.currentMediaItem?.mediaId == mediaId
        clear()
        if (sameItem) {
            exo.seekTo(point.position)
            exo.playWhenReady = point.playing
        }
    }

    private fun playRange(trackId: Long, line: Cue, preview: Boolean, loop: Boolean) {
        val exo = player ?: return
        if (exo.currentMediaItem?.mediaId != trackId.toString()) return
        val from = (line.startSeconds * 1000).roundToLong().coerceAtLeast(0)
        val until = (line.endSeconds * 1000).roundToLong().coerceAtMost(exo.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (until - from < 2) return
        clear()
        start = from
        end = until
        mediaId = trackId.toString()
        if (preview) {
            returnPoint = ReturnPoint(exo.currentPosition, exo.playWhenReady)
            audition.value = true
        } else active.value = line
        exo.seekTo(from)
        val token = exo.createMessage { _, payload ->
            if (payload === message && exo.currentMediaItem?.mediaId == mediaId) {
                if (loop) exo.seekTo(start) else stopPreview()
            }
        }
        message = token
        token.setPayload(token).setLooper(exo.applicationLooper).setPosition(until - 1).setDeleteAfterDelivery(false).send()
        exo.play()
    }

    fun clear() {
        message?.cancel()
        message = null
        returnPoint = null
        audition.value = false
        active.value = null
        mediaId = null
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (message != null && (newPosition.mediaItem?.mediaId != mediaId ||
                (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.positionMs !in start until end))) clear()
    }
}
