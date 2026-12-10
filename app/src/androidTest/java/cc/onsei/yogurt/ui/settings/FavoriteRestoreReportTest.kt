package cc.onsei.yogurt.ui.settings

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.YogurtApplication
import cc.onsei.yogurt.data.repository.FavoriteBackup
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class FavoriteRestoreReportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun opensSkippedListAfterRestore() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as YogurtApplication
        val exported = ByteArrayOutputStream()
        runBlocking { FavoriteBackup(app.database).export(exported) }
        val backup = JSONObject(exported.toString("UTF-8"))
        val key = "missing-report-" + System.nanoTime()
        backup.getJSONArray("works").put(JSONObject().put("id", key).put("title", "Missing audio drama").put("product", key))
        backup.getJSONArray("collections").getJSONObject(0).getJSONArray("members").put(key)
        val file = File.createTempFile("restore-report", ".json", app.cacheDir)
        try {
            file.writeText(backup.toString())
            val model = FavoriteBackupModel()
            compose.setContent { FavoriteBackupSettings(model) }
            compose.runOnUiThread { model.run(Uri.fromFile(file), restore = true) }
            compose.waitUntil(5000) { model.skipped.any { it.product == key } }
            compose.onNodeWithText(app.getString(R.string.favorite_skipped_works)).performClick()
            compose.onNodeWithText("Missing audio drama").assertIsDisplayed()
            compose.onNodeWithText(key).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.favorite_skip_missing)).assertIsDisplayed()
        } finally {
            file.delete()
        }
    }
}
