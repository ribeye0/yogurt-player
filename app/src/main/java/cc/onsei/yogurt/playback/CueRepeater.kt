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
    private var start = 0L
    private var end = 0L

    fun bind(next: ExoPlayer?) {
        clear()
        player?.removeListener(this)
        player = next
        next?.addListener(this)
    }

    fun repeat(trackId: Long, line: Cue) {
        val exo = player ?: return
        if (exo.currentMediaItem?.mediaId != trackId.toString()) return
        val from = (line.startSeconds * 1000).roundToLong().coerceAtLeast(0)
        val until = (line.endSeconds * 1000).roundToLong().coerceAtMost(exo.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
        if (until - from < 2) return
        clear()
        start = from
        end = until
        mediaId = trackId.toString()
        active.value = line
        exo.seekTo(from)
        val token = exo.createMessage { _, payload ->
            if (payload === message && exo.currentMediaItem?.mediaId == mediaId) exo.seekTo(start)
        }
        message = token
        token.setPayload(token).setLooper(exo.applicationLooper).setPosition(until - 1).setDeleteAfterDelivery(false).send()
        exo.play()
    }

    fun clear() {
        message?.cancel()
        message = null
        active.value = null
        mediaId = null
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (message != null && (newPosition.mediaItem?.mediaId != mediaId ||
                (reason == Player.DISCONTINUITY_REASON_SEEK && newPosition.positionMs !in start until end))) clear()
    }
}
