package cc.onsei.yogurt.ui

import androidx.core.view.WindowCompat
import androidx.compose.runtime.SideEffect
import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Web
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Web
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.distributionUpdates
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.SeekIntervals
import cc.onsei.yogurt.ui.dlsiteplay.DLsitePlayScreen
import cc.onsei.yogurt.ui.downloads.DownloadsScreen
import cc.onsei.yogurt.ui.library.LibraryViewModel
import cc.onsei.yogurt.ui.library.LibraryScreen
import cc.onsei.yogurt.ui.library.WorkDeletion
import cc.onsei.yogurt.ui.library.WorkDeletionDialog
import cc.onsei.yogurt.ui.library.WorkDetailScreen
import cc.onsei.yogurt.data.repository.MiniPlayerAction
import cc.onsei.yogurt.ui.player.MiniPlayer
import cc.onsei.yogurt.ui.player.NowPlayingScreen
import cc.onsei.yogurt.ui.settings.DirectorySettingsModel
import cc.onsei.yogurt.ui.settings.SettingsScreen
import cc.onsei.yogurt.ui.theme.YogurtTheme

enum class TopDestination(
    val route: String,
    val labelResId: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    Library(
        route = "library",
        labelResId = R.string.nav_library,
        selectedIcon = Icons.Filled.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
    ),
    DLsitePlay(
        route = "dlsite_play",
        labelResId = R.string.nav_dlsite_play,
        selectedIcon = Icons.Filled.Web,
        unselectedIcon = Icons.Outlined.Web,
    ),
    Downloads(
        route = "downloads",
        labelResId = R.string.nav_downloads,
        selectedIcon = Icons.Filled.Download,
        unselectedIcon = Icons.Outlined.Download,
    ),
    Settings(
        route = "settings",
        labelResId = R.string.nav_settings,
        selectedIcon = Icons.Filled.Settings,
        unselectedIcon = Icons.Outlined.Settings,
    ),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun YogurtApp(openDownloads: Boolean, onDownloadsOpened: () -> Unit) {
    val directories: DirectorySettingsModel = viewModel()
    val preferencesRepo = YogurtApplication.instance.preferencesRepository
    val themeMode by preferencesRepo.themeMode.collectAsState(initial = "system")
    val dynamicColor by preferencesRepo.isDynamicColor.collectAsState(initial = true)

    val darkTheme = when (themeMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }

    YogurtTheme(
        darkTheme = darkTheme,
        dynamicColor = dynamicColor,
    ) {
        val navController = rememberNavController()
        val scope = rememberCoroutineScope()
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        val playbackManager = YogurtApplication.instance.playbackManager
        val presence by playbackManager.presence.collectAsState()
        val context = LocalContext.current
        val activity = context as? Activity
        val haptic = LocalHapticFeedback.current

        var isNowPlayingExpanded by rememberSaveable { mutableStateOf(false) }
        var selectedWorkId by rememberSaveable { mutableStateOf<String?>(null) }
        var revealTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
        var lastBackPressTime by remember { mutableLongStateOf(0L) }
        var showDLsiteOptions by remember { mutableStateOf(false) }

        var libraryCheckPending by remember { mutableStateOf(false) }
        LifecycleResumeEffect(Unit) {
            libraryCheckPending = true
            onPauseOrDispose { libraryCheckPending = false }
        }
        val libraryVisible = currentDestination?.route == TopDestination.Library.route &&
            selectedWorkId == null && !isNowPlayingExpanded && !openDownloads
        LaunchedEffect(libraryCheckPending, libraryVisible) {
            if (libraryCheckPending && libraryVisible) {
                directories.checkWhenVisible()
                libraryCheckPending = false
            }
        }

        SideEffect {
            activity?.window?.let { window ->
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                val lightSurface = !darkTheme && !isNowPlayingExpanded
                bars.isAppearanceLightStatusBars = lightSurface
                bars.isAppearanceLightNavigationBars = lightSurface
            }
        }

        val hasActiveTrack = presence.trackId != null
        val isDLsitePlay = currentDestination?.route == TopDestination.DLsitePlay.route
        val showMiniPlayer = hasActiveTrack && !isDLsitePlay

        // Auto-pause local playback when navigating to DLsite Play
        LaunchedEffect(isDLsitePlay) {
            if (isDLsitePlay && presence.playing) {
                playbackManager.togglePlayPause()
            }
        }

        // Auto-pause DLsite web playback when local playback starts
        LaunchedEffect(presence.playing) {
            if (presence.playing && !isDLsitePlay) {
                YogurtApplication.instance.dlsiteWeb.pauseMedia()
            }
        }

        // DLsite Play handles Back inside its own navigation destination.
        BackHandler(enabled = !isDLsitePlay) {
            when {
                isNowPlayingExpanded -> {
                    isNowPlayingExpanded = false
                }
                selectedWorkId != null -> {
                    selectedWorkId = null
                    revealTrackId = null
                }
                currentDestination?.route != TopDestination.Library.route -> {
                    navController.navigate(TopDestination.Library.route) {
                        popUpTo(navController.graph.startDestinationId) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
                else -> {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressTime < 2000) {
                        activity?.finish()
                    } else {
                        lastBackPressTime = now
                        Toast.makeText(context, R.string.back_to_exit, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val navigateToDestination = { destination: TopDestination ->
            isNowPlayingExpanded = false
            selectedWorkId = null
            revealTrackId = null
            navController.navigate(destination.route) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        }

        LaunchedEffect(openDownloads) {
            if (openDownloads) {
                navigateToDestination(TopDestination.Downloads)
                onDownloadsOpened()
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                snackbarHost = {
                    cc.onsei.yogurt.ui.downloads.SubtitleRecoveryNotice(
                        engine = YogurtApplication.instance.subtitles,
                        visible = libraryVisible,
                        viewingJobs = currentDestination?.route == TopDestination.Downloads.route,
                        openJobs = { navigateToDestination(TopDestination.Downloads) },
                    )
                },
                bottomBar = {
                    // Dock MiniPlayer directly above NavigationBar in Column
                    // Scaffold automatically calculates innerPadding to include BOTH!
                    // This prevents MiniPlayer from covering the FAB or screen content!
                    Column {
                        AnimatedVisibility(
                            visible = showMiniPlayer,
                            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                        ) {
                            val playerState by playbackManager.playerState.collectAsState()
                            val progress = if (playerState.durationMs > 0) {
                                (playerState.positionMs.toFloat() / playerState.durationMs.toFloat()).coerceIn(0f, 1f)
                            } else 0f

                            val intervals by preferencesRepo.seekIntervals.collectAsState(initial = SeekIntervals())
                            val miniAction by preferencesRepo.miniPlayerAction.collectAsState(initial = MiniPlayerAction.NEXT)
                            MiniPlayer(
                                onExpand = { isNowPlayingExpanded = true },
                                title = playerState.currentTrack?.title ?: "",
                                artist = if (playerState.issue != null) stringResource(R.string.play_open_recovery)
                                    else playerState.currentWork?.circleName ?: playerState.currentWork?.title,
                                coverUri = playerState.currentWork?.coverUri,
                                audioFormatText = playerState.audioFormatText,
                                isPlaying = playerState.isPlaying,
                                progress = progress,
                                onPlayPause = { if (playerState.issue != null) isNowPlayingExpanded = true else playbackManager.togglePlayPause() },
                                intervals = intervals,
                                action = miniAction,
                                onSeekBack = { playbackManager.seekBack(intervals.back * 1000L) },
                                onSeekForward = { playbackManager.seekForward(intervals.forward * 1000L) },
                                onPrevious = playbackManager::skipToPrevious,
                                onNext = playbackManager::skipToNext,
                            )
                        }

                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                            TopDestination.entries.forEach { destination ->
                                val selected = currentDestination?.hierarchy?.any {
                                    it.route == destination.route
                                } == true

                                NavigationBarItem(
                                    selected = selected,
                                    colors = NavigationBarItemDefaults.colors(
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    onClick = { navigateToDestination(destination) },
                                    icon = {
                                        if (destination == TopDestination.DLsitePlay) {
                                            Box(
                                                modifier = Modifier.combinedClickable(
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        showDLsiteOptions = true
                                                    },
                                                    onClick = {
                                                        navigateToDestination(destination)
                                                    }
                                                )
                                            ) {
                                                Icon(
                                                    imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                                    contentDescription = stringResource(destination.labelResId),
                                                )
                                            }
                                        } else {
                                            Icon(
                                                imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                                contentDescription = stringResource(destination.labelResId),
                                            )
                                        }
                                    },
                                    label = { Text(stringResource(destination.labelResId)) },
                                )
                            }
                        }
                    }
                },
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = TopDestination.Library.route,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                ) {
                    composable(TopDestination.Library.route) {
                        val libraryViewModel: LibraryViewModel = viewModel()
                        val deletion by libraryViewModel.workDeletion.collectAsState()
                        WorkDeletionDialog(deletion, libraryViewModel::confirmDeletion, libraryViewModel::retryDeletion) {
                            val removed = (deletion as? WorkDeletion.Result)?.deleted.orEmpty()
                            if (selectedWorkId in removed) {
                                selectedWorkId = null
                                revealTrackId = null
                            }
                            libraryViewModel.dismissDeletion()
                        }
                        val libraryState = rememberSaveableStateHolder()
                        AnimatedContent(
                            targetState = selectedWorkId,
                            transitionSpec = {
                                fadeIn() togetherWith fadeOut()
                            },
                            label = "LibraryNavigation"
                        ) { workId ->
                            if (workId != null) {
                                WorkDetailScreen(
                                    workId = workId,
                                    onDeleteLocal = { libraryViewModel.askToDelete(listOf(it)) },
                                    revealTrackId = revealTrackId.takeIf { workId == selectedWorkId },
                                    onTrackRevealed = { id -> if (revealTrackId == id) revealTrackId = null },
                                    handleDirectoryBack = !isNowPlayingExpanded,
                                    onBack = {
                                        selectedWorkId = null
                                        revealTrackId = null
                                    },
                                    onFilter = { filter ->
                                        libraryViewModel.filterFromDetails(filter)
                                        selectedWorkId = null
                                        revealTrackId = null
                                    },
                                )
                            } else {
                                libraryState.SaveableStateProvider("library") {
                                    LibraryScreen(onWorkClick = { id -> selectedWorkId = id }, viewModel = libraryViewModel,
                                        directories = directories, visible = libraryVisible, playing = presence.playing,
                                        updates = distributionUpdates)
                                }
                            }
                        }
                    }
                    composable(TopDestination.DLsitePlay.route) {
                        DLsitePlayScreen(onExit = { navigateToDestination(TopDestination.Library) })
                    }
                    composable(TopDestination.Downloads.route) {
                        DownloadsScreen { workId, trackId ->
                            navigateToDestination(TopDestination.Library)
                            selectedWorkId = workId
                            revealTrackId = trackId
                        }
                    }
                    composable(TopDestination.Settings.route) {
                        SettingsScreen(directories)
                    }
                }
            }

            // Full Now Playing Screen overlay
            // Positioned outside Scaffold to expand smoothly over bottomBar and cover the entire screen
            AnimatedVisibility(
                visible = isNowPlayingExpanded,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = tween(durationMillis = 350, easing = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1.0f))
                ) + fadeIn(animationSpec = tween(durationMillis = 200)),
                exit = slideOutVertically(
                    targetOffsetY = { it },
                    animationSpec = tween(durationMillis = 300, easing = CubicBezierEasing(0.1f, 0.9f, 0.2f, 1.0f))
                ) + fadeOut(animationSpec = tween(durationMillis = 200)),
                modifier = Modifier.fillMaxSize()
            ) {
                NowPlayingScreen(
                    onDismiss = { isNowPlayingExpanded = false },
                    onShowTrackInDirectory = { track ->
                        scope.launch(Dispatchers.Main.immediate) {
                            val indexed = YogurtApplication.instance.libraryRepository.availableTrack(track.id)
                            if (indexed == null) {
                                Toast.makeText(context, R.string.player_track_not_in_library, Toast.LENGTH_SHORT).show()
                            } else {
                                if (currentDestination?.route != TopDestination.Library.route) {
                                    navigateToDestination(TopDestination.Library)
                                }
                                selectedWorkId = indexed.workId
                                revealTrackId = indexed.id
                                isNowPlayingExpanded = false
                            }
                        }
                    },
                    playbackManager = playbackManager,
                )
            }

            // DLsite Play Management Options Sheet (Triggered by Long-press)
            if (showDLsiteOptions) {
                ModalBottomSheet(
                    onDismissRequest = { showDLsiteOptions = false },
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 12.dp)
                            .navigationBarsPadding()
                    ) {
                        Text(
                            text = stringResource(R.string.dlsite_options),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.dlsite_options_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(20.dp))

                        // Option 1: 中止並回到首頁 (Stop playback & Reset to home)
                        Surface(
                            onClick = {
                                showDLsiteOptions = false
                                YogurtApplication.instance.dlsiteWeb.stopAndReset()
                                Toast.makeText(context, R.string.dlsite_stopped, Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(
                                            MaterialTheme.colorScheme.error.copy(alpha = 0.15f),
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.StopCircle,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.dlsite_stop),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.dlsite_stop_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Option 2: 重新整理頁面 (Reload current web page)
                        Surface(
                            onClick = {
                                showDLsiteOptions = false
                                YogurtApplication.instance.dlsiteWeb.reload()
                                Toast.makeText(context, R.string.dlsite_reloading, Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .background(
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Refresh,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.dlsite_reload),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = stringResource(R.string.dlsite_reload_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                    }
                }
            }
        }
    }
}
