package cc.onsei.yogurt.playback

import android.app.PendingIntent
import android.content.Intent
import cc.onsei.yogurt.MainActivity
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    private var equalizer: SessionEqualizer? = null
    private val audioDevices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            if (added.any { it.isSink }) equalizer?.outputChanged()
        }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) {
            if (removed.any { it.isSink }) equalizer?.outputChanged()
        }
    }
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
        app.cueRepeater.bind(player)
        val controls = app.equalizer
        val sessionEffect = SessionEqualizer(controls::report)
        equalizer = sessionEffect
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(audioDevices, null)
        serviceScope.launch {
            controls.settings.collect { if (it != null) sessionEffect.update(player.audioSessionId, it) }
        }
        val library = app.libraryRepository
        val playback = app.playbackManager
        serviceScope.launch {
            // Pause in ExoPlayer before the next file can produce audio, even with the screen off.
            playback.playerState.map { it.playbackMode == PlaybackMode.PAUSE_AFTER_TRACK }
                .distinctUntilChanged().collect { player.pauseAtEndOfMediaItems = it }
        }
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                controls.settings.value?.let { equalizer?.update(audioSessionId, it) }
            }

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
        val openPlayer = Intent(this, MainActivity::class.java).setAction(MainActivity.OPEN_PLAYBACK)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val session = MediaSession.Builder(this, player).setCallback(shortcut)
            .setSessionActivity(PendingIntent.getActivity(this, 0, openPlayer, PendingIntent.FLAG_IMMUTABLE)).build()
        mediaSession = session
        serviceScope.launch { shortcut.observe(session) }
        serviceScope.launch { observeDesktopSubtitles(app) }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onDestroy() {
        (application as YogurtApplication).cueRepeater.bind(null)
        serviceScope.cancel()
        DesktopSubtitleGrant.clear(this)
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(audioDevices)
        equalizer?.release()
        equalizer = null
        (application as YogurtApplication).equalizer.report(EqOutput.Waiting)
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }
}
