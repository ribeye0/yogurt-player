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
import cc.onsei.yogurt.ui.YogurtApp

class MainActivity : ComponentActivity() {
    private val openDownloads = mutableStateOf(false)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeDownloadIntent(intent)
    }

    private fun consumeDownloadIntent(intent: Intent) {
        if (intent.action == OPEN_DOWNLOADS) {
            openDownloads.value = true
            intent.action = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeDownloadIntent(intent)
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

    companion object { internal const val OPEN_DOWNLOADS = "cc.onsei.yogurt.OPEN_DOWNLOADS" }
}
