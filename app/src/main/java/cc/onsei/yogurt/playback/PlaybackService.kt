package cc.onsei.yogurt.playback

import kotlinx.coroutines.*
import cc.onsei.yogurt.YogurtApplication
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Background audio playback service using Media3 MediaSessionService.
 *
 * This service owns the ExoPlayer instance and MediaSession, keeping audio
 * alive independent of the Activity lifecycle. The system notification,
 * lock-screen controls, and Bluetooth media buttons are handled automatically
 * by MediaSession.
 */
class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var mediaSession: MediaSession? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true) // Pause on headphone disconnect
            .build()

        val app = application as YogurtApplication
        val library = app.libraryRepository
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (!player.isPlaying || !events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) return
                val trackId = player.currentMediaItem?.mediaId?.toLongOrNull() ?: return
                val time = System.currentTimeMillis()
                serviceScope.launch {
                    try {
                        library.recordPlayedTrack(trackId, time)
                    } catch (e: android.database.SQLException) {
                        android.util.Log.w("Playback", "Could not save playback history", e)
                    }
                }
            }
        })

        serviceScope.launch {
            (application as YogurtApplication).preferencesRepository.isPauseOnUnplug.collect {
                player.setHandleAudioBecomingNoisy(it)
            }
        }
        val shortcut = SubtitleNotificationAction(app, serviceScope)
        val session = MediaSession.Builder(this, player).setCallback(shortcut).build()
        mediaSession = session
        serviceScope.launch { shortcut.observe(session) }
        serviceScope.launch { observeDesktopSubtitles(app) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
