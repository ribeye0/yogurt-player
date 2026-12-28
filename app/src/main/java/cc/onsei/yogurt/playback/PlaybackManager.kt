package cc.onsei.yogurt.playback

import cc.onsei.yogurt.R
import java.io.File
import android.os.Process
import android.content.Intent
import android.content.pm.PackageManager
import androidx.media3.common.PlaybackException
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.UserPreferencesRepository
import cc.onsei.yogurt.translation.OfflineTranslation
import cc.onsei.yogurt.translation.TranslationNotifications
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.translation.SubtitleSource
import cc.onsei.yogurt.translation.ScriptSaveResult
import cc.onsei.yogurt.subtitle.readSuppliedSubtitles
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.CueTimeline
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

data class PlaybackPresence(val trackId: Long?, val playing: Boolean)

enum class PlaybackIssue { ACCESS, MISSING, DECODER, OTHER }

data class PlayerState(
    val isPlaying: Boolean = false,
    val currentWork: Work? = null,
    val currentTrack: Track? = null,
    val currentTrackIndex: Int = -1,
    val tracks: List<Track> = emptyList(),
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val cues: List<Cue> = emptyList(),
    val activeCueIndex: Int = -1,
    val subtitleReadFailed: Boolean = false,
    val audioFormatText: String? = null,
    val sleepTimerRemainingSeconds: Long? = null,
    val stopAfterCurrentTrack: Boolean = false,
    val issue: PlaybackIssue? = null,
    val playbackState: Int = Player.STATE_IDLE,
    val playbackMode: PlaybackMode = PlaybackMode.SEQUENTIAL,
)

/**
 * Manages audio playback via AndroidX Media3 [MediaController].
 * Connects to [PlaybackService], handles queue, subtitle parsing, breakpoint resume,
 * repeat modes, and privacy mode for system media notifications.
 */
