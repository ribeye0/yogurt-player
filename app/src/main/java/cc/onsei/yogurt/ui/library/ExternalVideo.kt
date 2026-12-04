package cc.onsei.yogurt.ui.library

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.widget.Toast
import androidx.core.content.FileProvider
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.WorkAttachment
import java.io.File

class VideoFileProvider : FileProvider()

internal fun videoViewIntent(context: Context, video: WorkAttachment): Intent {
    require(video.mime.startsWith("video/"))
    val source = Uri.parse(video.uri)
    val uri = when (source.scheme) {
        "file" -> {
            attachmentRevision(context, source)
            FileProvider.getUriForFile(context, "${context.packageName}.videos", File(requireNotNull(source.path)))
        }
        "content" -> {
            // Some providers still return metadata rows after the backing file has disappeared.
            val descriptor = context.contentResolver.openAssetFileDescriptor(source, "r") ?: throw FileNotFoundException()
            descriptor.close()
            source
        }
        else -> throw IllegalArgumentException("Unsupported video URI")
    }
    return Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, video.mime)
        clipData = ClipData.newRawUri(video.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal suspend fun openExternalVideo(context: Context, video: WorkAttachment) {
    val error = try {
        val view = withContext(Dispatchers.IO) {
            videoViewIntent(context, video).takeIf { it.resolveActivity(context.packageManager) != null }
        }
        if (view == null) R.string.no_video_app
        else {
            context.startActivity(Intent.createChooser(view, null))
            return
        }
    } catch (_: ActivityNotFoundException) {
        R.string.no_video_app
    } catch (_: IOException) {
        R.string.cannot_open_video
    } catch (_: SecurityException) {
        R.string.cannot_open_video
    } catch (_: IllegalArgumentException) {
        R.string.cannot_open_video
    }
    Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
}
