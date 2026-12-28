package cc.onsei.yogurt.playback

import android.os.Bundle
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test

@OptIn(UnstableApi::class)
class ControllerAccessTest {
    @Test fun onlyOwnControllerCanSupplyItems() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val app = YogurtApplication.instance
            val scope = MainScope()
            val callback = SubtitleNotificationAction(app, scope)
            val player = ExoPlayer.Builder(app).build()
            val session = MediaSession.Builder(app, player).setId("access-test").build()
            try {
                fun connect(uid: Int, trusted: Boolean) = callback.onConnect(session,
                    MediaSession.ControllerInfo.createTestOnlyControllerInfo(
                        app.packageName, Process.myPid(), uid, 1, 1, trusted, Bundle.EMPTY))
                assertFalse(connect(Process.myUid() + 1, false).isAccepted)
                val transport = connect(Process.SYSTEM_UID, true)
                assertTrue(transport.isAccepted)
                with(transport.availablePlayerCommands) {
                    assertTrue(contains(Player.COMMAND_PLAY_PAUSE))
                    assertTrue(contains(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
                    assertFalse(contains(Player.COMMAND_SET_MEDIA_ITEM))
                    assertFalse(contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))
                }
                assertTrue(connect(Process.myUid(), false).availablePlayerCommands.contains(Player.COMMAND_CHANGE_MEDIA_ITEMS))
            } finally {
                session.release()
                player.release()
                scope.cancel()
            }
        }
    }
}
