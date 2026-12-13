package cc.onsei.yogurt.ui.player

import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import cc.onsei.yogurt.R
import cc.onsei.yogurt.subtitle.Cue
import cc.onsei.yogurt.subtitle.revised
import cc.onsei.yogurt.translation.ScriptSaveResult
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ScriptEditingTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val initial = listOf(Cue(0.0, 1.0, "The CAT"), Cue(1.0, 2.0, "cat cat"))
    private var lines by mutableStateOf(initial)

    private fun open() {
        val editor = ScriptEditor(1, false, null) { snapshot, changes, result ->
            assertEquals(snapshot, lines)
            lines = lines.revised(changes)
            result(ScriptSaveResult.SAVED)
        }
        compose.setContent { ScriptReaderView(lines, 0, false, {}, editor = editor) {} }
    }

    private fun tap(id: Int) = compose.onNode(hasClickAction() and hasText(context.getString(id))).performClick()
    private fun hold(text: String) = compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnLongClick)

    @Test fun editsCopiesAndRestoresOnlySelectedLine() {
        open()
        hold("The CAT")
        tap(R.string.script_copy)
        compose.runOnIdle {
            assertEquals("The CAT", context.getSystemService(android.content.ClipboardManager::class.java)
                .primaryClip!!.getItemAt(0).text.toString())
        }
        hold("The CAT")
        tap(R.string.script_edit)
        compose.onNode(hasSetTextAction()).performTextReplacement("A dog")
        tap(R.string.script_save)
        compose.onNodeWithText("A dog").assertExists()
        hold("A dog")
        tap(R.string.script_restore)
        tap(R.string.script_restore)
        compose.runOnIdle { assertEquals(initial, lines) }
    }

    @Test fun previewAndCancelLeaveTextUntouchedAndReplaceAllRequiresConfirmation() {
        open()
        compose.onNodeWithContentDescription(context.getString(R.string.script_find_replace)).performClick()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("cat")
        compose.onAllNodes(hasSetTextAction())[1].performTextInput("dog")
        compose.onAllNodes(hasSetTextAction())[1].performImeAction()
        compose.waitUntil(5000) {
            compose.onAllNodesWithText(context.getString(R.string.script_matches, 3, 2)).fetchSemanticsNodes().isNotEmpty()
        }
        val results = compose.onNode(hasScrollToIndexAction() and hasAnyAncestor(isDialog()))
        results.performScrollToNode(hasText("dog dog"))
        compose.onNodeWithText("dog dog").assertExists()
        results.performScrollToIndex(0)
        tap(R.string.script_replace_all)
        tap(android.R.string.cancel)
        compose.runOnIdle { assertEquals(initial, lines) }
        compose.onAllNodesWithText(context.getString(R.string.script_replace_one))[0].performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText(context.getString(R.string.script_matches, 2, 1)).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("The dog", lines.first().text)
        tap(R.string.script_replace_all)
        compose.onNode(hasText(context.getString(R.string.script_replace_all)) and hasClickAction() and
            hasAnySibling(hasText(context.getString(android.R.string.cancel)))).performClick()
        compose.runOnIdle {
            assertEquals(listOf("The dog", "dog dog"), lines.map { it.text })
            assertEquals(initial.map { it.text }, lines.map { it.originalText })
        }
    }
}
