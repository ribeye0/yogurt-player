package cc.onsei.yogurt.ui.library

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class DirectoryPlaybackEntryTest {
    @get:Rule val compose = createComposeRule()

    @Test fun libraryAndDetailPlayTheSameDirectoryAtSavedPosition() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val repo = app.libraryRepository
        val player = compose.runOnUiThread { app.playbackManager }
        val original = runBlocking { app.preferencesRepository.isRememberProgress.first() }
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "playback-entry").toFile()
        val wav = dir.resolve("WAV").apply { mkdir() }
        val dataSize = 16000 * 2 * 18
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2)
            .putShort(16).put("data".toByteArray()).putInt(dataSize)
        for (name in listOf("Check2", "Check10")) {
            wav.resolve("$name.wav").outputStream().use { it.write(header.array()); it.write(ByteArray(dataSize)) }
        }
        val art = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
        wav.resolve("Art.png").outputStream().use { art.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        art.recycle()
        dir.resolve("MP3").apply { mkdir() }.resolve("Check10.mp3").createNewFile()
        val work = runBlocking { repo.importFromDirectory(app, dir).getOrThrow() }
        val track = runBlocking { repo.getTracksForWork(work.id).first().single { it.title == "Check2" } }
        val vm = compose.runOnUiThread { LibraryViewModel(repo, player) }
        val detail = mutableStateOf(false)
        fun expectPlayingFrom(position: Long) {
            compose.waitUntil(6000) {
                val s = player.playerState.value
                s.currentTrack?.id == track.id && s.isPlaying && s.positionMs in position..(position + 2200)
            }
            assertEquals(listOf("Check2", "Check10"), player.playerState.value.tracks.map { it.title })
            assertEquals(true, player.playerState.value.tracks.all { it.fileUri.endsWith(".wav") })
        }
        try {
            runBlocking {
                app.preferencesRepository.setRememberProgress(true)
                repo.updateTrackPosition(track.id, 5200)
            }
            vm.setTab(LibraryCategoryTab.Tracks)
            vm.onSearchQueryChanged(dir.name)
            compose.setContent {
                if (detail.value) WorkDetailScreen(work.id, {}, {})
                else LibraryScreen(viewModel = vm)
            }
            compose.waitUntil(5000) { vm.uiState.value.trackItems.size == 3 }
            compose.onNodeWithText("Check2").performClick()
            expectPlayingFrom(5200)
            compose.runOnUiThread { player.controller!!.pause() }
            compose.waitUntil(5000) { !player.playerState.value.isPlaying }
            runBlocking { repo.updateTrackPosition(track.id, 7300) }
            compose.runOnUiThread { detail.value = true }
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("WAV"))
            compose.onNodeWithText("WAV").performClick()
            list.performScrollToNode(hasText("Check2.wav"))
            compose.onNodeWithText("Check2.wav").performClick()
            expectPlayingFrom(7300)
            list.performScrollToNode(hasText("Art.png"))
            compose.onNodeWithText("Art.png").performClick()
            compose.onNodeWithContentDescription("Art.png").assertIsDisplayed()
            val position = player.playerState.value.positionMs
            compose.waitUntil(3000) {
                val state = player.playerState.value
                state.isPlaying && state.currentTrack?.id == track.id && state.positionMs > position
            }
        } finally {
            compose.runOnUiThread { player.controller?.stop(); vm.viewModelScope.cancel() }
            runBlocking { app.preferencesRepository.setRememberProgress(original); repo.deleteWork(work) }
            dir.deleteRecursively()
        }
    }
}
