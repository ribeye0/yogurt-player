package cc.onsei.yogurt.dlsite

import java.net.URI

/**
 * Validates and normalizes DLsite work IDs.
 *
 * Work IDs follow the pattern: (RJ|BJ|VJ) followed by 1-10 digits.
 * - RJ: Voice/Audio works (the primary use case for Yogurt)
 * - BJ: Books/Comics
 * - VJ: Video games
 */
object WorkIdParser {

    private val ID_PATTERN = Regex("^(RJ|BJ|VJ)\\d{1,10}$", RegexOption.IGNORE_CASE)

    /**
     * Validate and normalize a work ID string.
     * Returns the uppercase ID or null if invalid.
     */
    fun parse(value: String): String? {
        val id = value.uppercase()
        return if (ID_PATTERN.matches(id)) id else null
    }

    /**
     * Extract a work ID from any string (URL, path, title, query).
     * Matches standard DLsite product codes: RJ (audio), BJ (books), VJ (games).
     */
    fun findWorkId(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val match = Regex("""\b(RJ|BJ|VJ)\d{6,8}\b""", RegexOption.IGNORE_CASE).find(text)
            ?: Regex("""(RJ|BJ|VJ)\d{1,10}""", RegexOption.IGNORE_CASE).find(text)
        return match?.value?.uppercase()
    }

    /**
     * Extract a work ID from a DLsite Play URL.
     *
     * Recognized patterns:
     * - https://play.dlsite.com/work/RJ01760323
     * - https://play.dlsite.com/admin/dllibrary/work/RJ01760323
     * - https://play.dlsite.com/#/work/RJ01760323
     *
     * Following DLDR's route_work_id logic.
     */
    fun fromPlayUrl(url: String): String? {
        val uri = try { URI.create(url) } catch (_: Exception) { return null }

        if (uri.scheme != "https") return null
        if (uri.host != "play.dlsite.com") return null
        if (uri.port != -1 && uri.port != 443) return null

        // Try direct work ID regex in URL first (covers hash routes, subpaths, queries)
        findWorkId(url)?.let { return it }

        val path = uri.path ?: return null
        val segments = path.trim('/').split('/').filter { it.isNotEmpty() }.toMutableList()

        // Strip optional admin/dllibrary prefix
        if (segments.firstOrNull() == "admin") segments.removeAt(0)
        if (segments.firstOrNull() == "dllibrary") segments.removeAt(0)

        if (segments.firstOrNull() != "work") return null
        val id = segments.getOrNull(1) ?: return null

        return parse(id)
    }
}
