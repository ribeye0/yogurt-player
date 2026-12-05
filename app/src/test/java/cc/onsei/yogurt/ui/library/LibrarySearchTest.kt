package cc.onsei.yogurt.ui.library

import cc.onsei.yogurt.data.model.Work
import org.junit.Assert.*
import org.junit.Test

class LibrarySearchTest {
    private val work = Work("RJ123456", "Rainy night", circleName = "Blue Studio")
    private val cast = listOf("みもりあいの")

    @Test fun compoundSearch() {
        val query = LibrarySearch.parse("\$va:みもりあいの\$ \$tag:男性受\$ \$-tag: ASMR\$")
        fun matches(voices: List<String>, vararg tags: String) = query.matches(work, WorkCardMetadata(voices, tags.map(::LibraryTag)))
        assertTrue(matches(cast, "男性受", "学校"))
        assertFalse(matches(cast, "男性受", "asmr"))
        assertFalse(matches(cast, "男性受け"))
        assertFalse(matches(emptyList(), "男性受"))
        assertTrue(LibrarySearch.parse("\$-tag:ASMR\$").matches(work, null))
        assertFalse(query.matches(work, null))
    }

    @Test fun translatorMatchesAWholeCreditAndCombinesWithOtherFields() {
        val metadata = WorkCardMetadata(cast, listOf("Rain").map(::LibraryTag), listOf("Book387", "A $ B"))
        val query = LibrarySearch.parse("night \$TRANSLATOR: book387\$ \$va:みもりあいの\$ \$tag:Rain\$ \$-tag:ASMR\$")
        assertTrue(query.matches(work, metadata))
        assertFalse(query.matches(work, metadata.copy(tags = listOf("Rain", "ASMR").map(::LibraryTag))))
        assertFalse(query.matches(work, metadata.copy(translators = listOf("book3870"), voices = cast + "book387")))
        assertFalse(LibrarySearch.parse("\$-translator:book387\$").matches(work, metadata))
        assertTrue(LibrarySearch.parse("\$-translator:book387\$").matches(work, null))
        assertTrue(LibrarySearch.parse("BOOK38").matches(work, metadata))
        assertTrue(LibrarySearch.parse(WorkFilter(SearchField.Translator, "A $ B").token()).matches(work, metadata))
    }

    @Test fun clickingAnOfficialGenreReplacesItsNameAndIdExclusions() {
        val tag = LibraryTag("Short Hair", 166)
        val input = "night \$-genre:0166\$ \$-tag:Short Hair\$ \$-tag:ASMR\$"
        val result = LibrarySearch.parse(LibrarySearch.include(input, SearchField.Genre, "166", tag))
        assertEquals(listOf(WorkFilter(SearchField.Tag, "ASMR", excluded = true),
            WorkFilter(SearchField.Genre, "166")), result.filters)
        assertTrue(result.matches(work, WorkCardMetadata(cast, listOf(tag))))
        assertFalse(result.matches(work, WorkCardMetadata(cast, listOf(LibraryTag("Short Hair")))))
    }

    @Test fun wordsAndMultipleTagsAreIntersected() {
        val query = LibrarySearch.parse("night \$circle: Blue Studio\$ \$tag:Rain\$ \$tag:Slow\$")
        assertTrue(query.matches(work, WorkCardMetadata(cast, listOf("Rain", "Slow").map(::LibraryTag))))
        assertFalse(query.matches(work, WorkCardMetadata(cast, listOf("Rain").map(::LibraryTag))))
        assertFalse(query.matches(work.copy(title = "Other"), WorkCardMetadata(cast, listOf("Rain", "Slow").map(::LibraryTag))))
        assertTrue(LibrarySearch.parse("みもり studio").matches(work, WorkCardMetadata(cast, emptyList())))
    }

    @Test fun clickedNamesRoundTripAndCanBeRemovedIndividually() {
        val name = "A \$ B\\C"
        val filter = WorkFilter(SearchField.Va, name)
        val tag = WorkFilter(SearchField.Tag, "Rain")
        val original = "night ${tag.token()} ${filter.copy(excluded = true).token()}"
        val clicked = LibrarySearch.include(original, SearchField.Va, name)
        assertEquals(listOf(tag, filter), LibrarySearch.parse(clicked).filters)
        assertEquals(clicked, LibrarySearch.include(clicked, SearchField.Va, name))
        assertEquals("night ${tag.token()}", LibrarySearch.remove(clicked, filter))
    }
    @Test fun togglingAConditionKeepsItsIdentityAndTheRestOfTheQuery() {
        val tag = WorkFilter(SearchField.Tag, "A \$ B\\C")
        val negative = tag.copy(excluded = true)
        val other = WorkFilter(SearchField.Va, "Alice").token()
        val query = "rain ${tag.token()} ${tag.token()} $other"
        val toggled = LibrarySearch.toggle(query, tag)
        assertEquals(listOf(negative, WorkFilter(SearchField.Va, "Alice")), LibrarySearch.parse(toggled).filters)
        assertEquals(1, Regex(Regex.escape(negative.token())).findAll(toggled).count())
        assertTrue(toggled.startsWith("rain "))
        assertEquals(listOf(tag, WorkFilter(SearchField.Va, "Alice")), LibrarySearch.parse(LibrarySearch.toggle(toggled, negative)).filters)
        val genre = WorkFilter(SearchField.Genre, "166")
        val conflict = "rain \$GENRE:0166\$ $other \$-genre:166\$"
        assertEquals(listOf(WorkFilter(SearchField.Va, "Alice"), genre.copy(excluded = true)),
            LibrarySearch.parse(LibrarySearch.toggle(conflict, genre)).filters)
    }

}
