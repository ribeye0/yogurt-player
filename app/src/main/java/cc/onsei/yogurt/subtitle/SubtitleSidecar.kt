package cc.onsei.yogurt.subtitle

internal val subtitleExtensions = setOf("vtt", "srt", "lrc")

/** Prefer an explicitly Chinese sidecar, then DLDR's audio.ext.vtt, then audio.vtt. */
internal fun <T> matchingSidecar(audioName: String, files: List<T>, name: (T) -> String?): T? {
    val audio = audioName.lowercase()
    val base = audio.substringBeforeLast('.')
    var best: T? = null
    var bestRank = Int.MAX_VALUE
    for (file in files) {
        val filename = name(file)?.lowercase() ?: continue
        if (filename.endsWith(".yogurt.zh.vtt") || filename.endsWith(".yogurt.ja.vtt")) continue
        val stem = filename.substringBeforeLast('.')
        val rank = when {
            stem == audio -> 1
            stem == base -> 2
            stem.startsWith("$audio.") || stem.startsWith("$base.") -> {
                val tag = stem.removePrefix("$audio.").removePrefix("$base.")
                if (tag == "zh" || tag.startsWith("zh-") || tag.startsWith("zh_")) 0 else 3
            }
            else -> continue
        }
        // Preserve the existing sidecar choice when an equally specific LRC is added.
        val priority = rank * 2 + if (filename.endsWith(".lrc")) 1 else 0
        if (priority < bestRank) {
            bestRank = priority
            best = file
        }
    }
    return best
}
