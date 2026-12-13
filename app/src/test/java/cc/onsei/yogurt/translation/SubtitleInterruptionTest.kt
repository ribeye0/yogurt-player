package cc.onsei.yogurt.translation

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleInterruptionTest {
    @Test fun doesNotGuessWhyAnAppWasKilled() {
        for (reason in listOf(null, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_OTHER, -1)) {
            assertEquals(SubtitleInterruption.UNKNOWN, classifyExit(reason))
        }
    }

    @Test fun distinguishesSystemReports() {
        assertEquals(SubtitleInterruption.MEMORY, classifyExit(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals(SubtitleInterruption.CRASH, classifyExit(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals(SubtitleInterruption.CRASH, classifyExit(ApplicationExitInfo.REASON_CRASH))
        assertEquals(SubtitleInterruption.NOT_RESPONDING, classifyExit(ApplicationExitInfo.REASON_ANR))
        assertEquals(SubtitleInterruption.USER_STOP, classifyExit(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertEquals(SubtitleInterruption.APP_CHANGED, classifyExit(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertEquals(SubtitleInterruption.RESOURCE_LIMIT, classifyExit(ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE))
    }
}
