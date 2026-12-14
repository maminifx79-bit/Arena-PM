package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class CalendarModeTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun navigationDoesNotResetDailyOrWeeklyMode() {
        rule.onNodeWithText("Upcoming").performClick()
        rule.onNodeWithContentDescription("Toggle calendar view").performClick()
        for (mode in listOf("Daily","Weekly","Monthly")) {
            rule.onNodeWithText(mode).performClick()
            for (action in listOf("Next","Previous")) {
                rule.onNodeWithText(action).performClick()
                rule.onNodeWithText(mode).assertIsSelected()
            }
        }
    }
}
