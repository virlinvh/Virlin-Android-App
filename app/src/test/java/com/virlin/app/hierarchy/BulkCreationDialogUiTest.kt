package com.virlin.app.hierarchy

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.virlin.app.ui.hierarchy.BulkCreationDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28], qualifiers = "w411dp-h891dp")
class BulkCreationDialogUiTest {
    @get:Rule val compose = createComposeRule()

    private fun waitForPreviewText(text: String) {
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w360dp-h300dp")
    fun workstreamBulkKeepsActionsVisibleInKeyboardSizedViewport() {
        compose.setContent { MaterialTheme {
            BulkCreationDialog("New workstream in Base", "Workstream name", "base", {}, {}, startBulk = true)
        } }
        compose.onNodeWithTag("bulk_json_paste").performScrollTo()
            .performTextInput("""{"version":2,"items":[{"name":"First"}]}""")
        compose.onNodeWithText("Cancel").assertIsDisplayed()
        compose.onNodeWithText("Preview").assertIsDisplayed().performClick()
        waitForPreviewText("Edit input")
        compose.onNodeWithText("Edit input").assertIsDisplayed()
        compose.onNodeWithText("Add 1 items").assertIsDisplayed()
    }

    @Test fun workstreamPreviewShowsNestedTasksAndSubtasks() {
        compose.setContent { MaterialTheme {
            BulkCreationDialog("New WorkStream in Base", "Workstream name", "base", {}, {}, startBulk = true)
        } }
        compose.onNodeWithTag("bulk_json_paste")
            .performTextInput(com.virlin.app.domain.action.BulkHierarchy.example)
        compose.onNodeWithText("Preview", useUnmergedTree = true).performClick()
        waitForPreviewText("3 new items")
        compose.onNodeWithText("3 new items · hierarchy shown below").assertIsDisplayed()
        compose.onNodeWithText("Workstream: Phase 01").assertIsDisplayed()
        compose.onNodeWithText("    Task: Project management").assertIsDisplayed()
        compose.onNodeWithText("        Subtask: Implement Save and Save As").assertIsDisplayed()
        compose.onNodeWithText("Add 3 items").assertIsDisplayed()
    }

    @Test fun redesignedModesHelpAndPreviewRemainUsable() {
        compose.setContent { MaterialTheme {
            BulkCreationDialog("New workstream in Base", "Workstream name", "base", {}, {})
        } }
        compose.onNodeWithText("Add workstream").assertIsDisplayed()
        compose.onNodeWithText("Bulk").performClick()
        compose.onNodeWithTag("bulk_json_file_choose").assertIsDisplayed()
        compose.onNodeWithText("Choose JSON file").assertIsDisplayed()
        compose.onNodeWithContentDescription("Import format and AI prompt").performClick()
        compose.onNodeWithText("Import format").assertIsDisplayed()
        compose.onNodeWithText(com.virlin.app.domain.action.BulkHierarchy.prompt("workstreams")).assertExists()
        compose.onNodeWithText("AI instructions").assertExists()
        compose.onAllNodesWithText(com.virlin.app.domain.action.BulkHierarchy.example, substring = true)
            .assertCountEquals(3)
        compose.onNodeWithText("Copy AI prompt").performClick()
        compose.onNodeWithText("Import format").assertDoesNotExist()
        compose.onNodeWithTag("bulk_json_paste")
            .performTextInput("""{"version":1,"items":[{"name":"First"},{"name":"Second"}]}""")
        compose.onNodeWithText("Preview", useUnmergedTree = true).performClick()
        waitForPreviewText("2 new items")
        compose.onNodeWithText("2 new items · hierarchy shown below").assertIsDisplayed()
        compose.onNodeWithText("Workstream: First").assertIsDisplayed()
        compose.onNodeWithText("Workstream: Second").assertIsDisplayed()
        compose.onNodeWithText("Edit input").performClick()
        compose.onNodeWithTag("bulk_json_paste").assertTextContains("First", substring = true)
    }
}