class PlaybackManager(
    context: Context,
    private val preferencesRepo: UserPreferencesRepository,
    private val libraryRepo: LibraryRepository,
    val translation: OfflineTranslation,
    val translationNotifications: TranslationNotifications,
) {

    private val appContext = context.applicationContext
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var progressTickerJob: Job? = null


    private val _playerState = MutableStateFlow(PlayerState())
    val playerState: StateFlow<PlayerState> = _playerState.asStateFlow()

    val presence = playerState.map { PlaybackPresence(it.currentTrack?.id, it.isPlaying) }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, PlaybackPresence(null, false))

    private var suppliedCues: List<Cue> = emptyList()
    private var subtitleLoad: Job? = null
    private val progressWrites = Channel<Pair<Long, Long>>(Channel.UNLIMITED)
    val rememberProgress = preferencesRepo.isRememberProgress.stateIn(scope, SharingStarted.Eagerly, null)
    private var pendingPlay: Pair<String, () -> Unit>? = null
    private var deletingWork: String? = null

    private var timeline = CueTimeline(emptyList())

    private fun showCues(cues: List<Cue>) {
        val repeat = (appContext as cc.onsei.yogurt.YogurtApplication).cueRepeater
        if (timeline.cues !== cues) repeat.cue.value?.let { if (it !in cues) repeat.clear() }
        if (timeline !== cues && timeline.cues !== cues) timeline = cues as? CueTimeline ?: CueTimeline(cues)
        val state = _playerState.value
        _playerState.value = state.copy(cues = cues,
            activeCueIndex = timeline.activeAt(state.positionMs / 1000.0))
    }

    private var sleepTimerJob: Job? = null
    private var isPrivacyMode: Boolean = false
    private var lastSavedPositionMs = 0L
    private var lastSavedTrackId: Long? = null
    // A completed item stays at the end in the player, but resumes from zero in the library.
    private var completedMediaId: String? = null

    var controller: MediaController? = null
        private set

    private fun playWhenReady() {
        if (controller != null && rememberProgress.value != null) {
            val play = pendingPlay
            pendingPlay = null
            play?.second?.invoke()
        }
    }

    init {
        scope.launch {
            for ((id, pos) in progressWrites) {
                try {
                    libraryRepo.savePlaybackProgress(id, pos)
                } catch (e: android.database.SQLException) {
                    android.util.Log.w("Playback", "Could not save playback position", e)
                }
            }
        }
        scope.launch { rememberProgress.collect { playWhenReady() } }
        scope.launch { translation.state.collect {
            showCues(it.displayCues ?: suppliedCues)
        } }
        // Observe privacy mode changes and re-apply metadata if active
        scope.launch {
            preferencesRepo.isPrivacyMode.collect { privacy ->
                isPrivacyMode = privacy
                val mc = controller ?: return@collect
                val state = _playerState.value
                val work = state.currentWork ?: return@collect
                if (state.tracks.isNotEmpty()) {
                    val currentIdx = mc.currentMediaItemIndex
                    val currentPos = mc.currentPosition
                    val isCurrentlyPlaying = mc.isPlaying
                    val mediaItems = buildMediaItems(work, state.tracks, isPrivacyMode)
                    mc.setMediaItems(mediaItems, currentIdx, currentPos)
                    if (isCurrentlyPlaying) mc.play()
                }
            }
        }
    }

    private fun buildMediaItems(work: Work, tracks: List<Track>, privacy: Boolean): List<MediaItem> {
        return tracks.map { track ->
            val metadata = if (privacy) {
                MediaMetadata.Builder()
                    .setTitle(appContext.getString(R.string.privacy_playing))
                    .setArtist("Yogurt")
                    .setAlbumTitle("Yogurt")
                    .build()
            } else {
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(work.circleName ?: work.title)
                    .setAlbumTitle(work.title)
                    .apply {
                        work.coverUri?.let { setArtworkUri(Uri.parse(it)) }
                    }
                    .build()
            }
            MediaItem.Builder()
                .setMediaId(track.id.toString())
                .setUri(Uri.parse(track.fileUri))
                .setMediaMetadata(metadata)
                .build()
        }
    }

    fun setSleepTimer(minutes: Int?, fadeOutSeconds: Int = 30) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            sleepTimerJob = null
            _playerState.value = _playerState.value.copy(sleepTimerRemainingSeconds = null)
            controller?.volume = 1f
            return
        }

        // Cancel stop after track if explicit minutes timer is set
        _playerState.value = _playerState.value.copy(stopAfterCurrentTrack = false)

        sleepTimerJob = scope.launch {
            var totalSec = minutes * 60L
            while (totalSec > 0 && isActive) {
                _playerState.value = _playerState.value.copy(sleepTimerRemainingSeconds = totalSec)
                delay(1000)
                totalSec--

                // Smooth linear volume fade-out during the final fadeOutSeconds
                if (totalSec <= fadeOutSeconds) {
                    val vol = (totalSec.toFloat() / fadeOutSeconds.toFloat()).coerceIn(0f, 1f)
                    controller?.volume = vol
                }
            }

            if (isActive) {
                saveCurrentProgress()
                controller?.pause()
                controller?.volume = 1f
                _playerState.value = _playerState.value.copy(sleepTimerRemainingSeconds = null)
                sleepTimerJob = null
            }
        }
    }

    fun setStopAfterCurrentTrack(enabled: Boolean) {
        if (enabled) {
            sleepTimerJob?.cancel()
            sleepTimerJob = null
            controller?.volume = 1f
            _playerState.value = _playerState.value.copy(
                stopAfterCurrentTrack = true,
                sleepTimerRemainingSeconds = null,
            )
        } else {
            _playerState.value = _playerState.value.copy(stopAfterCurrentTrack = false)
        }
    }

    fun cyclePlaybackMode(): PlaybackMode {
        val mode = _playerState.value.playbackMode.next()
        _playerState.value = _playerState.value.copy(playbackMode = mode)
        controller?.repeatMode = mode.repeatMode
        return mode
    }

    @OptIn(UnstableApi::class)
    fun connect() {
        if (controllerFuture != null) return
        val sessionToken = SessionToken(
            appContext,
            ComponentName(appContext, PlaybackService::class.java)
        )
        val future = MediaController.Builder(appContext, sessionToken)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(disconnected: MediaController) {
                    if (controller === disconnected) {
                        _playerState.value = _playerState.value.copy(isPlaying = false)
                        controller = null
                        controllerFuture = null
                        stopProgressTicker()
                    }
                }
            }).buildAsync()
        controllerFuture = future

        future.addListener({
            if (controllerFuture !== future) return@addListener
            val mc = try { future.get() } catch (_: java.util.concurrent.ExecutionException) {
                controllerFuture = null
                return@addListener
            }
            controller = mc
            mc.repeatMode = _playerState.value.playbackMode.repeatMode
            mc.addListener(object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                        markCompleted(mc)
                        updateState(mc)
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updateState(mc)
                    if (isPlaying) {
                        startProgressTicker(mc)
                    } else {
                        stopProgressTicker()
                        saveCurrentProgress()
                    }
                }

                override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo, reason: Int) {
                    val completed = completedMediaId
                    completedMediaId = null
                    if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                        saveProgress(oldPosition.mediaItem, 0L)
                    } else if (oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId) {
                        // Replacing an ended queue must not restore its final timestamp.
                        if (oldPosition.mediaItem?.mediaId != completed) {
                            saveProgress(oldPosition.mediaItem, oldPosition.positionMs)
                        }
                    } else if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                        saveProgress(newPosition.mediaItem, newPosition.positionMs)
                    }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val state = _playerState.value
                    val index = state.tracks.indexOfFirst { it.id.toString() == mediaItem?.mediaId }
                    val track = state.tracks.getOrNull(index)
                    val pause = state.stopAfterCurrentTrack && reason in setOf(
                        Player.MEDIA_ITEM_TRANSITION_REASON_AUTO, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                    _playerState.value = state.copy(currentTrack = track, currentTrackIndex = index,
                        positionMs = mc.currentPosition, audioFormatText = audioFormatText(track?.fileUri),
                        stopAfterCurrentTrack = state.stopAfterCurrentTrack && !pause)
                    if (state.currentTrack != track) loadSubtitles(track)
                    if (pause) mc.pause()
                    updateState(mc)
                }

                override fun onPlayerError(error: PlaybackException) {
                    updateState(mc)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) markCompleted(mc)
                    updateState(mc)
                }

                override fun onRepeatModeChanged(repeatMode: Int) {
                    val state = _playerState.value
                    _playerState.value = state.copy(playbackMode = state.playbackMode.withRepeatMode(repeatMode))
                }

                override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                    _playerState.value = _playerState.value.copy(
                        playbackSpeed = playbackParameters.speed
                    )
                }
            })
            updateState(mc)
            playWhenReady()
        }, appContext.mainExecutor)
    }

    fun disconnect() {
        saveCurrentProgress()
        stopProgressTicker()
        pendingPlay = null
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
    }

    fun playWork(
        work: Work,
        tracks: List<Track>,
        startIndex: Int = 0,
        startPositionMs: Long? = 0L,
    ) {
        if (tracks.isEmpty() || work.id == deletingWork) return
        val mc = controller
        if (mc == null || rememberProgress.value == null) {
            pendingPlay = work.id to { playWork(work, tracks, startIndex, startPositionMs) }
            connect()
            return
        }

        val mediaItems = buildMediaItems(work, tracks, isPrivacyMode)

        val safeIndex = startIndex.coerceIn(0, tracks.size - 1)
        val initialTrack = tracks[safeIndex]
        val position = startPositionMs ?: initialTrack.resumePositionMs.takeIf {
            rememberProgress.value == true && it > 3000L
        } ?: 0L

        _playerState.value = _playerState.value.copy(
            issue = null,
            currentWork = work,
            currentTrack = initialTrack,
            positionMs = position.coerceAtLeast(0L),
            currentTrackIndex = safeIndex,
            tracks = tracks,
            audioFormatText = audioFormatText(initialTrack.fileUri),
        )

        translation.playbackPositionMs = position
        loadSubtitles(initialTrack)

        val startPos = if (position > 0L) position else C.TIME_UNSET
        mc.setMediaItems(mediaItems, safeIndex, startPos)
        mc.repeatMode = _playerState.value.playbackMode.repeatMode
        mc.prepare()
        mc.play()
    }

    /** Called on Main only after the repository has validated the target and its permissions. */
    internal fun detachDeletingWork(id: String) {
        deletingWork = id
        if (pendingPlay?.first == id) pendingPlay = null
        val state = playerState.value
        if (state.currentTrack?.workId == id) controller?.pause()
        removeExcludedTracks(state.tracks.filter { it.workId == id }.mapTo(mutableSetOf()) { it.id })
    }

    internal fun finishWorkDeletion(id: String) {
        if (deletingWork == id) deletingWork = null
    }

    internal fun removeExcludedTracks(ids: Set<Long>) {
        if (ids.isEmpty()) return
        val mc = controller
        val before = _playerState.value
        val kept = before.tracks.filterNot { it.id in ids }
        if (kept.size == before.tracks.size) return
        if (kept.isEmpty()) {
            mc?.clearMediaItems()
            _playerState.value = _playerState.value.copy(currentWork = null, currentTrack = null,
                currentTrackIndex = -1, tracks = emptyList())
            loadSubtitles(null)
        } else {
            _playerState.value = before.copy(tracks = kept, currentTrackIndex = kept.indexOfFirst { it.id == before.currentTrack?.id })
            for (index in (mc?.mediaItemCount ?: 0) - 1 downTo 0) {
                if (mc != null && mc.getMediaItemAt(index).mediaId.toLongOrNull() in ids) mc.removeMediaItem(index)
            }
        }
    }

    fun togglePlayPause() {
        val mc = controller ?: return
        if (mc.isPlaying) {
            saveCurrentProgress()
            mc.pause()
        } else {
            if (mc.playerError != null) mc.prepare()
            if (mc.playbackState == Player.STATE_ENDED || isCompleted(mc)) mc.seekTo(0L)
            mc.play()
        }
    }

    fun seekTo(positionMs: Long) {
        val mc = controller ?: return
        mc.seekTo(positionMs)
        val state = _playerState.value
        val cueIndex = timeline.activeAt(positionMs / 1000.0)
        _playerState.value = state.copy(positionMs = positionMs, activeCueIndex = cueIndex)
        saveCurrentProgress(positionMs)
    }

    fun seekForward(stepMs: Long = 10_000L) {
        val mc = controller ?: return
        seekTo((mc.currentPosition + stepMs).coerceAtMost(mc.duration.coerceAtLeast(0L)))
    }

    fun seekBack(stepMs: Long = 10_000L) {
        val mc = controller ?: return
        seekTo((mc.currentPosition - stepMs).coerceAtLeast(0L))
    }

    fun seekForward10s() = seekForward(10_000L)

    fun seekBack10s() = seekBack(10_000L)

    fun skipToNext() {
        val mc = controller ?: return
        if (mc.hasNextMediaItem()) {
            saveCurrentProgress()
            mc.seekToNextMediaItem()
        }
    }

    fun skipToPrevious() {
        val mc = controller ?: return
        saveCurrentProgress()
        if (mc.currentPosition > 3000) {
            mc.seekTo(0)
        } else if (mc.hasPreviousMediaItem()) {
            mc.seekToPreviousMediaItem()
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val mc = controller ?: return
        mc.playbackParameters = PlaybackParameters(speed)
    }

    private fun isCompleted(mc: MediaController): Boolean =
        completedMediaId != null && completedMediaId == mc.currentMediaItem?.mediaId

    private fun markCompleted(mc: MediaController) {
        val item = mc.currentMediaItem ?: return
        if (isCompleted(mc)) return
        completedMediaId = item.mediaId
        saveProgress(item, 0L)
        if (_playerState.value.stopAfterCurrentTrack) setStopAfterCurrentTrack(false)
    }

    private fun saveCurrentProgress(overridePositionMs: Long? = null) {
        val mc = controller ?: return
        if (mc.playerError != null || mc.playbackState == Player.STATE_ENDED || isCompleted(mc)) return
        saveProgress(mc.currentMediaItem, overridePositionMs ?: mc.currentPosition)
    }

    private fun saveProgress(item: MediaItem?, pos: Long) {
        val id = item?.mediaId?.toLongOrNull() ?: return
        if (rememberProgress.value != true || pos < 0) return
        lastSavedPositionMs = pos
        lastSavedTrackId = id
        progressWrites.trySend(id to pos)
    }

    internal fun editScript(expected: List<Cue>, changes: Map<Int, String>, done: (ScriptSaveResult) -> Unit) {
        val state = playerState.value
        val track = state.currentTrack
        if (track == null || state.cues != expected) return done(ScriptSaveResult.FAILED)
        translation.editScript(track, translation.state.value, expected, changes, { suppliedCues }, { updated ->
            suppliedCues = updated
            if (translation.state.value.source == SubtitleSource.SUPPLIED) showCues(updated)
        }, done)
    }

    private fun loadSubtitles(track: Track?) {
        subtitleLoad?.cancel()
        suppliedCues = emptyList()
        _playerState.value = _playerState.value.copy(subtitleReadFailed = false)
        translation.attach(track)
        showCues(translation.state.value.displayCues ?: suppliedCues)
        val subUriStr = track?.subtitleUri ?: return
        subtitleLoad = scope.launch {
            val cues = withContext(Dispatchers.IO) {
                try {
                    val uri = Uri.parse(subUriStr)
                    appContext.contentResolver.openInputStream(uri)?.use {
                        readSuppliedSubtitles(it)
                    }?.let { translation.suppliedRevisions(track, it) }
                } catch (e: Exception) {
                    null
                }
            }
            suppliedCues = cues.orEmpty()
            _playerState.value = _playerState.value.copy(subtitleReadFailed = cues == null)
            if (translation.state.value.source == SubtitleSource.SUPPLIED) showCues(suppliedCues)
        }
    }

    private fun startProgressTicker(mc: MediaController) {
        progressTickerJob?.cancel()
        progressTickerJob = scope.launch {
            while (isActive) {
                updatePosition(mc)
                delay(200)
            }
        }
    }

    private fun stopProgressTicker() {
        progressTickerJob?.cancel()
        progressTickerJob = null
    }

    private fun updatePosition(mc: MediaController) {
        val pos = mc.currentPosition
        translation.playbackPositionMs = pos
        val dur = if (mc.duration != C.TIME_UNSET) mc.duration else 0L
        val activeCue = timeline.activeAt(pos / 1000.0)

        _playerState.value = _playerState.value.copy(
            positionMs = pos,
            durationMs = dur,
            activeCueIndex = activeCue,
        )

        val track = _playerState.value.currentTrack
        if (track != null && (abs(pos - lastSavedPositionMs) >= 5000L || track.id != lastSavedTrackId)) {
            saveCurrentProgress(pos)
        }
    }

    private fun playbackIssue(error: PlaybackException, track: Track?): PlaybackIssue {
        val uri = track?.let { Uri.parse(it.fileUri) }
        if (uri?.scheme == "content" && appContext.checkUriPermission(uri, Process.myPid(),
                Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) !=
            PackageManager.PERMISSION_GRANTED) return PlaybackIssue.ACCESS
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlaybackIssue.ACCESS
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> PlaybackIssue.MISSING
            in 3000..4999 -> PlaybackIssue.DECODER
            else -> PlaybackIssue.OTHER
        }
    }

    suspend fun rescanAndRetry(track: Track): Boolean {
        val before = playerState.value
        val work = before.currentWork ?: return false
        if (before.currentTrack?.id != track.id) return false
        val root = libraryRepo.getWorkById(work.id)?.localPath ?: return false
        val refreshed = if (root.startsWith("content:")) libraryRepo.importFromFolder(appContext, Uri.parse(root))
            else libraryRepo.importFromDirectory(appContext, File(root))
        if (refreshed.isFailure) return false
        val indexed = libraryRepo.getTracksForWork(work.id).first().associateBy { it.id }
        val queue = before.tracks.mapNotNull { indexed[it.id] }
        val index = queue.indexOfFirst { it.id == track.id }
        if (index < 0 || playerState.value.currentTrack?.id != track.id) return false
        playWork(refreshed.getOrThrow(), queue, index, before.positionMs)
        return true
    }

    private fun updateState(mc: MediaController) {
        val issue = mc.playerError?.let { playbackIssue(it, _playerState.value.currentTrack) }
        val dur = if (mc.duration != C.TIME_UNSET) mc.duration else 0L
        val pos = when {
            isCompleted(mc) && dur > 0 -> dur
            issue != null && mc.currentPosition == 0L -> _playerState.value.positionMs
            else -> mc.currentPosition
        }
        translation.playbackPositionMs = pos
        val activeCue = timeline.activeAt(pos / 1000.0)

        _playerState.value = _playerState.value.copy(
            isPlaying = mc.isPlaying,
            positionMs = pos,
            durationMs = dur,
            activeCueIndex = activeCue,
            playbackState = mc.playbackState,
            issue = issue,
            playbackSpeed = mc.playbackParameters.speed,
        )
    }
}

internal fun audioFormatText(uri: String?): String? {
    if (uri == null) return null
    val ext = uri.substringAfterLast('.', "").substringBefore('?').uppercase()
    return when (ext) {
        "WAV" -> "WAV (Lossless)"
        "FLAC" -> "FLAC (Hi-Res)"
        "MP3" -> "MP3"
        "M4A", "AAC" -> "AAC"
        "OGG" -> "OGG"
        "OPUS" -> "Opus"
        else -> ext.takeIf { it.isNotBlank() }
    }
}
