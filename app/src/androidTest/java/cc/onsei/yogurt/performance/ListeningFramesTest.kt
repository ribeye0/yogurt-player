package cc.onsei.yogurt.performance

import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.ui.library.*
import cc.onsei.yogurt.ui.player.ScriptReaderView
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ListeningFramesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @org.junit.Before fun prepareDisplay() {
        // Exercise only this synthetic test Activity; the device keyguard stays enabled.
        compose.runOnUiThread {
            compose.activity.setShowWhenLocked(true)
            compose.activity.setTurnScreenOn(true)
            compose.activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun measure(label: String, block: () -> Unit) {
        val thread = HandlerThread("frame-samples").apply { start() }
        val handler = Handler(thread.looper)
        val values = mutableListOf<Long>()
        var missed = 0
        var lost = 0
        val window = compose.activity.window
        val fallback = (1e9 / compose.activity.windowManager.defaultDisplay.refreshRate).toLong()
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, dropped ->
            val duration = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            val budget = if (Build.VERSION.SDK_INT >= 31) frame.getMetric(FrameMetrics.DEADLINE) else fallback
            values.add(duration)
            if (duration > budget) missed++
            lost += dropped
        }
        compose.runOnUiThread { window.addOnFrameMetricsAvailableListener(listener, handler) }
        try { block() } finally {
            compose.runOnUiThread { window.removeOnFrameMetricsAvailableListener(listener) }
            val drained = CountDownLatch(1)
            handler.post { drained.countDown() }
            check(drained.await(5, TimeUnit.SECONDS))
            thread.quitSafely()
        }
        assertTrue("Insufficient rendered frames: ${values.size}", values.size >= 10)
        val sorted = values.sorted()
        val p95 = sorted[kotlin.math.ceil(sorted.size * .95).toInt() - 1] / 1e6
        InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply {
            putString("stream", "\n$label frames=${values.size} overDeadline=$missed p95Ms=$p95 lostSamples=$lost\n")
        })
    }

    @Test fun scrollCoveredLibraryWithFourTagRows() {
        val dir = java.nio.file.Files.createTempDirectory(compose.activity.cacheDir.toPath(), "grid-perf").toFile()
        try {
            val bitmap = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
            val covers = List(24) { i ->
                bitmap.eraseColor(android.graphics.Color.rgb(70 + i * 4, 130, 160))
                File(dir, "$i.jpg").also { it.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out) } }
            }
            bitmap.recycle()
            val works = List(400) { i -> Work("RJ$i", "Work $i", localCoverUri = covers[i % covers.size].toURI().toString()) }
            val meta = WorkCardMetadata(listOf("Voice"), List(22) { LibraryTag("Genre group $it") })
            lateinit var grid: LazyGridState
            lateinit var scope: CoroutineScope
            compose.setContent {
                grid = rememberLazyGridState()
                scope = rememberCoroutineScope()
                LazyVerticalGrid(GridCells.Fixed(2), state = grid) {
                    items(works, key = { it.id }) { WorkCard(4, it, meta, "en_US", {}, null, false, {}, {}, {}) }
                }
            }
            compose.waitForIdle()
            measure("Library400") {
                lateinit var scroll: Job
                compose.runOnUiThread { scroll = scope.launch { repeat(8) { grid.animateScrollBy(920f) } } }
                compose.waitUntil(30000) { scroll.isCompleted }
                assertTrue(grid.firstVisibleItemIndex > 5)
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun longTranscriptKeepsReadingAnchorDuringBackfill() {
        fun line(i: Int) = Cue(i.toDouble(), i + 1.0, "Line $i")
        val transcript = (0..3100).map(::line)
        var start by mutableIntStateOf(1000)
        var playing by mutableIntStateOf(1100)
        compose.setContent {
            val cues = remember(start) { transcript.subList(start, transcript.size) }
            ScriptReaderView(cues, playing - start, false, {}) {}
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(180)
        val anchor = compose.onNodeWithText("Line 1180")
        val initialY = anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        measure("Transcript3101") {
            repeat(40) {
                compose.runOnUiThread { start -= 25; playing++ }
                compose.waitForIdle()
                assertEquals(initialY, anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top, 1f)
            }
        }
    }
}
