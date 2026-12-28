package cc.onsei.yogurt.download

import cc.onsei.yogurt.dlsite.splitLinks
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class ArchiveVolumesTest {
    @Test fun selectionOrderIsNumericAndRestrictedToOneWork() {
        assertEquals(VolumeSelection("RJ123456", listOf(1, 2, 0)),
            orderVolumes(listOf("RJ123456.part03.rar", "RJ123456.part01.exe", "RJ123456.PART02.RAR")))
        assertEquals(VolumeSelection("album", listOf(2, 0, 1)),
            orderVolumes(listOf("album.r00", "album.r01", "album.rar")))
        val many = (12 downTo 1).map { "voice.part$it.rar" }
        assertEquals(many.indices.reversed().toList(), orderVolumes(many).order)
        for (names in listOf(
            listOf("one.part1.exe"), listOf("one.r00"), listOf("one.part1.exe", "two.part2.rar"),
            listOf("one.part1.exe", "one.part3.rar"), listOf("one.part1.rar", "one.part01.rar"),
            listOf("one.exe", "one.r01"), listOf("one.zip", "two.zip"),
            listOf("one.rar", "one.part2.rar"), listOf("a.part1.exe", "a.part2.exe")
        )) assertEquals(DownloadIssue.Split, assertThrows(TransferFailure::class.java) { orderVolumes(names) }.issue)
    }

    @Test fun splitListDoesNotFollowOtherOriginsOrProducts() {
        val page = "https://www.dlsite.com/home/download/split/=/product_id/RJ123456.html".toHttpUrl()
        fun link(n: Int) = """<a href="/home/download/=/number/$n/product_id/RJ123456.html">$n</a>"""
        val foreign = link(3).replace("RJ123456", "RJ999999") + link(4).replace("/home", "https://example.org/home")
        val links = splitLinks(page, link(2) + foreign + link(1) + link(2), "RJ123456")
        assertEquals(listOf("1", "2"), links.map { it.pathSegments[4] })
        assertThrows(TransferFailure::class.java) { splitLinks(page, link(3) + link(1), "RJ123456") }
    }
}
