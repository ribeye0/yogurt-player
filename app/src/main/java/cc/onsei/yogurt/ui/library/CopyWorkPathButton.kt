package cc.onsei.yogurt.ui.library

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.workPathForCopy

@Suppress("DEPRECATION") // A foreground custom Toast lets long paths wrap beyond two lines.
@Composable
internal fun CopyWorkPathButton(location: String) {
    val context = LocalContext.current
    val label = stringResource(R.string.copy_work_path)
    val colors = MaterialTheme.colorScheme
    TextButton(modifier = Modifier.padding(horizontal = 12.dp), onClick = {
        val path = workPathForCopy(context, location)
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, path))

        val message = TextView(context).apply {
            val density = resources.displayMetrics.density
            val inset = (16 * density).toInt()
            maxWidth = resources.displayMetrics.widthPixels - 2 * inset
            setPadding(inset, inset / 2, inset, inset / 2)
            textSize = 14f
            setTextColor(colors.inverseOnSurface.toArgb())
            background = GradientDrawable().apply {
                cornerRadius = inset.toFloat()
                setColor(colors.inverseSurface.toArgb())
            }
            text = path
        }
        Toast(context).apply {
            duration = Toast.LENGTH_LONG
            view = message
            setGravity(Gravity.CENTER, 0, 0)
            show()
        }
    }) {
        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}
