package cc.onsei.yogurt.playback

import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class PlaybackTransitionTest {
    /** Opt-in UI check: choose the disposable fixture folder in the Android folder picker. */
    @Test fun regrantSelectedTreeAndResume() = runBlocking {
        val fixture = InstrumentationRegistry.getArguments().getString("recoveryTree")
        org.junit.Assume.assumeNotNull(fixture)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val tree = android.net.Uri.parse(fixture)
        val docs = android.provider.DocumentsContract.getTreeDocumentId(tree)
        val audio = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "$docs/Recover-track.wav")
        val work = cc.onsei.yogurt.data.model.Work("recovery-${java.util.UUID.randomUUID()}", "Recovery fixture", localPath = tree.toString())
        val repo = app.libraryRepository
        org.junit.Assume.assumeFalse(app.contentResolver.persistedUriPermissions.any { it.uri == tree })
        app.database.workDao().insertWork(work)
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val player = app.playbackManager
        try {
            app.database.trackDao().insertTrack(cc.onsei.yogurt.data.model.Track(workId = work.id, title = "Recover-track", fileUri = audio.toString()))
            val tracks = repo.getTracksForWork(work.id).first()
            withContext(Dispatchers.Main) { player.playWork(work, tracks, startPositionMs = 1200) }
            withTimeout(10000) { player.playerState.first { it.issue == PlaybackIssue.ACCESS } }
            val resumed = withTimeout(90000) { player.playerState.first { it.issue == null && it.isPlaying } }
            assertEquals(tracks.single().id, resumed.currentTrack?.id)
            assertTrue(resumed.positionMs >= 1200L)
        } finally {
            withContext(Dispatchers.Main) { player.controller?.stop(); player.disconnect() }
            scenario.close()
            repo.deleteWork(work)
            app.contentResolver.persistedUriPermissions.firstOrNull { it.uri == tree }?.let {
                app.contentResolver.releasePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    (if (it.isWritePermission) android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
            }
        }
        Unit
    }

    @Test fun missingFileKeepsSelectedTrackAndRescansOnRetry() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val folder = Files.createTempDirectory(app.filesDir.toPath(), "recover").toFile()
        val audio = File(folder, "test.wav").apply { createNewFile() }
        val work = app.libraryRepository.importFromDirectory(app, folder).getOrThrow()
        val tracks = app.libraryRepository.getTracksForWork(work.id).first()
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val player = app.playbackManager
        try {
            assertTrue(audio.delete())
            withContext(Dispatchers.Main) { player.playWork(work, tracks, startPositionMs = 1200) }
            val error = withTimeout(12000) { player.playerState.first { it.issue == PlaybackIssue.MISSING } }
            assertEquals(tracks.single().id, error.currentTrack?.id)
            assertEquals(1200L, error.positionMs)
            assertFalse(app.libraryRepository.recentlyPlayed().first().any { it.id == work.id })
            assertFalse(withContext(Dispatchers.Main) { player.rescanAndRetry(tracks.single()) })
            val size = 32000 * 8
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2)
                .putShort(16).put("data".toByteArray()).putInt(size)
            audio.outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
            assertTrue(withContext(Dispatchers.Main) { player.rescanAndRetry(tracks.single()) })
            val playing = withTimeout(10000) { player.playerState.first { it.issue == null && it.isPlaying } }
            assertEquals(tracks.single().id, playing.currentTrack?.id)
            assertTrue(playing.positionMs >= 1200L)
            withTimeout(5000) { app.libraryRepository.recentlyPlayed().first { it.firstOrNull()?.id == work.id } }
        } finally {
            withContext(Dispatchers.Main) { player.controller?.stop(); player.disconnect() }
            scenario.close()
            app.libraryRepository.deleteWork(work)
            folder.deleteRecursively()
        }
        Unit
    }

    @Test fun coldPlayRemoteNextAndStopAtBoundaryKeepMatchingProgressAndCues() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val root = Files.createTempDirectory(app.filesDir.toPath(), "transition").toFile()
        for (name in listOf("A", "B")) {
            val size = 16000 * 2 * 8
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
                .put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2)
                .putShort(16).put("data".toByteArray()).putInt(size)
            File(root, "$name.wav").outputStream().use { it.write(header.array()); it.write(ByteArray(size)) }
            File(root, "$name.srt").writeText("1\n00:00:00,000 --> 00:00:08,000\n$name")
        }
        val work = app.libraryRepository.importFromDirectory(app, root).getOrThrow()
        val tracks = app.libraryRepository.getTracksForWork(work.id).first()
        val (a,b) = tracks
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        val player = withContext(Dispatchers.Main) { app.playbackManager }
        val remembered = app.preferencesRepository.isRememberProgress.first()
        suspend fun awaitTrack(id: Long, playing: Boolean) = withTimeout(15000) {
            player.playerState.first { it.currentTrack?.id == id && it.isPlaying == playing &&
                it.cues.firstOrNull()?.text == it.currentTrack.title }
        }
        suspend fun savedAtLeast(id: Long, minimum: Long) = withTimeout(10000) {
            app.database.trackDao().getTracksForWork(work.id).first { list ->
                list.any { it.id == id && it.lastPositionMs >= minimum }
            }
        }
        suspend fun savedAtStart(id: Long) = withTimeout(5000) {
            app.database.trackDao().getTracksForWork(work.id).first { list ->
                list.any { it.id == id && it.lastPositionMs == 0L }
            }
        }
        try {
            app.preferencesRepository.setRememberProgress(true)
            withContext(Dispatchers.Main) {
                player.disconnect()
                player.playWork(work, tracks, startPositionMs = 3100)
            }
            awaitTrack(a.id, true)
            // Both subscribers observe the same playback interval. Only the player needs position ticks.
            player.presence.first { it.trackId == a.id && it.playing }
            var ticks = 0
            var navigationUpdates = 0
            val all = launch(start = CoroutineStart.UNDISPATCHED) { player.playerState.collect { ticks++ } }
            val navigation = launch(start = CoroutineStart.UNDISPATCHED) { player.presence.collect { navigationUpdates++ } }
            delay(1250)
            all.cancelAndJoin()
            navigation.cancelAndJoin()
            assertTrue("Expected regular position updates, got $ticks", ticks >= 3)
            assertEquals(1, navigationUpdates)
            android.util.Log.i("YogurtPerf", "positionIntervalMs=1250 playerUpdates=${ticks-1} navigationUpdates=${navigationUpdates-1}")
            withContext(Dispatchers.Main) { player.controller!!.seekToNextMediaItem() }
            awaitTrack(b.id, true)
            savedAtLeast(a.id, 3100)
            withContext(Dispatchers.Main) { player.playWork(work, tracks, startPositionMs = 7100) }
            awaitTrack(a.id, true)
            awaitTrack(b.id, true)
            savedAtStart(a.id)
            withContext(Dispatchers.Main) {
                player.playWork(work, tracks, startPositionMs = 6800)
                player.setStopAfterCurrentTrack(true)
            }
            awaitTrack(a.id, true)
            val stopped = awaitTrack(b.id, false)
            assertFalse(stopped.stopAfterCurrentTrack)
            savedAtStart(a.id)
            withContext(Dispatchers.Main) { player.togglePlayPause() }
            awaitTrack(b.id, true)
            withContext(Dispatchers.Main) { player.seekTo(3000); player.seekTo(4600); player.togglePlayPause() }
            awaitTrack(b.id, false)
            savedAtLeast(b.id, 4550)
            // A natural end on the last track has no transition callback.
            withContext(Dispatchers.Main) {
                player.seekTo(7400)
                player.togglePlayPause()
            }
            savedAtLeast(b.id, 7300)
            withTimeout(5000) { player.playerState.first { it.playbackState == Player.STATE_ENDED } }
            savedAtStart(b.id)
            withContext(Dispatchers.Main) { player.togglePlayPause() }
            val replay = awaitTrack(b.id, true)
            assertTrue(replay.positionMs < 1500)
            withContext(Dispatchers.Main) {
                player.seekTo(4600)
                player.togglePlayPause()
            }
            awaitTrack(b.id, false)
            savedAtLeast(b.id, 4550)
            app.preferencesRepository.setRememberProgress(false)
            player.rememberProgress.first { it == false }
            withContext(Dispatchers.Main) { player.seekTo(1000); player.seekTo(2000) }
            delay(250)
            // Both the seek and the final pause may be queued. Neither disabled seek may replace them.
            assertTrue(app.database.trackDao().getTrackById(b.id)!!.lastPositionMs in 4550L..5100L)
            withContext(Dispatchers.Main) {
                assertEquals(Player.REPEAT_MODE_OFF, player.controller!!.repeatMode)
                player.seekTo(7600)
                player.togglePlayPause()
                withTimeout(5000) {
                    while (player.controller!!.playbackState != Player.STATE_ENDED) delay(50)
                }
                assertEquals(b.id, player.playerState.value.currentTrack?.id)
            }
        } finally {
            withContext(Dispatchers.Main) { player.controller?.stop(); player.disconnect() }
            scenario.close()
            app.preferencesRepository.setRememberProgress(remembered)
            app.libraryRepository.deleteWork(work)
            root.deleteRecursively()
        }
        Unit
    }
}
