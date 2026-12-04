package cc.onsei.yogurt.download

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil

/** One token bucket for all active transfers. An idle connection can bank at most one read buffer. */
internal class DownloadRateLimiter(private val rateMiB: StateFlow<Double?>) {
    private val lock = Mutex()
    private var rate = 0.0
    private var available = 0.0
    private var updated = System.nanoTime()

    suspend fun consume(bytes: Int) {
        if (bytes == 0 || rateMiB.value == 0.0) return
        lock.withLock {
            while (true) {
                val setting = rateMiB.value ?: rateMiB.first { it != null }!!
                if (setting == 0.0) return
                val now = System.nanoTime()
                val perSecond = (setting * 1048576.0).coerceAtMost(Long.MAX_VALUE.toDouble())
                available = if (rate == setting)
                    (available + (now - updated) / 1e9 * perSecond).coerceAtMost(maxOf(128 * 1024, bytes).toDouble())
                else 0.0
                updated = now
                rate = setting
                if (available >= bytes) {
                    available -= bytes
                    return
                }
                val waitMs = ceil((bytes - available) * 1000 / perSecond).toLong().coerceAtLeast(1)
                // A settings change wakes even a very slow transfer immediately.
                withTimeoutOrNull(waitMs) { rateMiB.first { it != setting } }
            }
        }
    }
}
