package cc.onsei.yogurt.update

import android.content.ContextWrapper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.GitHubUpdates
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.ui.library.LibraryScreen
import cc.onsei.yogurt.ui.library.LibraryViewModel
import cc.onsei.yogurt.ui.library.rememberUpdateBadge
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UpdateReminderTest {
    @get:Rule val compose = createComposeRule()

    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "test_${UUID.randomUUID()}_"
    private val context = object : ContextWrapper(target) {
        override fun getSharedPreferences(name: String, mode: Int) =
            target.getSharedPreferences("$prefix$name", mode)
    }
    private val release = UpdateRelease("45.6.7", 12345678, "ab".repeat(32), "Release notes")
    private val badge get() = compose.onNodeWithText(target.getString(R.string.update_reminder, release.version))
    private val calls = AtomicInteger()
    private var clock = 123456789L
    private val visible = mutableStateOf(true)

    private fun updater(lookup: () -> UpdateRelease? = { release }) =
        AppUpdater(context, YogurtApplication.instance.preferencesRepository, lookup = {
            calls.incrementAndGet()
            lookup()
        }, now = { clock })

    @After fun cleanUp() {
        for (name in listOf("update_reminders", "app_update")) {
            context.getSharedPreferences(name, 0).edit().clear().commit()
            target.deleteSharedPreferences("$prefix$name")
        }
    }

    private fun revisit() {
        compose.runOnIdle { visible.value = false }
        compose.runOnIdle { visible.value = true }
        compose.waitForIdle()
    }

    @Test fun openAndSkipPersistAcrossVisitsAndRestartUntilANewerRelease() {
        var latest = release
        val updater = updater { latest }
        compose.setContent { rememberUpdateBadge(updater, visible.value, busy = false)?.invoke() }
        compose.waitUntil(5000) { badge.isDisplayed() }
        compose.onNodeWithText("Release notes").assertDoesNotExist()
        badge.performClick()
        compose.onNodeWithText("Release notes").assertIsDisplayed()
        compose.onNodeWithText(target.getString(R.string.update_skip)).performClick()
        revisit()
        badge.assertDoesNotExist()
        assertEquals(UpdateState.Available(release), updater.state.value)
        val restored = updater()
        compose.waitUntil(5000) { restored.state.value is UpdateState.Available }
        compose.runOnIdle { restored.checkWhenDue() }
        assertEquals(release.version, restored.seenVersion.value)
        assertEquals(UpdateState.Available(release), restored.state.value)
        clock += 86_399_999L
        revisit()
        assertEquals(1, calls.get())
        latest = release.copy(version = "45.6.8")
        clock++
        revisit()
        compose.waitUntil(5000) { updater.state.value == UpdateState.Available(latest) }
        compose.onNodeWithText(target.getString(R.string.update_reminder, latest.version)).assertIsDisplayed()
        assertEquals(2, calls.get())
    }

    @Test fun onlyExplicitDownloadRequestsTheApk() {
        val requests = AtomicInteger()
        val store = UpdateDownload(context) {
            requests.incrementAndGet()
            // Stop before handing the fake version to the system download service.
            throw IOException("intercepted test download")
        }
        val updater = AppUpdater(context, YogurtApplication.instance.preferencesRepository, { release }, store)
        compose.setContent { rememberUpdateBadge(updater, visible.value, busy = false)?.invoke() }
        compose.waitUntil(5000) { badge.isDisplayed() }
        badge.performClick()
        compose.onNodeWithText("Release notes").assertIsDisplayed()
        assertEquals(0, requests.get())
        assertNull(store.pending())
        compose.onNodeWithText(target.getString(R.string.update_download_version, release.version)).performClick()
        compose.waitUntil(5000) { updater.state.value == UpdateState.Error.DOWNLOAD }
        assertEquals(1, requests.get())
        badge.assertDoesNotExist()
    }

    @Test fun disablingSurvivesRestartAndDoesNotBlockManualChecks() {
        val initial = updater()
        compose.runOnIdle { initial.setAutomaticChecks(false) }
        val restored = updater()
        compose.setContent { rememberUpdateBadge(restored, visible.value, busy = false)?.invoke() }
        compose.waitUntil(5000) { restored.state.value == UpdateState.Idle }
        revisit()
        assertFalse(restored.automaticChecks.value)
        assertEquals(0, calls.get())
        compose.runOnIdle { restored.check() }
        compose.waitUntil(5000) { restored.state.value is UpdateState.Available }
        badge.assertDoesNotExist()
        assertEquals(1, calls.get())
        compose.runOnIdle { restored.setAutomaticChecks(true) }
        badge.assertIsDisplayed()
        assertEquals(1, calls.get())
    }

    @Test fun failedSilentCheckDoesNotShowAnErrorOrLoop() {
        val updater = updater { throw IOException("offline") }
        compose.setContent { rememberUpdateBadge(updater, visible.value, busy = false)?.invoke() }
        compose.waitUntil(5000) { calls.get() == 1 }
        revisit()
        badge.assertDoesNotExist()
        assertEquals(UpdateState.Idle, updater.state.value)
        assertEquals(1, calls.get())
        compose.runOnIdle { updater.check() }
        compose.waitUntil(5000) { updater.state.value == UpdateState.Error.CHECK }
        assertEquals(2, calls.get())
    }

    @Test fun playingDefersUntilNextLibraryVisit() = deferredDuring(Activity.PLAYBACK)
    @Test fun multiSelectionDefersUntilNextLibraryVisit() = deferredDuring(Activity.SELECTION)
    @Test fun draggingGridDefersUntilNextLibraryVisit() = deferredDuring(Activity.DRAG)

    private enum class Activity { PLAYBACK, SELECTION, DRAG }

    private fun deferredDuring(activity: Activity) {
        val gate = CountDownLatch(1)
        val updater = updater { check(gate.await(15, TimeUnit.SECONDS)); release }
        val updates = GitHubUpdates { updater }
        val db = Room.inMemoryDatabaseBuilder(target, YogurtDatabase::class.java).build()
        val vm = compose.runOnUiThread { LibraryViewModel(LibraryRepository(db)) }
        val playing = mutableStateOf(false)
        val grid = compose.onNode(hasScrollToIndexAction())
        try {
            runBlocking {
                for (i in 1..30) db.workDao().insertWork(Work("album$i", "Album $i", createdAt = i.toLong()))
            }
            compose.setContent {
                LibraryScreen(viewModel = vm, updates = updates, visible = visible.value, playing = playing.value)
            }
            compose.waitUntil(5000) { compose.onNodeWithText("Album 30").isDisplayed() }
            compose.waitUntil(5000) { calls.get() == 1 }
            assertEquals(UpdateState.Idle, updater.state.value)
            when (activity) {
                Activity.PLAYBACK -> compose.runOnIdle { playing.value = true }
                Activity.SELECTION -> compose.runOnIdle { vm.selectWorks(setOf("album30")) }
                Activity.DRAG -> grid.performTouchInput { down(center); moveBy(Offset(0f, -180f)) }
            }
            compose.waitForIdle()
            gate.countDown()
            compose.waitUntil(5000) { updater.state.value is UpdateState.Available }
            badge.assertDoesNotExist()
            when (activity) {
                Activity.PLAYBACK -> compose.runOnIdle { playing.value = false }
                Activity.SELECTION -> compose.runOnIdle { vm.selectWorks(emptySet()) }
                Activity.DRAG -> grid.performTouchInput { up() }
            }
            badge.assertDoesNotExist()
            revisit()
            compose.waitUntil(5000) { badge.isDisplayed() }
            assertEquals(1, calls.get())
        } finally {
            gate.countDown()
            vm.viewModelScope.cancel()
            db.close()
        }
    }
}
