package cc.onsei.yogurt.ui.downloads

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import cc.onsei.yogurt.YogurtApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class DownloadOrderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun newestWorkFirstAndRetryKeepsItsPosition() = runBlocking {
        val app = YogurtApplication.instance
        assumeTrue(app.packageName.endsWith(".benchmark"))
        val downloads = app.downloadManager
        val first = "RJ99999981"
        val second = "RJ99999980"
        val dao = app.database.downloadDao()
        check(dao.get(first) == null && dao.get(second) == null)

        fun top(title: String) = compose.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top
        try {
            // Record failed starts without connecting to DLsite.
            downloads.startDenied(first, "First").join()
            val addedAt = checkNotNull(dao.get(first)).addedAt
            assertTrue(addedAt > 0)
            downloads.startDenied(second, "Second").join()
            compose.setContent { DownloadsScreen() }
            assertTrue(top("Second") < top("First"))

            downloads.startDenied(first, "First").join()
            assertEquals(addedAt, checkNotNull(dao.get(first)).addedAt)
            assertTrue(top("Second") < top("First"))

            downloads.cancel(first).join()
            downloads.startDenied(first, "Re-added").join()
            assertTrue(top("Re-added") < top("Second"))
        } finally {
            downloads.cancel(first).join()
            downloads.cancel(second).join()
        }
    }
}
