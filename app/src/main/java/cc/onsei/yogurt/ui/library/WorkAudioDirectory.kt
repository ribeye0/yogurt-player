package cc.onsei.yogurt.ui.library

import android.content.Context
import android.icu.text.Collator
import android.icu.text.RuleBasedCollator
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.OpenInNew
import cc.onsei.yogurt.data.db.WorkAttachment
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.audioDurationMs
import cc.onsei.yogurt.data.repository.relativeAudioPath
import cc.onsei.yogurt.playback.PlaybackManager
import cc.onsei.yogurt.playback.resumePositionMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

internal data class AudioFileEntry(val name: String, val track: Track)
internal data class AudioDirectory(val folders: List<String>, val files: List<AudioFileEntry>, val attachments: List<WorkAttachment> = emptyList())

internal data class AttachmentFolder(val folders: List<String>, val files: List<WorkAttachment>) {
    val images = files.filter { it.isImage }
}

internal fun attachmentDirectories(attachments: List<WorkAttachment>): Map<String, AttachmentFolder> {
    val filesByFolder = attachments.groupBy { it.path.substringBeforeLast('/', "") }
    val children = mutableMapOf<String, MutableSet<String>>()
    for (folder in filesByFolder.keys) {
        var path = folder
        while (path.isNotEmpty()) {
            val parent = path.substringBeforeLast('/', "")
            if (!children.getOrPut(parent) { mutableSetOf() }.add(path.substringAfterLast('/'))) break
            path = parent
        }
    }
    val order = naturalNameOrder()
    return (children.keys + filesByFolder.keys).associateWith { folder ->
        AttachmentFolder(children[folder].orEmpty().sortedWith(order),
            filesByFolder[folder].orEmpty().sortedWith(compareBy(order) { it.name }))
    }
}

internal fun audioDirectory(tracks: List<Track>, root: String?, directory: String, extras: AttachmentFolder? = null): AudioDirectory {
    val folders = mutableSetOf<String>()
    val files = mutableListOf<AudioFileEntry>()
    val prefix = if (directory.isEmpty()) "" else "$directory/"
    for (track in tracks) {
        val path = track.relativeAudioPath(root)
        if (!path.startsWith(prefix)) continue
        val rest = path.removePrefix(prefix)
        if ('/' in rest) folders.add(rest.substringBefore('/')) else files.add(AudioFileEntry(rest, track))
    }
    val extraFolders = extras?.folders.orEmpty()
    if (files.isEmpty() && folders.isEmpty()) return AudioDirectory(extraFolders, emptyList(), extras?.files.orEmpty())
    val order = naturalNameOrder()
    val sortedFolders = if (folders.isEmpty()) extraFolders else (folders + extraFolders).sortedWith(order)
    return AudioDirectory(sortedFolders, files.sortedWith(compareBy(order) { it.name }), extras?.files.orEmpty())
}

internal fun naturalNameOrder(): Comparator<String> {
    val collator = Collator.getInstance()
    if (collator is RuleBasedCollator) collator.numericCollation = true
    return Comparator<String>(collator::compare).thenBy { it }
}

/** Track taps always use the selected file's siblings, even when launched from search. */
internal suspend fun PlaybackManager.playDirectoryTrack(
    context: Context, repository: LibraryRepository, workId: String, trackId: Long, explicitResume: Boolean = false,
) {
    val work = repository.getWorkById(workId) ?: return
    if (!work.allAudioFilesIndexed) repository.ensureAllAudioIndexed(context, workId)
    val tracks = repository.getTracksForWork(workId).first()
    val track = tracks.firstOrNull { it.id == trackId } ?: return
    val directory = track.relativeAudioPath(work.localPath).substringBeforeLast('/', "")
    // When short-file filtering was off, only probe the selected file if it has a position to resume.
    val selected = if ((track.durationMs ?: 0L) <= 0L && track.lastPositionMs > 0L &&
        (explicitResume || rememberProgress.value != false)) {
        val duration = withContext(Dispatchers.IO) { audioDurationMs(context, track.fileUri.toUri()) }
        track.copy(durationMs = duration)
    } else track
    val queue = audioDirectory(tracks, work.localPath, directory).files.map {
        if (it.track.id == trackId) selected else it.track
    }
    withContext(Dispatchers.Main.immediate) {
        playWork(work, queue, queue.indexOf(selected), if (explicitResume) selected.resumePositionMs else null)
    }
}

internal fun LazyListScope.audioDirectoryRows(
    work: Work, directory: String, displayDirectory: String, entries: AudioDirectory, indexFailed: Boolean, playingId: Long?, rememberProgress: Boolean,
    openFolder: (String) -> Unit, playFile: (Track) -> Unit, openAttachment: (WorkAttachment) -> Unit,
) {
    item(key = "directory-header") {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (displayDirectory.isNotEmpty()) {
                IconButton(onClick = { openFolder(directory.substringBeforeLast('/', "")) }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.work_parent_folder))
                }
            }
            Text(displayDirectory.ifEmpty { stringResource(R.string.work_audio_folder) },
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold)
        }
    }
    if (indexFailed) item { Text(stringResource(R.string.work_index_failed), style = MaterialTheme.typography.bodySmall) }
    item(key = "directory-subtitles:$directory") { WorkSubtitlePanel(work, entries.files) }
    items(entries.folders, key = { "dir:$directory/$it" }) { name ->
        AudioEntryRow(name, onClick = { openFolder(if (directory.isEmpty()) name else "$directory/$name") }) {
            Icon(Icons.Default.Folder, null, tint = MaterialTheme.colorScheme.primary)
        }
    }
    items(entries.attachments, key = { "attachment:${it.path}" }) { file ->
        AudioEntryRow(file.name, onClick = { openAttachment(file) },
            description = if (file.isImage) null else stringResource(R.string.open_other_app)) {
            Icon(if (file.isImage) Icons.Default.Image else Icons.Default.OpenInNew, null)
        }
    }
    items(entries.files, key = { it.track.id }) { file ->
        val track = file.track
        val active = playingId == track.id
        AudioEntryRow(file.name, onClick = { playFile(track) }, active = active,
            progress = track.resumePositionMs.takeIf { rememberProgress && it > 3000L },
            subtitled = track.subtitleUri != null) {
            Icon(if (active) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.MusicNote, null)
        }
    }
}

@Composable
private fun AudioEntryRow(name: String, onClick: () -> Unit, active: Boolean = false,
    description: String? = null, progress: Long? = null, subtitled: Boolean = false, icon: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(if (active) colors.primaryContainer else colors.surfaceContainerLow)
        .clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        icon()
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (description != null) Text(description, style = MaterialTheme.typography.labelSmall)
            if (progress != null) Text(stringResource(R.string.work_track_position, formatTime(progress)),
                style = MaterialTheme.typography.labelSmall, color = colors.primary)
        }
        if (subtitled) Icon(Icons.Default.Subtitles, stringResource(R.string.work_file_subtitles), Modifier.size(16.dp))
    }
    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
}

/** Older databases only recorded per-track positions; use that fallback until the next play. */
internal fun resumeTrackFor(tracks: List<Track>, savedId: Long?, activeId: Long?): Track? =
    tracks.firstOrNull { it.id == activeId && it.resumePositionMs > 0 }
        ?: if (savedId != null) tracks.firstOrNull { it.id == savedId }
        else tracks.lastOrNull { it.resumePositionMs > 0 }
