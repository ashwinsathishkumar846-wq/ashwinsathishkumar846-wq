package com.dualcam

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Scripts in the running app: written, stored, renamed after a restart of the screen, and deleted. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ScriptFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    private fun text(s: String) = rule.waitUntilAtLeastOneExists(hasText(s), 20_000)
    private fun button(s: String) { rule.waitUntilAtLeastOneExists(hasContentDescription(s), 20_000); rule.onNodeWithContentDescription(s).performClick() }

    @Test fun writeRenameDelete() {
        val name = "Flow ${System.nanoTime() % 100_000}"
        button("Scripts"); button("New script")
        text("Title")
        rule.onNodeWithText("Title").performTextInput(name)
        rule.onNodeWithContentDescription("Script text").performTextInput("One two three. Four five six.")
        button("Preview teleprompter")
        rule.waitUntilAtLeastOneExists(hasContentDescription("Teleprompter"), 20_000)
        button("Pause"); button("Back")
        button("Back") // leaving stores the draft
        text(name)
        rule.activityRule.scenario.recreate()
        button("Rename $name")
        rule.waitUntilAtLeastOneExists(hasText("Rename script"), 20_000)
        rule.onNode(hasText(name) and androidx.compose.ui.test.hasSetTextAction()).performTextReplacement("$name renamed")
        rule.onNodeWithText("Rename").performClick()
        text("$name renamed")
        button("Delete $name renamed")
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntilDoesNotExist(hasText("$name renamed"), 20_000)
    }
}
