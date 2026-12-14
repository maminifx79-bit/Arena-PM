package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class DashboardMenuTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun menuStillNavigatesAndCloses() {
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Sort by priority").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Sort by time").assertExists()
        rule.onNodeWithText("All tasks").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Settings & backup").assertDoesNotExist()
    }
}
