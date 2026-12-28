package cc.onsei.yogurt.ui.player

import cc.onsei.yogurt.ui.theme.AlbumPlaceholder

import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.foundation.combinedClickable
import android.app.Activity
import android.widget.Toast
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.SubtitleAppearance
import cc.onsei.yogurt.data.repository.SubtitleTextSize
import cc.onsei.yogurt.data.repository.SeekIntervals
import cc.onsei.yogurt.translation.SubtitleSource
import cc.onsei.yogurt.translation.TranslationPhase
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import kotlinx.coroutines.launch
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.playback.PlaybackMode
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.playback.PlaybackManager
import cc.onsei.yogurt.ui.theme.YogurtPrimaryDark
import coil.compose.AsyncImage
import java.util.Locale
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NowPlayingScreen(
    onDismiss: () -> Unit,
    onShowTrackInDirectory: (Track) -> Unit,
    playbackManager: PlaybackManager = YogurtApplication.instance.playbackManager,
) {
    val haptic = LocalHapticFeedback.current
    val state by playbackManager.playerState.collectAsState()
    val preferencesRepo = YogurtApplication.instance.preferencesRepository
    val followTranscript by preferencesRepo.followTranscript.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val isAmbientGlow by preferencesRepo.isAmbientGlow.collectAsState(initial = true)
    val isKeepScreenOn by preferencesRepo.isKeepScreenOn.collectAsState(initial = false)
    val appearance by preferencesRepo.subtitleAppearance.collectAsState(initial = SubtitleAppearance())
    val intervals by preferencesRepo.seekIntervals.collectAsState(initial = SeekIntervals())

    val context = LocalContext.current
    val activity = context as? Activity
    DisposableEffect(isKeepScreenOn) {
        if (isKeepScreenOn) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    var isReadingMode by remember { mutableStateOf(false) }
    var showTrackListSheet by remember { mutableStateOf(false) }
    var showSleepTimerSheet by remember { mutableStateOf(false) }
    var showAdjustments by rememberSaveable { mutableStateOf(false) }
    var showEqualizer by rememberSaveable { mutableStateOf(false) }
    if (showAdjustments) PlaybackAdjustmentSheet(state.playbackSpeed, onSpeed = {
        playbackManager.setPlaybackSpeed(it)
        showAdjustments = false
    }, onEqualizer = {
        showAdjustments = false
        showEqualizer = true
    }, onDismiss = { showAdjustments = false })
    if (showEqualizer) EqualizerSheet { showEqualizer = false }

    val repeater = YogurtApplication.instance.cueRepeater
    val repeatedCue by repeater.cue.collectAsState()
    val track = state.currentTrack
    val work = state.currentWork
    val toggleDesktopSubtitles = rememberDesktopSubtitleToggle()
    val pickSubtitle = rememberManualSubtitlePicker(playbackManager.translation)
    var showTranslation by rememberSaveable(track?.id) { mutableStateOf(false) }
    val subtitleState by playbackManager.translation.state.collectAsState()
    val job by playbackManager.translation.batch.state.collectAsState()
    val translation = remember(subtitleState, job, track?.id) {
        if (track != null && subtitleState.selected && subtitleState.phase == TranslationPhase.IDLE &&
            job.currentTrackId == track.id && job.covers(track, subtitleState.task)) {
            subtitleState.copy(phase = if (subtitleState.completed == 0 && job.windowsTotal == 0)
                TranslationPhase.PREPARING else TranslationPhase.TRANSLATING)
        } else subtitleState
    }
    val captionsHidden = translation.source == SubtitleSource.HIDDEN
    LaunchedEffect(captionsHidden) { if (captionsHidden) isReadingMode = false }
    if (showTranslation && track != null) {
        TranslationSheet(playbackManager.translation, playbackManager.translationNotifications, track, pickSubtitle, toggleDesktopSubtitles,
            work = work, previewCue = state.cues.getOrNull(state.activeCueIndex)?.text) { showTranslation = false }
    }

    // Intercept back navigation when player is expanded
    BackHandler(enabled = true) {
        if (isReadingMode) {
            isReadingMode = false
        } else {
            onDismiss()
        }
    }

    Box(modifier = Modifier.fillMaxSize().swipeDownToCollapse(onDismiss)) {
        PlayerBackdrop(work?.coverUri, isAmbientGlow)

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Column(Modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Top))) {
                    Box(Modifier.fillMaxWidth().height(8.dp), contentAlignment = Alignment.Center) {
                        Spacer(Modifier.size(width = 36.dp, height = 4.dp).testTag("player-drag-handle")
                            .background(Color.White.copy(alpha = 0.35f), CircleShape))
                    }
                    TopAppBar(
                        title = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = work?.title ?: "Yogurt",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (work?.circleName != null) {
                                    Text(
                                        text = work.circleName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.White.copy(alpha = 0.70f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onDismiss) {
                                Icon(
                                    Icons.Default.KeyboardArrowDown,
                                    contentDescription = stringResource(R.string.player_close),
                                    tint = Color.White
                                )
                            }
                        },
                        actions = {
                            // Sleep Timer button with live remaining time or stop-after-track badge
                            IconButton(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showSleepTimerSheet = true
                            }) {
                                if (state.sleepTimerRemainingSeconds != null) {
                                    val remaining = state.sleepTimerRemainingSeconds!!
                                    val mins = remaining / 60
                                    val secs = remaining % 60
                                    Surface(
                                        color = Color.White.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(Dp.Hairline, Color.White.copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                Icons.Default.Bedtime,
                                                contentDescription = stringResource(R.string.sleep_timer),
                                                modifier = Modifier.size(14.dp),
                                                tint = YogurtPrimaryDark
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }
                                } else if (state.stopAfterCurrentTrack) {
                                    Surface(
                                        color = Color.White.copy(alpha = 0.18f),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(Dp.Hairline, Color.White.copy(alpha = 0.35f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                Icons.Default.Bedtime,
                                                contentDescription = stringResource(R.string.sleep_timer),
                                                modifier = Modifier.size(14.dp),
                                                tint = YogurtPrimaryDark
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = stringResource(R.string.player_single_track),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }
                                } else {
                                    Icon(
                                        Icons.Default.Bedtime,
                                        contentDescription = stringResource(R.string.sleep_timer),
                                        tint = Color.White.copy(alpha = 0.85f)
                                    )
                                }
                            }

                            IconButton(onClick = { showTranslation = true }, enabled = track != null) {
                                Icon(Icons.Default.Subtitles, stringResource(R.string.translation_title), tint = Color.White)
                            }
                            IconButton(onClick = { isReadingMode = !isReadingMode }, enabled = !captionsHidden) {
                                Icon(
                                    Icons.Default.MenuBook,
                                    contentDescription = stringResource(R.string.player_script),
                                    tint = if (isReadingMode) YogurtPrimaryDark else Color.White.copy(alpha = 0.85f),
                                )
                            }
                        },
                        expandedHeight = 56.dp,
                        windowInsets = TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Horizontal),
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            navigationIconContentColor = Color.White,
                            titleContentColor = Color.White,
                            actionIconContentColor = Color.White,
                        )
                    )
                }
            }
        ) { innerPadding ->
            PlayerBody(
                modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 24.dp),
                media = {
                    if (state.issue != null && track != null) {
                        PlaybackRecovery(track, state.issue!!, playbackManager)
                    }
                    if (track != null && track.subtitleUri == null && translation.manual == null && !translation.running &&
                        translation.completed == 0 && translation.phase != TranslationPhase.COMPLETE) {
                        TranslationStatusButton(onClick = { showTranslation = true }, label = R.string.subtitle_generation)
                    }
                    if ((state.subtitleReadFailed && translation.source == SubtitleSource.SUPPLIED) ||
                        (translation.manualReadFailed && translation.source == SubtitleSource.MANUAL)) {
                        TranslationStatusButton(onClick = { showTranslation = true }, label = R.string.subtitle_read_error)
                    }
                    // Main content: either Cover+Subtitle snippet OR Full Script reader
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isReadingMode && !captionsHidden) {
                            key(track?.id, track?.fileUri, translation.source, translation.task, translation.manual?.fingerprint) {
                                followTranscript?.let { follow ->
                                    ScriptReaderView(state.cues, state.activeCueIndex, follow,
                                        size = appearance.player,
                                        onFollowChange = { enabled -> scope.launch { preferencesRepo.setFollowTranscript(enabled) } },
                                        editor = track?.let { rememberScriptEditor(it, playbackManager, repeater, translation, job) },
                                        onLoop = { cue -> track?.let { repeater.repeat(it.id, cue) } },
                                        onCueClick = { cue -> repeater.clear(); playbackManager.seekTo((cue.startSeconds * 1000).roundToLong()) })
                                }
                            }
                        } else {
                            CoverAndSnippetView(
                                coverUri = work?.coverUri,
                                trackTitle = track?.title ?: stringResource(R.string.player_no_track),
                                trackIndex = state.currentTrackIndex,
                                totalTracks = state.tracks.size,
                                audioFormatText = state.audioFormatText,
                                captionsHidden = captionsHidden,
                                size = appearance.player,
                                currentCueText = state.cues.getOrNull(state.activeCueIndex)?.text,
                                machineSubtitles = translation.selected && (translation.running || translation.cues.isNotEmpty()),
                                onSnippetClick = { isReadingMode = true },
                            )
                        }
                    }
                },
            ) {
                Spacer(modifier = Modifier.height(8.dp))

                if (repeatedCue != null) {
                    TextButton(onClick = repeater::clear) {
                        Text(stringResource(R.string.stop_cue_loop), color = Color.White)
                    }
                }
                // Seek Bar
                var isUserDragging by remember { mutableStateOf(false) }
                var dragPositionMs by remember { mutableFloatStateOf(0f) }

                val currentSliderPosition = if (isUserDragging) {
                    dragPositionMs
                } else {
                    state.positionMs.toFloat().coerceAtMost(state.durationMs.toFloat().coerceAtLeast(1f))
                }

                val showTimeline = !captionsHidden && (translation.running || (translation.selected &&
                    (translation.completed > 0 || translation.phase == TranslationPhase.COMPLETE)))
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Slider(
                            value = currentSliderPosition,
                            onValueChange = {
                                isUserDragging = true
                                dragPositionMs = it
                            },
                            onValueChangeFinished = {
                                playbackManager.seekTo(dragPositionMs.toLong())
                                isUserDragging = false
                            },
                            valueRange = 0f..state.durationMs.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = Color.White,
                                inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (showTimeline) {
                            SubtitleTimeline(translation, currentSliderPosition.toLong(), state.durationMs)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = formatTime(if (isUserDragging) dragPositionMs.toLong() else state.positionMs),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.70f),
                        )
                        if (showTimeline) {
                            SubtitleTimelineLabel(translation, currentSliderPosition.toLong(), state.durationMs,
                                modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        }
                        Text(
                            text = formatTime(state.durationMs),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.70f),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Auxiliary Controls Row: Playback Mode, Speed, Tracklist
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val mode = state.playbackMode
                    var modeToast by remember { mutableStateOf<Toast?>(null) }
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val next = playbackManager.cyclePlaybackMode()
                        modeToast?.cancel()
                        modeToast = Toast.makeText(context, next.labelRes(), Toast.LENGTH_SHORT).also { it.show() }
                    }) {
                        Icon(
                            imageVector = when (mode) {
                                PlaybackMode.REPEAT_ONE -> Icons.Default.RepeatOne
                                PlaybackMode.PAUSE_AFTER_TRACK -> Icons.Default.PauseCircleOutline
                                else -> Icons.Default.Repeat
                            },
                            contentDescription = stringResource(mode.labelRes()),
                            tint = when (mode) {
                                PlaybackMode.SEQUENTIAL, PlaybackMode.PAUSE_AFTER_TRACK -> Color.White.copy(alpha = 0.35f)
                                PlaybackMode.REPEAT_ALL -> Color.White
                                PlaybackMode.REPEAT_ONE -> YogurtPrimaryDark
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Surface(
                        color = Color.White.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(Dp.Hairline, Color.White.copy(alpha = 0.25f)),
                        modifier = Modifier.clickable(onClickLabel = stringResource(R.string.eq_playback_adjustments)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            showAdjustments = true
                        }
                    ) {
                        Text(
                            text = "${state.playbackSpeed}×",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }

                    // Tracklist Button
                    IconButton(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        showTrackListSheet = true
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.FormatListBulleted,
                            contentDescription = stringResource(R.string.player_queue),
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Hero Playback Controls Row (Salt Player Centerpiece)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Previous
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            playbackManager.skipToPrevious()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = stringResource(R.string.player_previous),
                            tint = Color.White,
                            modifier = Modifier.size(34.dp),
                        )
                    }

                    SeekSecondsButton(intervals.back, forward = false) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        playbackManager.seekBack(intervals.back * 1000L)
                    }

                    // Play / Pause - Salt Player Centerpiece
                    FilledIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            playbackManager.togglePlayPause()
                        },
                        modifier = Modifier.size(72.dp),
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF131318),
                        )
                    ) {
                        Icon(
                            imageVector = if (state.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (state.isPlaying) stringResource(R.string.player_pause) else stringResource(R.string.player_play),
                            modifier = Modifier.size(40.dp),
                        )
                    }

                    SeekSecondsButton(intervals.forward, forward = true) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        playbackManager.seekForward(intervals.forward * 1000L)
                    }

                    // Next
                    IconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            playbackManager.skipToNext()
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = stringResource(R.string.player_next),
                            tint = Color.White,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }

            // SaltUI Tracklist Modal Bottom Sheet
            if (showTrackListSheet) {
                val sheetState = rememberModalBottomSheetState()
                ModalBottomSheet(
                    onDismissRequest = { showTrackListSheet = false },
                    sheetState = sheetState,
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(bottom = 32.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = stringResource(R.string.player_queue),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = stringResource(R.string.track_count, state.tracks.size),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (track != null && work != null) {
                            TextButton(onClick = {
                                showTrackListSheet = false
                                onShowTrackInDirectory(track)
                            }) {
                                Icon(Icons.Default.FolderOpen, null, Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.player_show_track_folder))
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                width = Dp.Hairline,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                                itemsIndexed(state.tracks) { index, t ->
                                    val isCurrent = index == state.currentTrackIndex
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                work?.let {
                                                    playbackManager.playWork(it, state.tracks, index)
                                                }
                                                showTrackListSheet = false
                                            }
                                            .then(
                                                if (isCurrent) Modifier.background(
                                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                                                ) else Modifier
                                            )
                                            .padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (isCurrent) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.VolumeUp,
                                                contentDescription = stringResource(R.string.player_playing),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        } else {
                                            Text(
                                                text = String.format(Locale.US, "%02d", index + 1),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                modifier = Modifier.width(24.dp),
                                            )
                                        }

                                        Spacer(modifier = Modifier.width(12.dp))

                                        Text(
                                            text = t.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                            color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )

                                        if (t.subtitleUri != null) {
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Icon(
                                                Icons.Default.Subtitles,
                                                contentDescription = stringResource(R.string.work_file_subtitles),
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                            )
                                        }
                                    }

                                    if (index < state.tracks.size - 1) {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(start = 52.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                            thickness = Dp.Hairline,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Sleep Timer Modal Bottom Sheet
            if (showSleepTimerSheet) {
                SleepTimerBottomSheet(
                    remainingSeconds = state.sleepTimerRemainingSeconds,
                    stopAfterCurrentTrack = state.stopAfterCurrentTrack,
                    onSetTimer = { mins -> playbackManager.setSleepTimer(mins) },
                    onToggleStopAfterTrack = { enabled -> playbackManager.setStopAfterCurrentTrack(enabled) },
                    onDismiss = { showSleepTimerSheet = false },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimerBottomSheet(
    remainingSeconds: Long?,
    stopAfterCurrentTrack: Boolean,
    onSetTimer: (Int?) -> Unit,
    onToggleStopAfterTrack: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 36.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 16.dp)
            ) {
                Icon(
                    Icons.Default.Bedtime,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.sleep_timer),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }

            // Active status card if countdown or stopAfterTrack is on
            if (remainingSeconds != null || stopAfterCurrentTrack) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (stopAfterCurrentTrack) stringResource(R.string.sleep_until_track) else stringResource(R.string.sleep_counting),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            if (remainingSeconds != null) {
                                val mins = remainingSeconds / 60
                                val secs = remainingSeconds % 60
                                Text(
                                    text = String.format(Locale.getDefault(), "%02d:%02d", mins, secs),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Text(
                                    text = stringResource(R.string.sleep_stop_at_end),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSetTimer(null)
                                onToggleStopAfterTrack(false)
                                onDismiss()
                            }
                        ) {
                            Text(stringResource(R.string.sleep_cancel))
                        }
                    }
                }
            }

            // SaltUI Grouped Column for Smart Stop
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleStopAfterTrack(!stopAfterCurrentTrack)
                            if (!stopAfterCurrentTrack) {
                                onSetTimer(null)
                            }
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.sleep_stop_at_end),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.sleep_stop_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = stopAfterCurrentTrack,
                        onCheckedChange = { checked ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onToggleStopAfterTrack(checked)
                            if (checked) {
                                onSetTimer(null)
                            }
                            onDismiss()
                        }
                    )
                }
            }

            // SaltUI Grouped Column for Preset Timer Options
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(Dp.Hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    val options = listOf(
                        15 to stringResource(R.string.time_minutes, 15),
                        30 to stringResource(R.string.time_minutes, 30),
                        45 to stringResource(R.string.time_minutes, 45),
                        60 to stringResource(R.string.time_minutes, 60),
                        90 to stringResource(R.string.time_minutes, 90),
                    )
                    options.forEachIndexed { index, (mins, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleStopAfterTrack(false)
                                    onSetTimer(mins)
                                    onDismiss()
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                            )
                        }

                        if (index < options.size - 1) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                                thickness = Dp.Hairline
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Smooth linear volume fade-out explanation
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.sleep_fade_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
internal fun SeekSecondsButton(seconds: Int, forward: Boolean, tint: Color = Color.White, onClick: () -> Unit) {
    val label = stringResource(if (forward) R.string.player_forward_seconds else R.string.player_back_seconds, seconds)
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Column(Modifier.clearAndSetSemantics { contentDescription = label },
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(if (forward) Icons.Default.RotateRight else Icons.Default.RotateLeft, null,
                modifier = Modifier.size(24.dp), tint = tint)
            Text(seconds.toString(), style = MaterialTheme.typography.labelMedium, color = tint)
        }
    }
}

