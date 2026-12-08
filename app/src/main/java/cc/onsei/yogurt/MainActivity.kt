package cc.onsei.yogurt

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import cc.onsei.yogurt.playback.DesktopSubtitleGrant
import cc.onsei.yogurt.playback.DesktopSubtitlePermissionActivity
import cc.onsei.yogurt.ui.YogurtApp

class MainActivity : ComponentActivity() {
    private val openDownloads = mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNotificationIntent(intent)
    }

    private fun consumeNotificationIntent(intent: Intent) {
        if (intent.action == OPEN_DOWNLOADS) {
            openDownloads.value = true
            intent.action = null
        } else if (intent.action == OPEN_PLAYBACK && DesktopSubtitleGrant.useMediaCard) {
            intent.action = null
            DesktopSubtitleGrant.clear(this)
            startActivity(Intent(this, DesktopSubtitlePermissionActivity::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeNotificationIntent(intent)
        val app = application as YogurtApplication
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.database.workMetadataDao().observeHasGenres().first { it }
                app.refreshGenreLabels()
            }
        }
        enableEdgeToEdge()
        setContent {
            YogurtApp(openDownloads.value) { openDownloads.value = false }
        }
    }

    companion object {
        internal const val OPEN_DOWNLOADS = "cc.onsei.yogurt.OPEN_DOWNLOADS"
        internal const val OPEN_PLAYBACK = "cc.onsei.yogurt.OPEN_PLAYBACK"
    }
}
