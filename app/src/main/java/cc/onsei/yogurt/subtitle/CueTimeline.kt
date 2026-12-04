package cc.onsei.yogurt.subtitle

/** Index intervals ordered by start time. Each branch records when its last active cue ends. */
internal class CueTimeline(val cues: List<Cue>) : AbstractList<Cue>(), RandomAccess {
    override val size: Int get() = cues.size
    override fun get(index: Int): Cue = cues[index]

    private val leaves = Integer.highestOneBit((cues.size - 1).coerceAtLeast(1)) * 2
    private val ends = DoubleArray(leaves * 2) { Double.NEGATIVE_INFINITY }

    init {
        cues.forEachIndexed { i, cue -> ends[leaves + i] = cue.endSeconds }
        for (i in leaves - 1 downTo 1) ends[i] = maxOf(ends[2 * i], ends[2 * i + 1])
    }

    fun activeAt(seconds: Double): Int = if (seconds.isNaN()) -1 else latest(1, 0, leaves, seconds)

    private fun latest(node: Int, start: Int, end: Int, time: Double): Int {
        if (start >= cues.size || cues[start].startSeconds > time || ends[node] <= time) return -1
        if (end - start == 1) return start
        val middle = (start + end) ushr 1
        val later = latest(node * 2 + 1, middle, end, time)
        return if (later >= 0) later else latest(node * 2, start, middle, time)
    }
}
