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
    private val now: () -> Long = System::currentTimeMillis,
) {
    val installedVersion: String = requireNotNull(context.packageManager.getPackageInfo(context.packageName, 0).versionName)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Checking)
    val state = mutable.asStateFlow()

    private val prefs = context.getSharedPreferences("update_reminders", Context.MODE_PRIVATE)
    private val automatic = MutableStateFlow(prefs.getBoolean("automatic", true))
    val automaticChecks = automatic.asStateFlow()
    private val seen = MutableStateFlow(prefs.getString("seen", null))
    val seenVersion = seen.asStateFlow()
    private var backgroundCheck: Job? = null

    fun setAutomaticChecks(enabled: Boolean) {
        prefs.edit().putBoolean("automatic", enabled).apply()
        automatic.value = enabled
        if (!enabled) backgroundCheck?.cancel()
    }

    fun acknowledge(version: String) {
        // Keep the release the user opened stable while they read its notes.
        backgroundCheck?.cancel()
        prefs.edit().putString("seen", version).apply()
        seen.value = version
    }

    private fun cache(release: UpdateRelease?) {
        prefs.edit().putString("available", release?.encode()).putLong("last_check", now()).apply()
    }

    private fun cachedRelease(): UpdateRelease? {
        val json = prefs.getString("available", null) ?: return null
        val release = runCatching { UpdateRelease.decode(json) }.getOrNull() ?: return null
        return release.takeIf { versionRank(it.version) > versionRank(installedVersion) }
    }

    private var job: Job = scope.launch {
        runTask(UpdateState.Error.DOWNLOAD) {
            val saved = withContext(Dispatchers.IO) { store.pending() }
            if (saved != null && versionRank(saved.version) > versionRank(installedVersion)) {
                mutable.value = UpdateState.Downloading(saved, 0)
                monitor(saved)
            } else {
                if (saved != null) withContext(Dispatchers.IO) { store.clear(saved) }
                mutable.value = cachedRelease()?.let(UpdateState::Available) ?: UpdateState.Idle
            }
        }
    }

    // A silent lookup never takes ownership of the download job or surfaces network errors.
    fun checkWhenDue() {
        if (!automatic.value || backgroundCheck?.isActive == true) return
        backgroundCheck = scope.launch {
            val current = state.first { it != UpdateState.Checking }
            if (current is UpdateState.Downloading || current == UpdateState.Verifying ||
                current is UpdateState.Ready) return@launch
            val last = prefs.getLong("last_check", 0L)
            val time = now()
            if (last > 0 && time - last in 0 until 86_400_000L) return@launch
            prefs.edit().putLong("last_check", time).apply()
            val latest = try {
                withContext(Dispatchers.IO) { lookup(installedVersion) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            cache(latest)
            mutable.value = latest?.let(UpdateState::Available) ?: UpdateState.Idle
        }
    }

    fun check() {
        if (job.isActive || state.value is UpdateState.Ready) return
        backgroundCheck?.cancel()
        mutable.value = UpdateState.Checking
        job = scope.launch {
            runTask(UpdateState.Error.CHECK) {
                val latest = withContext(Dispatchers.IO) { lookup(installedVersion) }
                cache(latest)
                mutable.value = latest?.let(UpdateState::Available) ?: UpdateState.Current
            }
        }
    }

    fun download() {
        val release = (state.value as? UpdateState.Available)?.release ?: return
        acknowledge(release.version)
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
