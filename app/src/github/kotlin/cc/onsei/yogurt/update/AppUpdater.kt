package cc.onsei.yogurt.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import cc.onsei.yogurt.data.repository.UserPreferencesRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Current : UpdateState
    data class Available(val release: UpdateRelease) : UpdateState
    data class Downloading(val release: UpdateRelease, val percent: Int, val paused: Boolean = false) : UpdateState
    data object Verifying : UpdateState
    data class Ready(val release: UpdateRelease) : UpdateState
    enum class Error : UpdateState { CHECK, DOWNLOAD, INVALID_APK, SIGNATURE }
}

internal class AppUpdater(
    private val context: Context,
    private val preferences: UserPreferencesRepository,
    private val lookup: (String) -> UpdateRelease? = GitHubRelease()::newerThan,
    private val store: UpdateDownload = UpdateDownload(context),
) {
    val installedVersion: String = requireNotNull(context.packageManager.getPackageInfo(context.packageName, 0).versionName)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Checking)
    val state = mutable.asStateFlow()

    private var job: Job = scope.launch {
        runTask(UpdateState.Error.DOWNLOAD) {
            val saved = withContext(Dispatchers.IO) { store.pending() }
            if (saved != null && versionRank(saved.version) > versionRank(installedVersion)) monitor(saved)
            else {
                if (saved != null) withContext(Dispatchers.IO) { store.clear(saved) }
                mutable.value = UpdateState.Idle
            }
        }
    }

    fun check() {
        if (job.isActive || state.value is UpdateState.Ready) return
        mutable.value = UpdateState.Checking
        job = scope.launch {
            runTask(UpdateState.Error.CHECK) {
                val latest = withContext(Dispatchers.IO) { lookup(installedVersion) }
                mutable.value = latest?.let(UpdateState::Available) ?: UpdateState.Current
            }
        }
    }

    fun download() {
        val release = (state.value as? UpdateState.Available)?.release ?: return
        mutable.value = UpdateState.Downloading(release, 0)
        job = scope.launch {
            runTask(UpdateState.Error.DOWNLOAD) {
                withContext(Dispatchers.IO) {
                    store.pending()?.let(store::clear)
                    store.enqueue(release, preferences.isWifiOnlyDownload.first())
                }
                monitor(release)
            }
        }
    }

    private suspend fun monitor(release: UpdateRelease) {
        while (true) {
            // Android keeps downloading even when nobody is observing the settings screen.
            mutable.subscriptionCount.first { it > 0 }
            val transfer = withContext(Dispatchers.IO) { store.transfer(release) }
            when (transfer?.status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    mutable.value = UpdateState.Verifying
                    runTask(UpdateState.Error.INVALID_APK) {
                        withContext(Dispatchers.IO) {
                            try {
                                store.verify(release, transfer.id)
                            } catch (e: Exception) {
                                store.clear(release)
                                throw e
                            }
                        }
                        mutable.value = UpdateState.Ready(release)
                    }
                    return
                }
                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED, DownloadManager.STATUS_RUNNING -> {
                    val percent = (100.0 * transfer.bytes / release.size).toInt().coerceIn(0, 100)
                    mutable.value = UpdateState.Downloading(release, percent, transfer.status == DownloadManager.STATUS_PAUSED)
                }
                else -> {
                    withContext(Dispatchers.IO) { store.clear(release) }
                    mutable.value = UpdateState.Error.DOWNLOAD
                    return
                }
            }
            delay(1000)
        }
    }

    fun discard() {
        val release = when (val current = state.value) {
            is UpdateState.Ready -> current.release
            is UpdateState.Downloading -> current.release
            else -> return
        }
        val previous = job
        mutable.value = UpdateState.Checking
        job = scope.launch {
            previous.cancelAndJoin()
            runTask(UpdateState.Error.DOWNLOAD) {
                withContext(Dispatchers.IO) { store.clear(release) }
                mutable.value = UpdateState.Idle
            }
        }
    }

    // Called only from the install button. Returning from Settings requires another tap.
    suspend fun installIntent(): Intent? {
        val ready = state.value as? UpdateState.Ready ?: return null
        if (!context.packageManager.canRequestPackageInstalls())
            return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
        return try {
            withContext(Dispatchers.IO) { store.installIntent(ready.release) }.takeIf { state.value == ready }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            mutable.value = UpdateState.Error.INVALID_APK
            null
        }
    }

    private suspend fun runTask(failure: UpdateState.Error, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: IncompatibleSignature) {
            mutable.value = UpdateState.Error.SIGNATURE
        } catch (_: Exception) {
            mutable.value = failure
        }
    }
}
