package cc.onsei.yogurt.translation

import cc.onsei.yogurt.subtitle.Cue

/** Times are in 10 ms frames, shared by FireRedVAD and whisper.cpp. */
internal data class Window(val start: Int, val end: Int)

internal fun speechIntervals(frames: ByteArray, duration: Int): List<Window> {
    val speech = mutableListOf<Window>()
    var first = -1
    var last = -1
    fun finishSpeech() {
        if (first >= 0 && last - first >= 9) {
            speech += Window((first - 15).coerceAtLeast(0), (last + 16).coerceAtMost(duration))
        }
        first = -1
    }
    frames.forEachIndexed { index, decision ->
        if (decision.toInt() != 0) {
            if (first < 0) first = index
            last = index
        } else if (first >= 0 && index - last >= 35) finishSpeech()
    }
    finishSpeech()

    return speech
}

internal fun speechWindows(frames: ByteArray, duration: Int) = groupSpeech(speechIntervals(frames, duration))

private fun groupSpeech(speech: List<Window>): List<Window> {
    val windows = mutableListOf<Window>()
    for (interval in speech) {
        var start = interval.start
        val previous = windows.lastOrNull()
        if (previous != null && start - previous.end <= 400 && interval.end - previous.start <= 2800) {
            windows[windows.lastIndex] = Window(previous.start, interval.end)
            continue
        }
        while (interval.end - start > 2800) {
            windows += Window(start, start + 2800)
            start += 2800
        }
        if (start < interval.end) windows += Window(start, interval.end)
    }
    return windows
}

/** Drop uncertain edges of a seeked VAD block. Already available complete utterances can
 * share one Whisper pass so their captions are ready as playback advances. */
internal fun firstNearbyWindow(flags: ByteArray, start: Int, position: Int, atEnd: Boolean): Window? {
    val speech = speechIntervals(flags, flags.size)
    val relevant = speech.dropWhile { start + it.end <= position }
    val first = relevant.firstOrNull() ?: return null
    // For speech longer than Whisper's 28 s limit, keep up to a second of onset
    // context near the playhead, even if there are brief gaps inside the utterance.
    if (first.end - first.start >= 2800) {
        val local = (position - start - 100).coerceIn(first.start, first.end - 2800)
        return Window(start + local, start + local + 2800)
    }
    if (start > 0 && first.start < 35) return null
    val confirmed = relevant.takeWhile { atEnd || it.end + 35 <= flags.size }
    val group = groupSpeech(confirmed).firstOrNull() ?: return null
    return Window(start + group.start, start + group.end)
}

/** Keep existing timestamps; split the full scan's groups around any earlier priority results. */
internal fun includeCompleted(plan: List<Window>, completed: Set<Window>): List<Window> {
    if (completed.isEmpty() || plan.toHashSet().containsAll(completed)) return plan
    val done = completed.sortedBy { it.start }
    val remaining = mutableListOf<Window>()
    var index = 0
    for (window in plan) {
        var start = window.start
        while (index < done.size && done[index].end <= start) index++
        var i = index
        while (i < done.size && done[i].start < window.end) {
            if (done[i].start > start) remaining += Window(start, done[i].start)
            start = maxOf(start, done[i++].end)
        }
        if (start < window.end) remaining += Window(start, window.end)
    }
    return (remaining + done).sortedBy { it.start }
}

internal fun nextWindow(pending: List<Window>, position: Int): Window? =
    pending.firstOrNull { it.end > position } ?: pending.firstOrNull()

internal fun translatedCues(window: Window, utf8: ByteArray): List<Cue> =
    utf8.decodeToString().lineSequence().filter { it.isNotEmpty() }.mapNotNull { line ->
        val parts = line.split('\t', limit = 3)
        require(parts.size == 3)
        val length = window.end - window.start
        val start = window.start + parts[0].toInt().coerceIn(0, length)
        val end = window.start + parts[1].toInt().coerceIn(0, length)
        val text = parts[2].trim()
        if (end <= start || text.isEmpty()) null else Cue(start / 100.0, end / 100.0, text)
    }.toList()

/** Half-open interval on the original playback timeline. */
data class SubtitleSpan(val startMs: Long, val endMs: Long)

internal fun readySpans(plan: List<Window>?, completed: Set<Window>, durationMs: Long): List<SubtitleSpan> {
    // Older partial caches only record translated windows. Gaps might still contain speech.
    if (plan == null) return completed.sortedBy { it.start }.map { SubtitleSpan(it.start * 10L, it.end * 10L) }
    val spans = mutableListOf<SubtitleSpan>()
    var start = 0L
    for (window in plan) {
        if (window in completed) continue
        val missingStart = (window.start * 10L).coerceAtMost(durationMs)
        if (start < missingStart) spans += SubtitleSpan(start, missingStart)
        start = maxOf(start, window.end * 10L)
    }
    if (start < durationMs) spans += SubtitleSpan(start, durationMs)
    return spans
}
