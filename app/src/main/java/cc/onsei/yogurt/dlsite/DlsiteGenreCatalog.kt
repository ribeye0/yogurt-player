package cc.onsei.yogurt.dlsite

import org.json.JSONArray

internal data class DlsiteGenre(
    val id: Int,
    val japanese: String?,
    val traditionalChinese: String?,
    val simplifiedChinese: String?,
    val english: String?,
    val aliases: List<String>,
) {
    val names = listOfNotNull(japanese, traditionalChinese, simplifiedChinese, english)

    val searchNames = (names + aliases).distinct()

    fun label(locale: String): String? = when (locale) {
        "ja_JP" -> japanese
        "zh_TW" -> traditionalChinese
        "zh_CN" -> simplifiedChinese
        else -> english
    }
}

internal class DlsiteGenreCatalog private constructor(genres: List<DlsiteGenre>) {
    private val byId = genres.associateBy { it.id }
    operator fun get(id: Int): DlsiteGenre? = byId[id]

    companion object {
        fun parse(text: String): DlsiteGenreCatalog {
            val rows = JSONArray(text)
            val genres = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val aliases = row.optJSONArray("aliases")
                DlsiteGenre(row.getInt("id"), row.optString("ja").ifEmpty { null }, row.optString("zhTw").ifEmpty { null },
                    row.optString("zhCn").ifEmpty { null }, row.optString("en").ifEmpty { null },
                    if (aliases == null) emptyList() else List(aliases.length(), aliases::getString))
            }
            require(genres.all { it.id > 0 && it.names.isNotEmpty() && it.names.none(String::isBlank) } &&
                genres.distinctBy { it.id }.size == genres.size) { "Invalid bundled DLsite genre catalog" }
            // A historical alias can become another genre's current label (e.g. NTR).
            val currentNames = genres.flatMap { it.names }.mapTo(mutableSetOf()) { it.lowercase() }
            return DlsiteGenreCatalog(genres.map { genre ->
                genre.copy(aliases = genre.aliases.filter { it.lowercase() !in currentNames })
            })
        }
    }
}
