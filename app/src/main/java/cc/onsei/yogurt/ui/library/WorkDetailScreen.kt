package cc.onsei.yogurt.ui.library

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import cc.onsei.yogurt.ui.theme.AlbumPlaceholder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.repository.LookupResult
import cc.onsei.yogurt.data.repository.WorkMetadataRepository
import cc.onsei.yogurt.data.repository.rjId
import cc.onsei.yogurt.dlsite.WorkIdParser
import cc.onsei.yogurt.dlsite.productLocale
import cc.onsei.yogurt.data.repository.relativeAudioPath
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.playback.PlaybackManager
import coil.compose.AsyncImage
import java.util.Locale

/**
 * SaltUI-inspired Work Detail (Album-style view):
 * Hero cover squircle, capsule action buttons, and a unified RoundedColumn tracklist.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkDetailScreen(
    workId: String,
    onBack: () -> Unit,
    onTranslatorClick: (String) -> Unit,
    repository: LibraryRepository = YogurtApplication.instance.libraryRepository,
    playbackManager: PlaybackManager = YogurtApplication.instance.playbackManager,
    metadata: WorkMetadataRepository = YogurtApplication.instance.workMetadata,
    handleDirectoryBack: Boolean = true,
) {
    val details by remember(repository, workId) { repository.observeDetails(workId) }.collectAsState(initial = null)
    val currentDetails = details?.takeIf { it.work.id == workId }
    val currentWork = currentDetails?.work
    val rjId = currentWork?.rjId
    val locale = productLocale(LocalConfiguration.current.locales[0])
    var linking by remember(workId) { mutableStateOf(false) }
    var result by remember(workId, locale) { mutableStateOf<LookupResult?>(null) }
    val tracks by remember(workId, repository) { repository.getTracksForWork(workId) }.collectAsState(initial = emptyList())
    val rememberProgress by playbackManager.rememberProgress.collectAsState()
    val presence by playbackManager.presence.collectAsState()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var directory by rememberSaveable(workId) { mutableStateOf("") }
    var indexFailed by remember(workId) { mutableStateOf(false) }
    val root = currentWork?.localPath
    LaunchedEffect(workId, root, currentWork?.allAudioFilesIndexed) {
        indexFailed = root != null && currentWork?.allAudioFilesIndexed == false &&
            !repository.ensureAllAudioIndexed(context, workId)
    }
    val entries = remember(tracks, root, directory) { audioDirectory(tracks, root, directory) }
    fun navigateUp() {
        if (directory.isEmpty()) onBack() else directory = directory.substringBeforeLast('/', "")
    }
    BackHandler(enabled = directory.isNotEmpty() && handleDirectoryBack) { navigateUp() }

    LaunchedEffect(workId, rjId, locale) {
        if (rjId != null) {
            result = null
            result = metadata.refresh(workId, locale)
        }
    }

    if (linking && currentWork != null) {
        LinkRjDialog(currentWork.rjId, onDismiss = { linking = false }) { rj ->
            metadata.refresh(workId, locale, linkRj = rj)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(currentWork?.title ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { navigateUp() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.navigate_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                )
            )
        }
    ) { innerPadding ->
        if (currentWork == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.loading), style = MaterialTheme.typography.bodyMedium)
            }
            return@Scaffold
        }

        val openFolder: (String) -> Unit = { directory = it }
        val playFile: (Track) -> Unit = { track ->
            scope.launch { playbackManager.playDirectoryTrack(context, repository, workId, track.id) }
        }
        val resumeTrack = remember(rememberProgress, tracks, presence.trackId, currentWork.lastTrackId) {
            if (rememberProgress == true) {
                resumeTrackFor(tracks, currentWork.lastTrackId, presence.trackId)
            } else null
        }
        LazyColumn(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp)) {
            // Header: Cover Art + Info
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Cover Art Squircle (DLsite standard 4:3 landscape ratio)
                    Box(
                        modifier = Modifier
                            .width(136.dp)
                            .aspectRatio(4f / 3f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        if (currentWork.coverUri != null) {
                            AsyncImage(
                                model = currentWork.coverUri,
                                contentDescription = currentWork.title,
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            AlbumPlaceholder()
                        }
                    }

                    // Metadata
                    Column(
                        modifier = Modifier.weight(1f).padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val productId = WorkIdParser.parse(currentWork.dlsiteWorkId ?: currentWork.id)
                        if (productId != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    text = productId,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = currentWork.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (currentWork.circleName != null) {
                            Text(
                                text = stringResource(R.string.work_circle, currentWork.circleName),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.track_count, tracks.size),
                                modifier = Modifier.alignByBaseline().padding(end = 8.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (productId != null) {
                                val uriHandler = LocalUriHandler.current
                                Text(
                                    text = stringResource(R.string.work_product_page),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    textDecoration = TextDecoration.Underline,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(1f, fill = false).alignByBaseline().clickable {
                                        try {
                                            uriHandler.openUri("https://www.dlsite.com/home/work/=/product_id/$productId.html")
                                        } catch (_: IllegalArgumentException) {
                                            Toast.makeText(context, R.string.work_product_page_open_failed, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (resumeTrack != null) {
                item(key = "resume-playback") {
                    Button(
                        onClick = {
                            val folder = resumeTrack.relativeAudioPath(root).substringBeforeLast('/', "")
                            openFolder(folder)
                            scope.launch { playbackManager.playDirectoryTrack(context, repository, workId, resumeTrack.id, explicitResume = true) }
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        shape = RoundedCornerShape(20.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.work_resume_playback, resumeTrack.trackNumber,
                            formatTime(resumeTrack.lastPositionMs)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            item {
                WorkMetadataSection(requireNotNull(currentDetails), locale, result,
                    link = { linking = true }, onTranslatorClick = onTranslatorClick)
            }

            audioDirectoryRows(currentWork, directory, entries, indexFailed, presence.trackId, rememberProgress == true, openFolder, playFile)

            item {
                Spacer(modifier = Modifier.height(36.dp))
            }
        }
    }
}

internal fun formatTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSec / 60
    val seconds = totalSec % 60
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}
