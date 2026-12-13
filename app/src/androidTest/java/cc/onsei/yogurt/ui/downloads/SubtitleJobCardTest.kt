package cc.onsei.yogurt.ui.downloads

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.model.Track
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.translation.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SubtitleJobCardTest {
    @get:Rule val compose = createComposeRule()
    @Test fun displaysTrackAndSegmentProgressAsTheJobUpdates() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val job = androidx.compose.runtime.mutableStateOf(SubtitleBatchStatus(phase = BatchPhase.RUNNING,
            workId = "progress", workTitle = "Progress", total = 4, processed = 1, currentTitle = "Second"))
        compose.setContent { BatchJobCard(app.subtitles, job.value) { _, _ -> } }
        fun indicator(info: androidx.compose.ui.semantics.ProgressBarRangeInfo) = compose.onNode(
            SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo, info))
        fun at(value: Float) = indicator(androidx.compose.ui.semantics.ProgressBarRangeInfo(value, 0f..1f))
        at(.25f).assertIsDisplayed()
        indicator(androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate).assertIsDisplayed()
        compose.runOnIdle { job.value = job.value.copy(windowsDone = 3, windowsTotal = 10) }
        at(.3f).assertIsDisplayed()
        compose.runOnIdle { job.value = job.value.copy(windowsDone = 6, phase = BatchPhase.PAUSED) }
        at(.6f).assertIsDisplayed()
        at(.25f).assertIsDisplayed()
    }

    @Test fun interruptedJobOpensDiagnosticsAndKeepsWorkNamesPrivate() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val interrupted = SubtitleBatchStatus(phase = BatchPhase.PAUSED, workId = "private-id",
            workTitle = "private-title", currentTitle = "private-audio", total = 1, resumable = true,
            interruption = SubtitleInterruption.MEMORY)
        compose.setContent { BatchJobCard(app.subtitles, interrupted) { _, _ -> } }
        compose.onNodeWithText(app.getString(R.string.bg_memory)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.bg_check)).performClick()
        for (field in listOf(R.string.bg_activity, R.string.bg_optimization, R.string.bg_saver, R.string.bg_notifications)) {
            compose.onNodeWithText(app.getString(field)).assertExists()
        }
        compose.onNodeWithText(app.getString(R.string.bg_copy)).performScrollTo().performClick()
        compose.runOnIdle {
            val report = app.getSystemService(android.content.ClipboardManager::class.java)
                .primaryClip!!.getItemAt(0).text.toString()
            assertTrue(report.contains("Yogurt "))
            assertTrue(report.contains(app.getString(R.string.bg_memory)))
            assertFalse(report.contains("private-"))
        }
    }

    @Test fun waitingTaskOpensItsOriginalDirectoryAndCanBeDiscarded() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val batch = app.subtitles.batch
        val work = Work("job-test-${System.nanoTime()}", "Job fixture")
        val track = Track(-System.nanoTime(), work.id, "Track A", "content://test/folder/A.mp3")
        val spec = SubtitleTask.JAPANESE.defaultModel
        org.junit.Assume.assumeFalse(app.subtitles.modelFor(spec).state.value.ready)
        var opened: Pair<String, Long?>? = null
        try {
            runBlocking { app.database.workDao().insertWork(work); app.database.trackDao().insertTrack(track) }
            compose.waitUntil(5000) { batch.state.value.ready }
            runBlocking { batch.start(work, listOf(track), SubtitleTask.JAPANESE, spec).join() }
            compose.setContent { DownloadsScreen { id, audio -> opened = id to audio } }
            compose.onNodeWithText(app.getString(R.string.subtitle_after_download), substring = true).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.player_show_track_folder)).performClick()
            assertEquals(work.id to track.id, opened)
            compose.onNodeWithText(app.getString(R.string.batch_discard)).performClick()
            compose.onNode(hasText(app.getString(R.string.batch_discard)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            compose.waitUntil(5000) { batch.state.value.workId.isEmpty() }
        } finally {
            runBlocking { if (batch.state.value.workId == work.id) batch.discard().join(); app.database.workDao().deleteWork(work) }
        }
    }
}
