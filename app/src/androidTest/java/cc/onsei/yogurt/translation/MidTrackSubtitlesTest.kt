package cc.onsei.yogurt.translation

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.model.Track
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

class MidTrackSubtitlesTest {
    @Test fun firstSubtitleDuringPlayback() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val path = args.getString("midTrackFixture")
        assumeTrue(path != null)
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File(requireNotNull(path))
        val root = java.nio.file.Files.createTempDirectory(app.cacheDir.toPath(), "benchmark").toFile()
        val uri = Uri.fromFile(source.copyTo(File(root, source.name)))
        val player = withContext(Dispatchers.Main) {
            ExoPlayer.Builder(app).build().apply {
                volume = 0f
                setMediaItem(MediaItem.fromUri(uri))
                prepare()
            }
        }
        try {
            repeat(args.getString("rounds", "1").toInt()) { round ->
                val tasks = if (round % 2 == 0) SubtitleTask.entries else SubtitleTask.entries.reversed()
                for (task in tasks) {
                    val position = AtomicLong(310000)
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
                    val track = Track(id = -System.nanoTime(), workId = "benchmark", title = "Mid-track", fileUri = uri.toString())
                    val key = MessageDigest.getInstance("SHA-256").digest("${track.id}:$uri".encodeToByteArray()).toHex()
                    val engine = OfflineTranslation(app, scope, (app.applicationContext as cc.onsei.yogurt.YogurtApplication).database, position::get) {}
                    try {
                        withContext(Dispatchers.Main) {
                            player.pause()
                            player.seekTo(position.get())
                            engine.attach(track)
                            engine.selectTask(task)
                            check(engine.model.state.value.ready)
                            withTimeout(10000) { while (player.playbackState != Player.STATE_READY) delay(20) }
                            val start = SystemClock.elapsedRealtime()
                            player.play()
                            engine.generateInProcess()
                            var published: Long? = null
                            withTimeout(120000) {
                                while (true) {
                                    val now = player.currentPosition
                                    position.set(now)
                                    val status = engine.state.value
                                    assertNotEquals(TranslationPhase.ERROR, status.phase)
                                    val elapsed = SystemClock.elapsedRealtime() - start
                                    if (published == null && status.cues.isNotEmpty()) published = elapsed
                                    val cue = status.cues.firstOrNull { now >= it.startSeconds * 1000 && now < it.endSeconds * 1000 }
                                    if (cue != null) {
                                        Log.i("YogurtMidTrack", "round=$round task=$task publishedMs=$published visibleMs=$elapsed positionMs=$now cue=$cue")
                                        break
                                    }
                                    delay(25)
                                }
                            }
                            engine.stop()
                            player.pause()
                        }
                    } finally {
                        scope.coroutineContext.job.cancelAndJoin()
                        File(root, "sub").deleteRecursively()
                        for (mode in SubtitleTask.entries) File(app.noBackupFilesDir, "${mode.cacheDirectory}/$key.json").delete()
                        app.getSharedPreferences("subtitle-source", 0).edit().remove(key).remove("$key.task").apply()
                    }
                }
            }
        } finally {
            withContext(Dispatchers.Main) { player.release() }
            root.deleteRecursively()
        }
    }
}
