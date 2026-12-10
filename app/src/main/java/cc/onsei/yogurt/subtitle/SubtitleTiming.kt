package cc.onsei.yogurt.subtitle

internal fun List<Cue>.withTimingOffset(offsetMs: Int): List<Cue> {
    if (offsetMs == 0) return this
    val seconds = offsetMs / 1000.0
    return mapNotNull { cue ->
        val end = cue.endSeconds + seconds
        if (end <= 0) null else cue.copy(startSeconds = (cue.startSeconds + seconds).coerceAtLeast(0.0), endSeconds = end)
    }
}
