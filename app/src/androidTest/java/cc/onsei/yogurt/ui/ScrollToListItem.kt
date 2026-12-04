package cc.onsei.yogurt.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule

/** Wait for Room-backed rows and let the lazy list compose an initially off-screen item. */
internal fun ComposeContentTestRule.revealListItem(matcher: SemanticsMatcher): SemanticsNodeInteraction {
    waitUntil(5000) {
        try {
            onNode(hasScrollToIndexAction()).performScrollToNode(matcher)
            true
        } catch (_: AssertionError) {
            false
        }
    }
    return onNode(matcher).performScrollTo()
}
