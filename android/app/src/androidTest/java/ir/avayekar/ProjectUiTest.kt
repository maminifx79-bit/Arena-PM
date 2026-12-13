package ir.avayekar

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ProjectUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun latinNameInPersianUi() {
        rule.onNodeWithText("پروژه‌ها").performClick()
        rule.onNodeWithTag("newProject").assertIsDisplayed().performClick()
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("SUNFALL")
        rule.onNodeWithText("ذخیره",useUnmergedTree = true).performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("SUNFALL",useUnmergedTree = true).fetchSemanticsNodes().size == 1 && rule.onAllNodesWithText("ذخیره",useUnmergedTree = true).fetchSemanticsNodes().isEmpty() }
        val node = rule.onNodeWithText("SUNFALL",useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode()
        assertEquals(LayoutDirection.Rtl, node.layoutInfo.layoutDirection)
    }
}
