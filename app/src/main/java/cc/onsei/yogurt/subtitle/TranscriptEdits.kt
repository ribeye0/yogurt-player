package cc.onsei.yogurt.subtitle

internal const val MAX_CUE_CHARS = 8192
internal const val MAX_EDIT_CHARS = 2_000_000

internal fun cleanCaption(text: String) = text.lineSequence().filterNot { it.isBlank() }.joinToString("\n").trim()

/** A change addresses a row in a particular snapshot, never a text or timestamp alone. */
internal fun List<Cue>.revised(changes: Map<Int, String>): List<Cue> {
    require(changes.isNotEmpty() && changes.keys.all { it in indices })
    var total = 0L
    return mapIndexed { index, cue ->
        val input = changes[index] ?: return@mapIndexed cue
        val next = cleanCaption(input)
        val original = cue.originalText ?: cue.text
        total += next.length
        require(next.isNotBlank() && (next.length <= MAX_CUE_CHARS || next == original) && total <= MAX_EDIT_CHARS)
        cue.copy(text = next, originalText = original.takeUnless { it == next })
    }
}

internal data class Replacement(val index: Int, val occurrences: Int, val first: String, val all: String)

/** Literal matches within each cue. Bound expansion before allocating the replacement strings. */
internal fun previewReplacements(
    cues: List<Cue>, find: String, replacement: String, matchCase: Boolean,
): List<Replacement>? {
    if (find.isEmpty()) return emptyList()
    var budget = MAX_EDIT_CHARS.toLong()
    val results = mutableListOf<Replacement>()
    for ((index, cue) in cues.withIndex()) {
        val text = cue.text
        val start = text.indexOf(find, ignoreCase = !matchCase)
        if (start < 0) continue
        var firstChange = -1
        var count = 0
        var offset = start
        while (offset >= 0) {
            if (firstChange < 0 && (find.length != replacement.length || !text.startsWith(replacement, offset))) {
                firstChange = offset
            }
            count++
            offset = text.indexOf(find, offset + find.length, ignoreCase = !matchCase)
        }
        val allLength = text.length + count.toLong() * (replacement.length - find.length)
        budget -= allLength + text.length + replacement.length - find.length
        if (budget < 0 || allLength > MAX_CUE_CHARS || text.length > MAX_CUE_CHARS) return null
        val first = if (firstChange < 0) text else text.replaceRange(firstChange, firstChange + find.length, replacement)
        val all = if (count == 1) first else text.replace(find, replacement, ignoreCase = !matchCase)
        results.add(Replacement(index, count, cleanCaption(first), cleanCaption(all)))
    }
    return results
}