@Composable
private fun PlayerBody(
    modifier: Modifier,
    media: @Composable ColumnScope.() -> Unit,
    controls: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier) {
        if (maxWidth >= 600.dp && maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).fillMaxHeight(), content = media)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), content = controls)
            }
        } else {
            // In a short multi-window viewport, allow scrolling to the controls.
            val lineHeight = with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() }
            val minimum = 424.dp + lineHeight * 3
            val body = if (maxHeight < minimum) {
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).height(minimum)
            } else Modifier.fillMaxSize()
            Column(body, horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, content = media)
                controls()
            }
        }
    }
}

@Composable
private fun CoverAndSnippetView(
    coverUri: String?,
    trackTitle: String,
    trackIndex: Int,
    totalTracks: Int,
    audioFormatText: String?,
    currentCueText: String?,
    machineSubtitles: Boolean,
    captionsHidden: Boolean,
    size: SubtitleTextSize,
    onSnippetClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Measure the subtitle card first. Artwork and metadata share what remains.
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val coverWidth = minOf(maxWidth * 0.82f, maxHeight * 4 / 3)
                if (coverWidth > 0.dp) {
                    Box(Modifier.width(coverWidth).aspectRatio(4f / 3f).clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                        if (coverUri != null) {
                            AsyncImage(model = coverUri, contentDescription = stringResource(R.string.player_cover),
                                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            AlbumPlaceholder(base = Color(0xFF252730), ink = YogurtPrimaryDark)
                        }
                    }
                }
            }
            // Track title & number
            Text(
                text = trackTitle,
                modifier = Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = 0.9f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 6.dp),
            ) {
                if (totalTracks > 0) {
                    Text(
                        text = stringResource(R.string.player_track_index, trackIndex + 1, totalTracks),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.65f),
                    )
                }
                if (audioFormatText != null) {
                    Surface(
                        color = Color.White.copy(alpha = 0.15f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(Dp.Hairline, Color.White.copy(alpha = 0.25f)),
                    ) {
                        Text(
                            text = audioFormatText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        if (!captionsHidden) {
            Spacer(modifier = Modifier.height(16.dp))
            PlayerCaption(currentCueText, machineSubtitles, size, onSnippetClick)
        }
    }
}

@Composable
internal fun PlayerCaption(text: String?, generated: Boolean, size: SubtitleTextSize = SubtitleTextSize.STANDARD, onClick: () -> Unit) {
    val style = MaterialTheme.typography.bodyLarge.withSubtitleSize(size)
    val lineHeight = with(LocalDensity.current) { style.lineHeight.toDp() }
    val source = if (generated) stringResource(R.string.translation_machine) else null
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().semantics { if (source != null) stateDescription = source },
        shape = RoundedCornerShape(18.dp),
        color = Color.Black.copy(alpha = 0.40f),
        border = BorderStroke(Dp.Hairline, Color.White.copy(alpha = 0.17f)),
    ) {
        // Reserve space on the container. A Text with minLines would put a lone
        // caption on the first baseline of a two-line box.
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)
                .heightIn(min = lineHeight * 2, max = lineHeight * 5),
            contentAlignment = Alignment.Center,
        ) {
            key(text) {
                Text(
                    text = text ?: stringResource(R.string.player_open_script),
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    style = style,
                    textAlign = TextAlign.Center,
                    fontWeight = if (text != null) FontWeight.Medium else FontWeight.Normal,
                    color = Color.White.copy(alpha = if (text != null) 1f else 0.84f),
                )
            }
        }
    }
}

