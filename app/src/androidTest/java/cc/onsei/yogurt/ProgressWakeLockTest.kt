package cc.onsei.yogurt

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class ProgressWakeLockTest {
    @Test fun renewsOnlyWhileProgressingThenReleasesBeforeStallCallback() = runBlocking {
        withContext(Dispatchers.Main.immediate) {
            val lease = ProgressWakeLock(YogurtApplication.instance, "Yogurt:TestLease", 1500)
            val stalled = CompletableDeferred<Boolean>()
            try {
                lease.start(this) { stalled.complete(!lease.isHeld) }
                repeat(10) {
                    delay(250)
                    assertTrue(lease.isHeld)
                    lease.progress()
                }
                assertFalse(stalled.isCompleted)
                assertTrue(withTimeout(4000) { stalled.await() })
            } finally {
                lease.close()
            }
        }
    }

    @Test fun cancellationImmediatelyReleasesOnlyItsOwnLock() = runBlocking {
        withContext(Dispatchers.Main.immediate) {
            val app = YogurtApplication.instance
            val first = ProgressWakeLock(app, "Yogurt:TestLease")
            val second = ProgressWakeLock(app, "Yogurt:TestLease")
            try {
                first.start(this) { fail() }
                second.start(this) { fail() }
                first.close()
                assertFalse(first.isHeld)
                assertTrue(second.isHeld)
            } finally {
                first.close()
                second.close()
            }
            assertFalse(second.isHeld)
        }
    }
}
