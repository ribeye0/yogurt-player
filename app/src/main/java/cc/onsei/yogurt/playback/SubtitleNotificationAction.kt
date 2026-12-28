package cc.onsei.yogurt.playback

import android.os.Bundle
import android.os.Process
import androidx.media3.common.Player
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
internal class SubtitleNotificationAction(
    private val app: YogurtApplication,
    private val scope: CoroutineScope,
) : MediaSession.Callback {
    private val show = SessionCommand("cc.onsei.yogurt.SHOW_DESKTOP_SUBTITLES", Bundle.EMPTY)
    private val hide = SessionCommand("cc.onsei.yogurt.HIDE_DESKTOP_SUBTITLES", Bundle.EMPTY)
    private val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon().add(show).add(hide).build()
    private var buttons = emptyList<CommandButton>()

    override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
        val own = controller.uid == Process.myUid()
        val notification = own && session.isMediaNotificationController(controller)
        if (!own && !controller.isTrusted) return MediaSession.ConnectionResult.reject()

        val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
        if (!own) {
            // System transports can control playback, but cannot supply URIs or edit the queue.
            result.setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .build())
        }
        if (notification) {
            result.setAvailableSessionCommands(commands).setMediaButtonPreferences(buttons)
        }
        return result.build()
    }

    suspend fun observe(session: MediaSession) {
        val prefs = app.preferencesRepository
        combine(prefs.subtitleNotificationShortcut, prefs.desktopSubtitles) { shortcut, visible ->
            if (shortcut) visible else null
        }.distinctUntilChanged().collect { visible ->
            if (visible != false) DesktopSubtitleGrant.clear(app)
            buttons = if (visible == null) emptyList() else listOf(
                CommandButton.Builder(if (visible) CommandButton.ICON_SUBTITLES_OFF else CommandButton.ICON_SUBTITLES)
                    .setDisplayName(app.getString(if (visible) R.string.desktop_subtitles_hide else R.string.desktop_subtitles_show))
                    .setSessionCommand(if (visible) hide else show)
                    .setSlots(CommandButton.SLOT_OVERFLOW)
                    .build()
            )
            session.mediaNotificationControllerInfo?.let { session.setMediaButtonPreferences(it, buttons) }
        }
    }

    override fun onCustomCommand(session: MediaSession, controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand, args: Bundle): ListenableFuture<SessionResult> {
        if (controller.uid != Process.myUid() || !session.isMediaNotificationController(controller) || (customCommand != show && customCommand != hide)) {
            return super.onCustomCommand(session, controller, customCommand, args)
        }
        val enabled = customCommand == show
        val result = SettableFuture.create<SessionResult>()
        scope.launch {
            val code = try {
                if (enabled && !Settings.canDrawOverlays(app)) {
                    if (app.preferencesRepository.subtitleNotificationShortcut.first()) {
                        DesktopSubtitleGrant.request(app)
                        SessionError.ERROR_PERMISSION_DENIED
                    } else SessionError.ERROR_INVALID_STATE
                } else if (app.preferencesRepository.setDesktopSubtitlesFromNotification(enabled)) SessionResult.RESULT_SUCCESS
                else SessionError.ERROR_INVALID_STATE
            } catch (_: IOException) {
                SessionError.ERROR_IO
            }
            result.set(SessionResult(code))
        }.invokeOnCompletion { failure -> if (failure != null) result.setException(failure) }
        return result
    }
}
