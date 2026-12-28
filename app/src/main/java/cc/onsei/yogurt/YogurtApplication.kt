package cc.onsei.yogurt

import android.app.Application
import android.content.ComponentCallbacks2
import cc.onsei.yogurt.ui.dlsiteplay.DLsiteWebManager
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.repository.GenreUpdates
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.WorkMetadataRepository
import cc.onsei.yogurt.data.repository.hasCurrentMetadata
import cc.onsei.yogurt.data.repository.rjId
import cc.onsei.yogurt.dlsite.DlsiteGenreCatalog
import cc.onsei.yogurt.dlsite.productLocale
import cc.onsei.yogurt.playback.PlaybackManager
import cc.onsei.yogurt.translation.OfflineTranslation
import cc.onsei.yogurt.translation.TranslationNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import cc.onsei.yogurt.download.DownloadRateLimiter

open class YogurtApplication : Application() {

    internal val dlsiteWeb by lazy { DLsiteWebManager() }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) dlsiteWeb.releaseIfIdle()
    }

    val database: YogurtDatabase by lazy {
        YogurtDatabase.open(applicationContext, "yogurt.db")
    }

    internal val genreCatalog by lazy {
        assets.open("dlsite-genres.json").bufferedReader().use { DlsiteGenreCatalog.parse(it.readText()) }
    }

    private val genreUpdates by lazy {
        GenreUpdates(database.workMetadataDao(),
            getSharedPreferences("dlsite_genre_sync", MODE_PRIVATE))
    }

    private val metadataScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal fun refreshGenreLabels() {
        metadataScope.launch { genreUpdates.refreshIfDue() }
    }

    internal val workMetadata by lazy { WorkMetadataRepository(database) }

    val libraryRepository: LibraryRepository by lazy {
        LibraryRepository(database) { work ->
            val locale = productLocale(resources.configuration.locales[0])
            if (work.rjId != null && !work.hasCurrentMetadata(locale)) {
                metadataScope.launch { workMetadata.refresh(work.id, locale) }
            }
        }
    }

    val preferencesRepository: cc.onsei.yogurt.data.repository.UserPreferencesRepository by lazy {
        cc.onsei.yogurt.data.repository.UserPreferencesRepository(applicationContext)
    }

    internal val downloadLimiter by lazy {
        DownloadRateLimiter(preferencesRepository.downloadRateMiB.stateIn(metadataScope, SharingStarted.Eagerly, null))
    }

    internal val workDirectories by lazy { cc.onsei.yogurt.data.repository.WorkDirectories(this) }

    internal val workDeletionManager by lazy {
        cc.onsei.yogurt.ui.library.WorkDeletionManager(this, libraryRepository, playbackManager)
    }

    internal val archiveImports by lazy { cc.onsei.yogurt.download.ArchiveImports(this) }

    val subtitleNotifications by lazy { TranslationNotifications(this) }
    val subtitles by lazy {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        // Create the notification channel even when only the batch service is running.
        val notifications = subtitleNotifications
        OfflineTranslation(this, scope, database).also { subtitles ->
            scope.launch { subtitles.state.collect(notifications::update) }
        }
    }

    internal val cueRepeater = cc.onsei.yogurt.playback.CueRepeater()

    internal val equalizer by lazy {
        cc.onsei.yogurt.playback.EqualizerControls(this, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    val playbackManager: PlaybackManager by lazy {
        PlaybackManager(this, preferencesRepository, libraryRepository, subtitles, subtitleNotifications).apply {
            connect()
        }
    }

    val downloadManager: cc.onsei.yogurt.download.DownloadManager by lazy {
        cc.onsei.yogurt.download.DownloadManager(this, libraryRepository, database.downloadDao(),
            cc.onsei.yogurt.download.downloadNetwork(this, preferencesRepository), cc.onsei.yogurt.dlsite.DlsiteDownloads(throttle = downloadLimiter::consume),
            newDestination = { workDirectories.destinationForNewTask().toString() })
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        archiveImports.resume()
        metadataScope.launch {
            preferencesRepository.filterShortAudioSeconds.distinctUntilChanged().collectLatest { seconds ->
                libraryRepository.refreshDurationLimit(this@YogurtApplication, seconds)
            }
        }
        metadataScope.launch { libraryRepository.backfillSourceFolders(this@YogurtApplication) }
        // Reconcile a pending download and reclaim its APK after an installed update.
        metadataScope.launch { distributionUpdates?.resumePending() }
        // Replay any local publication interrupted between the directory rename and Room commit.
        downloadManager
    }

    companion object {
        lateinit var instance: YogurtApplication
            private set
    }
}
