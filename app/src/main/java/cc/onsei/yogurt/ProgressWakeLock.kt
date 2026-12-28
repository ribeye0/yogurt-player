package cc.onsei.yogurt

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One lease per foreground operation (shared by concurrent writers in a download service).
 * Only actual work advances the lease. Notification refreshes must never extend it.
 * Start and close on Main. Progress may come from IO threads.
 */
internal class ProgressWakeLock(
    context: Context,
    tag: String,
    private val timeoutMs: Long = 15 * 60_000L,
) : AutoCloseable {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply { setReferenceCounted(false) }
    internal val isHeld get() = lock.isHeld
    private val lastProgress = AtomicLong()
    private var monitor: Job? = null

    fun progress() {
        lastProgress.set(SystemClock.elapsedRealtime())
    }

    fun start(scope: CoroutineScope, onStall: () -> Unit) {
        check(monitor == null)
        val interval = timeoutMs / 5
        progress()
        monitor = scope.launch {
            var renewed = lastProgress.get()
            try {
                // The platform timeout also bounds the lock if Main stops servicing callbacks.
                lock.acquire(timeoutMs + interval)
                while (true) {
                    delay(interval)
                    val latest = lastProgress.get()
                    if (SystemClock.elapsedRealtime() - latest >= timeoutMs) break
                    if (latest != renewed) {
                        lock.acquire(timeoutMs + interval)
                        renewed = latest
                    }
                }
            } finally {
                if (lock.isHeld) lock.release()
            }
            onStall()
        }
    }

    override fun close() {
        monitor?.cancel()
        monitor = null
        if (lock.isHeld) lock.release()
    }
}
