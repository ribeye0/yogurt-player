import cc.onsei.yogurt.dlsite.genres.DlsiteGenreIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class DlsiteGenreIndexTest {
    private val group = """{"values":[{"value":"001","name":" 同名 "},{"value":2,"name":"同名"}]}"""

    @Test fun readsBothOfficialGroupShapesAndKeepsDistinctIds() {
        val expected = mapOf(1 to "同名", 2 to "同名")
        assertEquals(expected, DlsiteGenreIndex.parse("""{"genre_lists":[$group]}"""))
        assertEquals(expected, DlsiteGenreIndex.parse("""{"genre_lists":{"3":$group}}"""))
    }

    @Test fun rejectsEmptyOrMalformedResults() {
        for (groups in listOf("[]", "{}", """[{"values":[{"value":"000","name":"x"}]}]""",
            """[{"values":[{"value":"001","name":null}]}]""", """[$group,${group.replace("同名", "別名")}]""")) {
            assertThrows(IOException::class.java) { DlsiteGenreIndex.parse("""{"genre_lists":$groups}""") }
        }
    }
}
