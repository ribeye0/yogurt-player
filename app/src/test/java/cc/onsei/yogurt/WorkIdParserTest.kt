package cc.onsei.yogurt.dlsite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkIdParserTest {

    @Test
    fun `parse valid RJ IDs`() {
        assertEquals("RJ01760323", WorkIdParser.parse("RJ01760323"))
        assertEquals("RJ123456", WorkIdParser.parse("rj123456"))
        assertEquals("BJ123", WorkIdParser.parse("BJ123"))
        assertEquals("VJ999999", WorkIdParser.parse("vj999999"))
    }

    @Test
    fun `reject invalid IDs`() {
        assertNull(WorkIdParser.parse(""))
        assertNull(WorkIdParser.parse("XX123456"))
        assertNull(WorkIdParser.parse("RJ"))
        assertNull(WorkIdParser.parse("RJ123456789012")) // too long
        assertNull(WorkIdParser.parse("RJ12345a"))
        assertNull(WorkIdParser.parse("../RJ123"))
    }

    @Test
    fun `extract work ID from Play URL`() {
        assertEquals(
            "RJ01760323",
            WorkIdParser.fromPlayUrl("https://play.dlsite.com/work/RJ01760323")
        )
        assertEquals(
            "RJ01760323",
            WorkIdParser.fromPlayUrl("https://play.dlsite.com/admin/dllibrary/work/RJ01760323")
        )
        assertEquals(
            "RJ01543066",
            WorkIdParser.fromPlayUrl("https://play.dlsite.com/work/RJ01543066/view/track")
        )
        assertEquals(
            "RJ01543066",
            WorkIdParser.fromPlayUrl("https://play.dlsite.com/#/work/RJ01543066")
        )
    }

    @Test
    fun `findWorkId detects IDs in titles and strings`() {
        assertEquals("RJ01543066", WorkIdParser.findWorkId("RJ01543066 掏耳朵偵探部 - DLsite Play"))
        assertEquals("RJ01583516", WorkIdParser.findWorkId("https://play.dlsite.com/work/RJ01583516"))
        assertNull(WorkIdParser.findWorkId("DLsite Play - Library"))
    }

    @Test
    fun `reject non-work Play URLs`() {
        assertNull(WorkIdParser.fromPlayUrl("https://play.dlsite.com/library"))
        assertNull(WorkIdParser.fromPlayUrl("https://evil.com/work/RJ123"))
        assertNull(WorkIdParser.fromPlayUrl("http://play.dlsite.com/work/RJ123"))
    }
}
