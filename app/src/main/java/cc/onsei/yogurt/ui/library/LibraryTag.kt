package cc.onsei.yogurt.ui.library

import cc.onsei.yogurt.data.model.GenreLabel
import cc.onsei.yogurt.dlsite.DlsiteGenre
import cc.onsei.yogurt.dlsite.DlsiteGenreCatalog

internal data class LibraryTag(
    val name: String,
    val id: Int? = null,
    private val bundled: DlsiteGenre? = null,
    private val observed: Map<String, String> = emptyMap(),
) {
    val searchNames = (bundled?.searchNames.orEmpty() + observed.values + name).distinct()
    fun asFilter() = if (id == null) WorkFilter(SearchField.Tag, name) else WorkFilter(SearchField.Genre, id.toString())
    fun matches(value: String) = searchNames.any { it.equals(value, ignoreCase = true) }
    fun label(locale: String) = observed[locale] ?: bundled?.label(locale) ?: observed["ja_JP"] ?: bundled?.japanese ?: name

    companion object {
        fun official(id: Int, name: String, labels: List<GenreLabel>, catalog: DlsiteGenreCatalog) =
            LibraryTag(name, id, catalog[id], labels.associate { it.locale to it.name })
    }
}
