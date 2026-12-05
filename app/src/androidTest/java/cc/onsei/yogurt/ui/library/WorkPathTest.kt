package cc.onsei.yogurt.ui.library

import android.content.ClipboardManager
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityEvent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.data.db.YogurtDatabase
import cc.onsei.yogurt.data.model.Work
import cc.onsei.yogurt.data.repository.LibraryRepository
import cc.onsei.yogurt.data.repository.workPathForCopy
import java.io.File
import java.util.UUID
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WorkPathTest {
    @get:Rule val compose = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val authority = "com.android.externalstorage.documents"

    @Test fun filePathsAndOpaqueDocumentsKeepTheirFullLocation() {
        val file = File("/storage/emulated/0/共享/My #100%")
        val opaque = DocumentsContract.buildTreeDocumentUri("example.documents", "opaque:42").toString()
        val top = DocumentsContract.buildTreeDocumentUri(authority, "primary:Music")
        assertEquals(file.path, workPathForCopy(context, file.path))
        assertEquals(file.path, workPathForCopy(context, Uri.fromFile(file).toString()))
        assertEquals(opaque, workPathForCopy(context, opaque))
        assertEquals(File(Environment.getExternalStorageDirectory(), "Music").path,
            workPathForCopy(context, top.toString()))
    }

    @Test fun singleSelectionCopiesAndShowsTheNestedWorkDirectory() {
        val name = "work-path-${UUID.randomUUID()}"
        val db = YogurtDatabase.open(context, name)
        val vm = compose.runOnUiThread { LibraryViewModel(LibraryRepository(db)) }
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "primary:test/dldr")
        val relative = "test/dldr/ABC/巢狀作品 #100%/第一部分/特典音聲/RJ001"
        val nested = DocumentsContract.buildDocumentUriUsingTree(tree, "primary:$relative")
        val expected = File(Environment.getExternalStorageDirectory(), relative).path
        try {
            runBlocking {
                db.workDao().insertWork(Work("alpha", "Alpha", localPath = nested.toString()))
                db.workDao().insertWork(Work("beta", "Beta", localPath = "/other/Beta"))
            }
            compose.setContent { LibraryScreen(viewModel = vm) }
            compose.waitUntil(5000) { vm.uiState.value.filteredWorks.size == 2 }
            val copy = compose.onNodeWithText(context.getString(R.string.copy_work_path))
            copy.assertDoesNotExist()
            compose.onNodeWithText("Alpha").performTouchInput { longClick() }
            instrumentation.uiAutomation.executeAndWaitForEvent({ copy.performClick() }, { event ->
                event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED &&
                    event.text.any { it.toString() == expected }
            }, 5000)
            compose.runOnIdle {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                assertEquals(expected, clip?.getItemAt(0)?.text?.toString())
            }
            compose.onNodeWithText("Beta").performClick()
            copy.assertDoesNotExist()
            compose.onNodeWithText("Alpha").performClick()
            copy.assertIsDisplayed()
        } finally {
            vm.viewModelScope.cancel()
            db.close()
            context.deleteDatabase(name)
        }
    }
}