@Composable
internal fun ScriptReaderView(
    cues: List<Cue>,
    activeCueIndex: Int,
    followPlayback: Boolean,
    onFollowChange: (Boolean) -> Unit,
    size: SubtitleTextSize = SubtitleTextSize.STANDARD,
    onLoop: ((Cue) -> Unit)? = null,
    editor: ScriptEditor? = null,
    onCueClick: (Cue) -> Unit,
) {
    var searching by rememberSaveable { mutableStateOf(false) }
    if (searching) {
        TranscriptSearch(cues, onClose = { searching = false }, onCueClick = { cue ->
            onCueClick(cue)
            searching = false
        })
        return
    }
    var actionKey by rememberSaveable { mutableStateOf<String?>(null) }
    val actionIndex = actionKey?.let { cues.findRow(it) } ?: -1
    val context = androidx.compose.ui.platform.LocalContext.current
    var replacing by rememberSaveable { mutableStateOf(false) }
    if (actionIndex in cues.indices) {
        ScriptLineActions(cues, actionIndex, editor, onLoop) { actionKey = null }
    }
    if (replacing && editor != null) {
        FindReplaceDialog(cues, editor) { replacing = false }
    }
    var jumpRequest by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { searching = true }, enabled = cues.isNotEmpty()) {
                Icon(Icons.Filled.Search, stringResource(R.string.search_transcript), tint = Color.White)
            }
            if (editor != null) IconButton(onClick = {
                if (editor.canEdit(context)) replacing = true
            }, enabled = cues.isNotEmpty()) {
                Icon(Icons.Filled.FindReplace, stringResource(R.string.script_find_replace), tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (!followPlayback && cues.isNotEmpty()) {
                val enabled = activeCueIndex in cues.indices
                IconButton(onClick = { jumpRequest++ }, enabled = enabled) {
                    Icon(Icons.Filled.MyLocation, stringResource(R.string.script_current_line),
                        tint = Color.White.copy(alpha = if (enabled) 1f else 0.5f))
                }
            }
            Surface(
                checked = followPlayback,
                onCheckedChange = onFollowChange,
                modifier = Modifier.semantics { role = Role.Button },
                shape = CircleShape,
                color = if (followPlayback) YogurtPrimaryDark else Color.Transparent,
                contentColor = if (followPlayback) Color.Black else Color.White,
                border = if (followPlayback) null else BorderStroke(1.dp, Color.White.copy(alpha = 0.65f)),
            ) {
                Row(
                    Modifier.heightIn(min = 36.dp).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (followPlayback) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.script_follow_playback), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        ScriptLines(cues, activeCueIndex, followPlayback, jumpRequest, size, onCueClick) { actionKey = cues.rowKey(it) }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun ScriptLines(cues: List<Cue>, activeCueIndex: Int, followPlayback: Boolean, jumpRequest: Int, size: SubtitleTextSize, onCueClick: (Cue) -> Unit, onLongClick: (Int) -> Unit) {
    if (cues.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.no_script),
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.6f),
            )
        }
        return
    }

    val listState = rememberLazyListState()
    SideEffect {
        // A large prepend can move the reading anchor beyond LazyColumn's nearby key lookup.
        val first = listState.firstVisibleItemIndex
        val anchor = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key
        if (anchor is String && (first !in cues.indices || cues.rowKey(first) != anchor)) {
            val moved = cues.findRow(anchor)
            if (moved >= 0) listState.requestScrollToItem(moved, listState.firstVisibleItemScrollOffset)
        }
    }
    val activeKey = activeCueIndex.takeIf { it in cues.indices }?.let(cues::rowKey)
    LaunchedEffect(activeKey.takeIf { followPlayback }) {
        if (followPlayback && activeKey != null) listState.centerCue(activeCueIndex, activeKey)
    }
    // Opening in free reading mode or tapping the shortcut locates once, without enabling follow.
    LaunchedEffect(jumpRequest) {
        if (!followPlayback && activeKey != null) listState.centerCue(activeCueIndex, activeKey)
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(top = 8.dp, bottom = 32.dp)
    ) {
        itemsIndexed(cues, key = { index, _ -> cues.rowKey(index) }) { index, cue ->
            val isActive = index == activeCueIndex
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .then(
                        if (isActive) Modifier
                            .background(Color.Black.copy(alpha = 0.36f))
                            .border(BorderStroke(Dp.Hairline, YogurtPrimaryDark.copy(alpha = 0.65f)), RoundedCornerShape(14.dp))
                        else Modifier
                    )
                    .combinedClickable(onClick = { onCueClick(cue) }, onLongClickLabel = stringResource(R.string.script_actions),
                        onLongClick = { onLongClick(index) })
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column {
                    Text(
                        text = formatTime((cue.startSeconds * 1000).roundToLong()) +
                            if (cue.originalText != null) " · " + stringResource(R.string.script_edited) else "",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Normal,
                        color = Color.White.copy(alpha = if (isActive) 0.76f else 0.65f),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = cue.text,
                        style = (if (isActive) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge).withSubtitleSize(size),
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                        color = if (isActive) Color.White else Color.White.copy(alpha = 0.86f),
                    )
                }
            }
        }
    }
}

