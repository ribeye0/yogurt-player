package cc.onsei.yogurt.ui.library

import android.app.KeyguardManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.repository.MiniPlayerAction
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.playback.PlaybackMode
import cc.onsei.yogurt.ui.YogurtApp
import cc.onsei.yogurt.R
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        for (name in listOf("Check2", "Check10")) writeWave(wav.resolve("$name.wav"))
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

    @Test fun legacyEndPositionRestartsFromLibraryAndResumeButton() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val repo = app.libraryRepository
        val player = compose.runOnUiThread { app.playbackManager }
        val original = runBlocking { app.preferencesRepository.isRememberProgress.first() }
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "replay").toFile()
        writeWave(dir.resolve("First.wav"))
        writeWave(dir.resolve("Next.wav"))
        val work = runBlocking { repo.importFromDirectory(app, dir).getOrThrow() }
        val track = runBlocking {
            repo.ensureAllAudioIndexed(app, work.id)
            repo.getTracksForWork(work.id).first().single { it.title == "First" }
        }
        val vm = compose.runOnUiThread { LibraryViewModel(repo, player) }
        val detail = mutableStateOf(false)
        fun expectRestart() {
            compose.waitUntil(6000) {
                val state = player.playerState.value
                state.currentTrack?.id == track.id && state.isPlaying && state.positionMs in 1100L..3000L
            }
        }
        try {
            runBlocking {
                app.preferencesRepository.setRememberProgress(true)
                // Simulate an older import with no duration in the library.
                app.database.trackDao().saveDuration(track.id, null)
                repo.savePlaybackProgress(track.id, 17_900L)
            }
            vm.setTab(LibraryCategoryTab.Tracks)
            vm.onSearchQueryChanged(dir.name)
            compose.setContent {
                if (detail.value) WorkDetailScreen(work.id, {}, {})
                else LibraryScreen(viewModel = vm)
            }
            compose.waitUntil(5000) { vm.uiState.value.trackItems.size == 2 }
            compose.onNodeWithText("First").performClick()
            expectRestart()
            compose.runOnUiThread { player.controller!!.pause() }
            compose.waitUntil(5000) { !player.playerState.value.isPlaying }
            runBlocking {
                // Let the asynchronous pause write finish before seeding the next legacy position.
                withTimeout(5000) {
                    repo.getTracksForWork(work.id).first { tracks ->
                        tracks.any { it.id == track.id && it.lastPositionMs in 1100L..4000L }
                    }
                }
                app.database.trackDao().saveDuration(track.id, 18_000L)
                repo.savePlaybackProgress(track.id, 18_000L)
            }
            compose.runOnUiThread { detail.value = true }
            val resume = app.getString(R.string.work_resume_playback, track.trackNumber, formatTime(0L))
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(resume))
            compose.onNodeWithText(resume).performClick()
            expectRestart()
        } finally {
            compose.runOnUiThread { player.controller?.stop(); vm.viewModelScope.cancel() }
            runBlocking { app.preferencesRepository.setRememberProgress(original); repo.deleteWork(work) }
            dir.deleteRecursively()
        }
    }

    @Test fun pauseAfterTrackHoldsAtEndUntilReplayOrSkip() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val repo = app.libraryRepository
        val player = compose.runOnUiThread { app.playbackManager.also { it.connect() } }
        val original = runBlocking { app.preferencesRepository.isRememberProgress.first() }
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "pause-end").toFile()
        writeWave(dir.resolve("Intro.wav"))
        writeWave(dir.resolve("Outro.wav"))
        val work = runBlocking { repo.importFromDirectory(app, dir).getOrThrow() }
        val tracks = runBlocking { repo.getTracksForWork(work.id).first().sortedBy { it.title } }
        val (a, b) = tracks
        fun clickMode(label: Int) = compose.onNodeWithContentDescription(app.getString(label)).performClick()
        fun expectPaused(id: Long) {
            compose.waitUntil(5000) {
                val state = player.playerState.value
                !state.isPlaying && state.currentTrack?.id == id && state.durationMs == 18_000L &&
                    state.positionMs == state.durationMs
            }
            assertEquals(PlaybackMode.PAUSE_AFTER_TRACK, player.playerState.value.playbackMode)
            runBlocking {
                withTimeout(3000) {
                    repo.getTracksForWork(work.id).first { tracks -> tracks.any { it.id == id && it.lastPositionMs == 0L } }
                }
            }
        }
        try {
            runBlocking { app.preferencesRepository.setRememberProgress(true) }
            compose.setContent { YogurtApp(false) {} }
            compose.runOnUiThread { player.playWork(work, tracks) }
            compose.waitUntil(8000) { player.playerState.value.isPlaying }
            compose.onNodeWithText(a.title).performClick()
            clickMode(R.string.player_play_once)
            clickMode(R.string.player_repeat_work)
            clickMode(R.string.player_repeat_track)
            compose.onNodeWithContentDescription(app.getString(R.string.player_pause_after_track)).assertIsDisplayed()
            if (InstrumentationRegistry.getArguments().getString("testPauseScreenOff") == "true" &&
                !app.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
                fun shell(command: String) {
                    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                    ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
                }
                try {
                    compose.runOnUiThread { player.seekTo(15_000L) }
                    shell("input keyevent KEYCODE_SLEEP")
                    runBlocking {
                        withTimeout(7000) {
                            player.playerState.first { !it.isPlaying && it.currentTrack?.id == a.id && it.positionMs == 18_000L }
                        }
                    }
                    assertEquals(false, app.getSystemService(PowerManager::class.java).isInteractive)
                } finally {
                    shell("input keyevent KEYCODE_WAKEUP")
                    shell("wm dismiss-keyguard")
                }
            } else compose.runOnUiThread { player.seekTo(17_200L) }
            expectPaused(a.id)
            compose.runOnUiThread { player.togglePlayPause() }
            compose.waitUntil(5000) {
                val state = player.playerState.value
                state.currentTrack?.id == a.id && state.isPlaying && state.positionMs in 200L..2000L
            }
            compose.runOnUiThread { player.skipToNext() }
            compose.waitUntil(5000) { player.playerState.value.currentTrack?.id == b.id && player.playerState.value.isPlaying }
            compose.runOnUiThread {
                player.setStopAfterCurrentTrack(true)
                player.seekTo(17_200L)
            }
            expectPaused(b.id)
            assertEquals(false, player.playerState.value.stopAfterCurrentTrack)
            compose.runOnUiThread { player.seekTo(4_000L) }
            compose.waitUntil(4000) { player.playerState.value.positionMs == 4_000L }
            compose.runOnUiThread { player.togglePlayPause() }
            compose.waitUntil(4000) {
                val state = player.playerState.value
                state.currentTrack?.id == b.id && state.isPlaying && state.positionMs in 4200L..6000L
            }
            clickMode(R.string.player_pause_after_track)
            compose.runOnUiThread { player.playWork(work, tracks, startPositionMs = 17_200L) }
            compose.waitUntil(5000) { player.playerState.value.currentTrack?.id == b.id && player.playerState.value.isPlaying }
            assertEquals(PlaybackMode.SEQUENTIAL, player.playerState.value.playbackMode)
        } finally {
            compose.runOnUiThread {
                player.controller?.stop()
                while (player.playerState.value.playbackMode != PlaybackMode.SEQUENTIAL) player.cyclePlaybackMode()
            }
            runBlocking { app.preferencesRepository.setRememberProgress(original); repo.deleteWork(work) }
            dir.deleteRecursively()
        }
    }

    @Test fun queueRevealsCurrentFileWithoutChangingPlayback() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val repo = app.libraryRepository
        val player = compose.runOnUiThread { app.playbackManager.also { it.connect() } }
        val prefs = app.preferencesRepository
        val previousStep = runBlocking { prefs.seekIntervals.first() }
        val previousAction = runBlocking { prefs.miniPlayerAction.first() }
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "queue-location").toFile()
        val folder = root.resolve("Disc 2/WAV").apply { mkdirs() }
        writeWave(folder.resolve("Scene 20.wav"))
        writeWave(root.resolve("Opening.wav"))
        for (i in 1..19) folder.resolve("Scene $i.wav").createNewFile()
        val work = runBlocking { repo.importFromDirectory(app, root).getOrThrow() }
        val tracks = runBlocking {
            repo.ensureAllAudioIndexed(app, work.id)
            repo.getTracksForWork(work.id).first()
        }
        val nested = tracks.single { it.title == "Scene 20" }
        val opening = tracks.single { it.title == "Opening" }
        fun reveal(title: String) {
            compose.onNodeWithText(title).performClick()
            compose.onNodeWithContentDescription(app.getString(R.string.player_queue)).performClick()
            compose.onNodeWithText(app.getString(R.string.player_show_track_folder)).performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("$title.wav").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("$title.wav").assertIsDisplayed()
        }
        try {
            runBlocking { prefs.setSeekIntervals(back = 5, forward = 5); prefs.setMiniPlayerAction(MiniPlayerAction.REWIND) }
            compose.setContent { YogurtApp(false) {} }
            compose.waitUntil(10000) { compose.runOnUiThread { player.controller != null && player.rememberProgress.value != null } }
            compose.runOnUiThread {
                player.playWork(work, listOf(nested, opening), 0, 7000)
                player.controller!!.pause()
            }
            compose.waitUntil(5000) { player.playerState.value.positionMs == 7000L }
            compose.onNodeWithContentDescription(app.getString(R.string.nav_settings), useUnmergedTree = true).performClick()
            compose.onNodeWithContentDescription(app.getString(R.string.player_back_seconds, 5)).performClick()
            compose.waitUntil(5000) { player.playerState.value.positionMs == 2000L }
            assertEquals(nested.id, player.playerState.value.currentTrack?.id)
            compose.onNodeWithText(nested.title).performClick()
            fun control(label: Int, vararg args: Any) =
                compose.onAllNodesWithContentDescription(app.getString(label, *args)).onLast()
            val controls = listOf(control(R.string.player_previous), control(R.string.player_back_seconds, 5),
                control(R.string.player_play), control(R.string.player_forward_seconds, 5), control(R.string.player_next))
            val centers = controls.map { it.fetchSemanticsNode().boundsInRoot.center.x }
            assertEquals(centers.sorted(), centers)
            controls[3].performClick()
            compose.waitUntil(5000) { player.playerState.value.positionMs == 7000L }
            controls[1].performClick()
            compose.waitUntil(5000) { player.playerState.value.positionMs == 2000L }
            controls[3].performClick()
            compose.waitUntil(5000) { player.playerState.value.positionMs == 7000L }
            val root = compose.onRoot()
            val handle = compose.onNodeWithTag("player-drag-handle", useUnmergedTree = true)
            assertEquals(root.fetchSemanticsNode().boundsInRoot.center.x, handle.fetchSemanticsNode().boundsInRoot.center.x, 1f)
            root.performTouchInput {
                swipe(Offset(centerX, height * 0.32f), Offset(centerX, height * 0.62f), durationMillis = 650)
            }
            handle.assertDoesNotExist()
            assertEquals(nested.id, player.playerState.value.currentTrack?.id)
            assertEquals(7000L, player.playerState.value.positionMs)
            assertEquals(false, player.playerState.value.isPlaying)
            compose.onNodeWithText(nested.title).performClick()
            control(R.string.player_queue).performClick()
            compose.onNodeWithText(app.getString(R.string.player_show_track_folder)).performClick()
            compose.waitUntil(5000) { compose.onAllNodesWithText("Scene 20.wav").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Scene 20.wav").assertIsDisplayed()
            assertEquals(nested.id, player.playerState.value.currentTrack?.id)
            assertEquals(false, player.playerState.value.isPlaying)
            assertEquals(7000L, player.playerState.value.positionMs)
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("Disc 2/WAV"))
            compose.onNodeWithContentDescription(app.getString(R.string.work_parent_folder)).performClick()
            reveal(nested.title)
            compose.runOnUiThread {
                player.playWork(work, listOf(nested, opening), 1, 2000)
                player.controller!!.pause()
            }
            compose.waitUntil(5000) { player.playerState.value.currentTrack?.id == opening.id }
            reveal(opening.title)
            compose.onNodeWithContentDescription(app.getString(R.string.work_parent_folder)).assertDoesNotExist()
        } finally {
            compose.runOnUiThread { player.controller?.stop() }
            runBlocking { prefs.setSeekIntervals(previousStep.back, previousStep.forward); prefs.setMiniPlayerAction(previousAction); repo.deleteWork(work) }
            root.deleteRecursively()
        }
    }

    @Test fun miniPlayerShortcutChangesFromSettings() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val prefs = app.preferencesRepository
        val previousAction = runBlocking { prefs.miniPlayerAction.first() }
        val step = runBlocking { prefs.seekIntervals.first() }
        val repo = app.libraryRepository
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "mini-shortcut").toFile()
        for (title in listOf("One", "Two")) writeWave(dir.resolve("$title.wav"))
        val work = runBlocking { repo.importFromDirectory(app, dir).getOrThrow() }
        val tracks = runBlocking { repo.getTracksForWork(work.id).first().sortedBy { it.title } }
        val player = compose.runOnUiThread { app.playbackManager.also { it.connect() } }
        fun select(action: MiniPlayerAction, label: String) {
            compose.onNodeWithText(app.getString(R.string.mini_player_action)).performScrollTo().performClick()
            compose.onAllNodesWithText(label).onLast().performScrollTo().performClick()
            compose.waitUntil(5000) { runBlocking { prefs.miniPlayerAction.first() } == action }
        }
        try {
            runBlocking { prefs.setSeekIntervals(back = 5, forward = 10); prefs.setMiniPlayerAction(MiniPlayerAction.REWIND) }
            compose.setContent { YogurtApp(false) {} }
            compose.waitUntil(10000) { compose.runOnUiThread { player.controller != null && player.rememberProgress.value != null } }
            compose.runOnUiThread {
                player.playWork(work, tracks, 0, 7000)
                player.controller!!.pause()
            }
            compose.waitUntil(5000) { player.playerState.value.positionMs == 7000L }
            compose.onNodeWithContentDescription(app.getString(R.string.nav_settings), useUnmergedTree = true).performClick()
            compose.onNodeWithText(app.getString(R.string.audio_playback)).performClick()
            fun press(label: String) = compose.onNodeWithContentDescription(label).performClick()
            val rewind = app.getString(R.string.player_back_seconds, 5)
            compose.onNodeWithText(app.getString(R.string.forward_interval)).performScrollTo().performClick()
            compose.onNodeWithText(app.getString(R.string.time_seconds, 15)).performScrollTo().performClick()
            val forward = app.getString(R.string.player_forward_seconds, 15)
            press(rewind)
            compose.waitUntil(5000) { player.playerState.value.positionMs == 2000L }
            select(MiniPlayerAction.FAST_FORWARD, forward)
            press(forward)
            compose.waitUntil(5000) { player.playerState.value.positionMs == 17000L }
            val next = app.getString(R.string.player_next)
            select(MiniPlayerAction.NEXT, next)
            press(next)
            compose.waitUntil(5000) { player.playerState.value.currentTrack?.id == tracks.last().id }
            compose.runOnUiThread { player.seekTo(0) }
            val previous = app.getString(R.string.player_previous)
            select(MiniPlayerAction.PREVIOUS, previous)
            press(previous)
            compose.waitUntil(5000) { player.playerState.value.currentTrack?.id == tracks.first().id }
            select(MiniPlayerAction.HIDDEN, app.getString(R.string.mini_player_hide_button))
            for (label in listOf(rewind, forward, previous, next)) {
                compose.onNodeWithContentDescription(label).assertDoesNotExist()
            }
            compose.onNodeWithContentDescription(app.getString(R.string.player_play)).assertIsDisplayed()
        } finally {
            compose.runOnUiThread { player.controller?.stop() }
            runBlocking {
                prefs.setSeekIntervals(step.back, step.forward)
                prefs.setMiniPlayerAction(previousAction)
                repo.deleteWork(work)
            }
            dir.deleteRecursively()
        }
    }

    private fun writeWave(file: File) {
        val dataSize = 16000 * 2 * 18
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + dataSize).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2)
            .putShort(16).put("data".toByteArray()).putInt(dataSize)
        file.outputStream().use { it.write(header.array()); it.write(ByteArray(dataSize)) }
    }

}
