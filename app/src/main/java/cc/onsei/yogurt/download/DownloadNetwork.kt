package cc.onsei.yogurt.download

import android.content.Context
import android.net.*
import cc.onsei.yogurt.data.repository.UserPreferencesRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import java.io.File
import java.io.IOException

internal interface ArchiveSource {
    suspend fun probe(id: String, network: Network?): Long?
    suspend fun download(id: String, network: Network?, file: File, progress: (Long, Long) -> Unit)
}

enum class DownloadIssue { Wifi, Login, Redirect, Split, Archive, Storage, Conflict, Transfer, Import, Background }
internal class TransferFailure(val issue: DownloadIssue, val conflictingSource: String? = null) : IOException(issue.name)
internal data class NetworkPermit(val wifiOnly: Boolean, val wifi: Network? = null) {
    val allowed get() = !wifiOnly || wifi != null
}

internal fun downloadNetwork(context: Context, prefs: UserPreferencesRepository): Flow<NetworkPermit> {
    val manager = context.getSystemService(ConnectivityManager::class.java)
    val wifi = callbackFlow {
        fun current() {
            val network = manager.activeNetwork
            trySend(network?.takeIf { manager.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true })
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = current()
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = current()
            override fun onLost(network: Network) = current()
        }
        manager.registerDefaultNetworkCallback(callback)
        current()
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }
    return combine(prefs.isWifiOnlyDownload, wifi) { only, network -> NetworkPermit(only, if (only) network else null) }
        .distinctUntilChanged()
}

/** Bind Wi-Fi-only transfers to that network, and interrupt active calls when the policy changes. */
internal suspend fun <T> withDownloadNetwork(policy: Flow<NetworkPermit>, action: suspend (Network?) -> T): T = coroutineScope {
    val permit = policy.first()
    if (!permit.allowed) throw TransferFailure(DownloadIssue.Wifi)
    val transfer = async { action(permit.wifi) }
    val changed = launch {
        if (policy.firstOrNull { !it.allowed || (it.wifiOnly && it != permit) } != null) transfer.cancel(NetworkChanged())
    }
    try { transfer.await() } catch (_: NetworkChanged) { throw TransferFailure(DownloadIssue.Wifi) }
    finally { changed.cancel() }
}
private class NetworkChanged : CancellationException("Download network changed")
