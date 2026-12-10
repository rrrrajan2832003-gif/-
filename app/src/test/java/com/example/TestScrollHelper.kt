package com.example

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode

internal fun ComposeContentTestRule.scrollSettingsToTag(tag: String): SemanticsNodeInteraction {
    onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag(tag))
    waitForIdle()
    val node = onNodeWithTag(tag)
    node.performScrollTo()
    waitForIdle()
    return node
}
