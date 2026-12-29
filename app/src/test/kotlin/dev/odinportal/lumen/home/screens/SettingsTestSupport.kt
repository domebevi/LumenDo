package dev.odinportal.lumen.home.screens

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey

/**
 * Shows [key]'s place in Settings by touch: its category (always on the left), the page it is in when it has one, then its
 * rows scrolled to it if it is off screen.
 */
fun ComposeContentTestRule.showSettingsRow(key: String) {
    val group = settingsGroupOf(key)
    onNodeWithTag(group.category.key).performScrollTo().performClick()
    waitForIdle()
    if (group.parent != null) {
        scrollToSettingsRow(group.pageKey)
        onNodeWithTag(group.pageKey).performClick()
        waitForIdle()
    }
    scrollToSettingsRow(key)
}

private fun ComposeContentTestRule.scrollToSettingsRow(key: String) {
    if (onAllNodesWithTag(key).fetchSemanticsNodes().isNotEmpty()) return
    onNode(hasScrollToKeyAction()).performScrollToKey(key)
    waitForIdle()
}

/** Focuses the settings row [key] without activating it: its caption shows only while it is focused. */
fun ComposeContentTestRule.focusSettingsRow(key: String) {
    onNodeWithTag(key).performSemanticsAction(SemanticsActions.RequestFocus)
    waitForIdle()
}
