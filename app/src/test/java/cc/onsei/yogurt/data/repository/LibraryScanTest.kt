package cc.onsei.yogurt.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryScanTest {
    @Test fun folderIdentityIncludesShortExactIdsAndNumberedReleaseNames() {
        assertEquals("RJ001", folderProductId("RJ001"))
        assertEquals("BJ123456", folderProductId("[bj123456] 作品"))
        assertEquals("VJ01234567", folderProductId("作品VJ01234567"))
        for (name in listOf("ABC", "WAV", "Disc 01", "group123456"))
            assertEquals(null, folderProductId(name))
    }

    @Test fun localCoverPrefersNamedArtworkOverBonusImages() {
        fun cover(vararg paths: String) = scanLibrary(paths.map { LibraryFile(it, it) }) { false }.cover?.path
        for (title in listOf("Title.jpg", "title.PNG", "TITLE.webp")) {
            assertEquals(title, cover("00-bonus.jpg", "bonus/cover.jpg", "01_discovered.png", title))
        }
        assertEquals("Cover.jpg", cover("title.png", "Cover.jpg"))
        assertEquals("art/RJ123456_title.png", cover("01_discovered.jpg", "art/RJ123456_title.png"))
        assertEquals("poster.jpg", cover("bonus/001.png", "poster.jpg"))
    }

    @Test fun discScopedSubtitlesAndFormatVariants() {
        val paths = listOf("wav/Disc1/01.wav", "mp3/Disc1/01.mp3", "wav/Disc1/01.wav.vtt",
            "wav/Disc2/01.wav", "wav/Disc2/sub/01.srt", "wav/Disc2/sub/01.wav.zh.vtt")
        val scan = scanLibrary(paths.reversed().map { LibraryFile(it, it) }) { it.name.endsWith(".zh.vtt") }
        assertEquals(mapOf("mp3/Disc1/01.mp3" to "wav/Disc1/01.wav.vtt",
            "wav/Disc1/01.wav" to "wav/Disc1/01.wav.vtt", "wav/Disc2/01.wav" to "wav/Disc2/sub/01.srt"), scan.tracks.associate { it.audio.path to it.subtitle?.path })
    }

    @Test fun picksLrcSidecarsAndPreservesEquallySpecificExistingSubtitles() {
        val paths = listOf("01.mp3", "01.LRC", "02.wav", "sub/02.wav.zh-TW.lrc",
            "03.mp3", "03.lrc", "03.srt", "04.wav", "04.wav.lrc", "04.wav.vtt")
        val tracks = scanLibrary(paths.map { LibraryFile(it, it) }) { false }.tracks
        assertEquals(listOf("01.LRC", "sub/02.wav.zh-TW.lrc", "03.srt", "04.wav.vtt"),
            tracks.map { it.subtitle?.path })
    }

    @Test fun noCrossDiscGuessWhenSidecarIsMissing() {
        val paths = listOf("Disc1/01.wav", "Disc1/01.vtt", "Disc2/01.wav", "02.wav", "scripts/02.vtt")
        val tracks = scanLibrary(paths.map { LibraryFile(it, it) }) { false }.tracks
        assertEquals(mapOf("Disc1/01.wav" to "Disc1/01.vtt", "Disc2/01.wav" to null, "02.wav" to "scripts/02.vtt"),
            tracks.associate { it.audio.path to it.subtitle?.path })
    }
}
