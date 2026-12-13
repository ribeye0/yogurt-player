package cc.onsei.yogurt.ui.player

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.translation.OfflineTranslation
import cc.onsei.yogurt.translation.subtitleKey

@Composable
internal fun rememberManualSubtitlePicker(engine: OfflineTranslation): (Track) -> Unit {
    val context = LocalContext.current.applicationContext
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    var trackId by rememberSaveable { mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val key = target
        target = null
        if (uri != null && key != null) {
            engine.importManualSubtitle(key, uri, trackId) { success ->
                val message = if (success) R.string.manual_subtitle_loaded else R.string.manual_subtitle_error
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    return { track ->
        trackId = track.id
        target = subtitleKey(track)
        // Providers can report SRT/VTT as text/plain or application/octet-stream.
        picker.launch(arrayOf("*/*"))
    }
}
