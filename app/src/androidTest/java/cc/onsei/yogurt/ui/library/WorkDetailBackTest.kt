package cc.onsei.yogurt.ui.library

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso.pressBack
import cc.onsei.yogurt.MainActivity
import cc.onsei.yogurt.ui.revealListItem
import androidx.compose.ui.semantics.SemanticsActions
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import java.nio.file.Files

class WorkDetailBackTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun toolbarExitsWhileFolderAndSystemBackGoUpOneLevel() {
        val app = compose.activity.application as YogurtApplication
        val dir = Files.createTempDirectory(app.cacheDir.toPath(), "nav-work").toFile()
        dir.resolve("Disc/Bonus").mkdirs()
        dir.resolve("Disc/Bonus/voice.wav").createNewFile()
        repeat(20) { i -> dir.resolve("Disc/Bonus/track-$i.wav").createNewFile() }
        val work = runBlocking { app.libraryRepository.importFromDirectory(app, dir).getOrThrow() }
        fun openWork() {
            compose.waitUntil(5000) { compose.onAllNodesWithText(work.title).fetchSemanticsNodes().size == 1 }
            compose.onNodeWithText(work.title).performSemanticsAction(SemanticsActions.OnClick)
        }
        fun openFolder(name: String) {
            compose.revealListItem(hasText(name)).performClick()
        }
        fun expectHeader(name: String) {
            compose.revealListItem(hasText(name)).assertIsDisplayed()
        }
        try {
            openWork()
            openFolder("Disc")
            openFolder("Bonus")
            compose.revealListItem(hasText(app.getString(R.string.track_count, 21))).performClick()
            compose.onNodeWithText("Disc/Bonus").assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.track_count, 21)).assertIsNotDisplayed()
            compose.onNodeWithContentDescription(app.getString(R.string.work_parent_folder)).performClick()
            expectHeader("Disc")
            openFolder("Bonus")
            pressBack()
            expectHeader("Disc")
            openFolder("Bonus")
            compose.onNodeWithContentDescription(app.getString(R.string.back_to_library)).performClick()
            openWork()
            expectHeader(app.getString(R.string.work_audio_folder))
            pressBack()
            compose.onNodeWithContentDescription(app.getString(R.string.back_to_library)).assertDoesNotExist()
            compose.revealListItem(hasText(work.title)).assertIsDisplayed()
        } finally {
            runBlocking { app.libraryRepository.deleteWork(work) }
            dir.deleteRecursively()
        }
    }
}