// Only visible rows need keys. Looking up a reading anchor after backfill must also
// distinguish consecutive cues that share a timestamp in supplied VTT/SRT files.
private fun List<Cue>.firstAt(seconds: Double): Int {
    var low = 0
    var high = size
    while (low < high) {
        val middle = (low + high) ushr 1
        if (this[middle].startSeconds < seconds) low = middle + 1 else high = middle
    }
    return low
}

private fun List<Cue>.rowKey(index: Int): String {
    val start = this[index].startSeconds
    val ordinal = if (index > 0 && this[index - 1].startSeconds == start) index - firstAt(start) else 0
    return "$start:$ordinal"
}

private fun List<Cue>.findRow(key: String): Int {
    val start = key.substringBefore(':').toDoubleOrNull() ?: return -1
    val ordinal = key.substringAfter(':').toIntOrNull() ?: return -1
    val index = firstAt(start) + ordinal
    return if (getOrNull(index)?.startSeconds == start) index else -1
}

private suspend fun LazyListState.centerCue(index: Int, key: String) {
    if (layoutInfo.visibleItemsInfo.none { it.key == key }) scrollToItem(index)
    val layout = layoutInfo
    val row = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return
    val viewport = layout.viewportEndOffset - layout.viewportStartOffset
    val offset = layout.viewportStartOffset + ((viewport - row.size) / 2).coerceAtLeast(0)
    scrollBy((row.offset - offset).toFloat())
}

internal fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}

@androidx.annotation.StringRes
private fun PlaybackMode.labelRes(): Int = when (this) {
    PlaybackMode.SEQUENTIAL -> R.string.player_play_once
    PlaybackMode.REPEAT_ALL -> R.string.player_repeat_work
    PlaybackMode.REPEAT_ONE -> R.string.player_repeat_track
    PlaybackMode.PAUSE_AFTER_TRACK -> R.string.player_pause_after_track
}
