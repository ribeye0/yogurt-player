package cc.onsei.yogurt.ui.library

import cc.onsei.yogurt.data.model.Work

internal enum class SearchField { Genre, Tag, Va, Circle, Translator }

internal data class WorkFilter(val field: SearchField, val value: String, val excluded: Boolean = false) {
    val genreId = if (field == SearchField.Genre) value.toIntOrNull()?.takeIf { it > 0 } else null

    fun sameCategory(other: WorkFilter) = field == other.field && value.equals(other.value, ignoreCase = true)

    fun displayToken(metadata: Collection<WorkCardMetadata>, locale: String): String {
        val tags = metadata.asSequence().flatMap { it.tags.asSequence() }
        if (field == SearchField.Genre) {
            val tag = tags.firstOrNull { genreId != null && it.id == genreId }
            val name = tag?.label(locale)
            val label = when {
                name == null -> "#$value"
                tags.any { it.id != genreId && it.label(locale) == name } -> "$name (#$value)"
                else -> name
            }
            return copy(field = SearchField.Tag, value = label).token().removeSurrounding("\$")
        }
        // A literal personal tag or two genres can share the same search term.
        val label = if (field == SearchField.Tag) tags.filter { it.matches(value) }
            .map { it.label(locale) }.distinct().take(2).singleOrNull() else null
        return copy(value = label ?: value).token().removeSurrounding("\$")
    }

    fun token(): String {
        val escaped = value.replace("\\", "\\\\").replace("\$", "\\\$")
        val prefix = if (excluded) "-" else ""
        return "\$$prefix${field.name.lowercase()}:$escaped\$"
    }
}

internal class LibrarySearch private constructor(
    private val words: List<String>,
    val filters: List<WorkFilter>,
) {
    fun matches(work: Work, metadata: WorkCardMetadata?, extraText: String? = null): Boolean {
        val voices = metadata?.voices.orEmpty()
        val translators = metadata?.translators.orEmpty()
        val tags = metadata?.tags.orEmpty()
        return filters.all { filter ->
            val found = when (filter.field) {
                SearchField.Genre -> filter.genreId?.let { id -> tags.any { it.id == id } } == true
                SearchField.Tag -> tags.any { it.matches(filter.value) }
                SearchField.Va -> voices.any { it.equals(filter.value, true) }
                SearchField.Translator -> translators.any { it.equals(filter.value, true) }
                SearchField.Circle -> filter.value.equals(work.circleName, true)
            }
            found != filter.excluded
        } && words.all { word ->
            work.title.contains(word, true) || work.dlsiteTitle?.contains(word, true) == true ||
                work.circleName?.contains(word, true) == true || work.dlsiteWorkId?.contains(word, true) == true ||
                work.id.contains(word, true) || work.localPath?.contains(word, true) == true ||
                extraText?.contains(word, true) == true ||
                translators.any { it.contains(word, true) } ||
                voices.any { it.contains(word, true) } || tags.any { tag -> tag.searchNames.any { it.contains(word, true) } }
        }
    }

    companion object {
        private val pattern = Regex("""\$(-?)(genre|tag|va|circle|translator)\s*:((?:[^$\\]++|\\.)++)\$""", RegexOption.IGNORE_CASE)
        private val escaped = Regex("""\\([\\$])""")
        private val whitespace = Regex("""\s+""")

        private fun MatchResult.filter(): WorkFilter? {
            val value = escaped.replace(groupValues[3]) { it.groupValues[1] }.trim()
            if (value.isEmpty()) return null
            val field = SearchField.entries.first { it.name.equals(groupValues[2], true) }
            val canonical = if (field == SearchField.Genre) value.toIntOrNull()?.takeIf { it > 0 }?.toString() ?: value else value
            return WorkFilter(field, canonical, excluded = groupValues[1] == "-")
        }

        fun parse(input: String): LibrarySearch {
            val filters = mutableListOf<WorkFilter>()
            val rest = pattern.replace(input) { match ->
                val filter = match.filter() ?: return@replace match.value
                if (filters.none { it.excluded == filter.excluded && it.sameCategory(filter) }) filters.add(filter)
                " "
            }
            return LibrarySearch(rest.trim().split(whitespace).filter(String::isNotEmpty), filters)
        }

        fun remove(input: String, filter: WorkFilter): String = pattern.replace(input) { match ->
            val other = match.filter()
            if (other != null && other.excluded == filter.excluded && other.sameCategory(filter)) " " else match.value
        }.trim()

        fun toggle(input: String, filter: WorkFilter): String {
            val opposite = filter.copy(excluded = !filter.excluded)
            if (parse(input).filters.any { it.sameCategory(opposite) && it.excluded == opposite.excluded }) {
                return remove(input, filter)
            }
            var replaced = false
            return pattern.replace(input) { match ->
                val other = match.filter()
                when {
                    other == null || !other.sameCategory(filter) || other.excluded != filter.excluded -> match.value
                    replaced -> ""
                    else -> {
                        replaced = true
                        opposite.token()
                    }
                }
            }.trim()
        }

        fun include(input: String, field: SearchField, name: String, clickedGenre: LibraryTag? = null): String {
            val filter = WorkFilter(field, name)
            var remaining = remove(input, filter.copy(excluded = true))
            if (clickedGenre != null) {
                for (other in parse(remaining).filters) {
                    if (other.field == SearchField.Tag && clickedGenre.matches(other.value)) remaining = remove(remaining, other)
                }
            }
            if (parse(remaining).filters.any(filter::sameCategory)) return remaining
            return listOf(remaining, filter.token()).filter(String::isNotEmpty).joinToString(" ")
        }
    }
}
