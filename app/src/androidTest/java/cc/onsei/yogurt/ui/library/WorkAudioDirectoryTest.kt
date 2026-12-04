package cc.onsei.yogurt.ui.library

import android.net.Uri
import cc.onsei.yogurt.data.model.Track
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkAudioDirectoryTest {
    @Test fun originalNamesAndDirectoryBoundariesDefineTheQueue() {
        val root = "content://example/tree/opaque"
        val paths = listOf("Disc/10.wav", "Disc/2.wav", "Disc/bonus + #/1.mp3", "Disc2/2.wav", "intro.mp3")
        val tracks = paths.mapIndexed { index, path ->
            Track(id = index.toLong(), workId = "local", fileUri = "content://example/document/$index",
                title = path.substringAfterLast('/').substringBeforeLast('.'), scanPath = "$root#${Uri.encode(path)}")
        }
        val top = audioDirectory(tracks, root, "")
        assertEquals(listOf("Disc", "Disc2"), top.folders)
        assertEquals(listOf("intro.mp3"), top.files.map { it.name })
        val disc = audioDirectory(tracks, root, "Disc")
        assertEquals(listOf("bonus + #"), disc.folders)
        assertEquals(listOf("2.wav", "10.wav"), disc.files.map { it.name })
        assertEquals(listOf(tracks[2]), audioDirectory(tracks, root, "Disc/bonus + #").files.map { it.track })
    }
}
