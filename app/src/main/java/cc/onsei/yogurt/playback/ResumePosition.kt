package cc.onsei.yogurt.playback

import cc.onsei.yogurt.data.model.Track

// Older versions saved the end timestamp on completion. Only adjust remembered positions,
// so an explicit seek into the final second still plays the requested audio.
internal val Track.resumePositionMs: Long
    get() {
        val duration = durationMs
        if (duration != null && duration > 0L && lastPositionMs >= duration - 1_000L) return 0L
        return lastPositionMs.coerceAtLeast(0L)
    }
