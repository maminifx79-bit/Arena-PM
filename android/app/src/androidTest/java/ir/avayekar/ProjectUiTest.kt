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
        rule.onNodeWithText("پروژهٔ جدید").performClick()
        rule.onNodeWithText("نام پروژه").performTextInput("SUNFALL")
        rule.onNodeWithText("ذخیره").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithText("SUNFALL").fetchSemanticsNodes().size == 1 && rule.onAllNodesWithText("ذخیره").fetchSemanticsNodes().isEmpty() }
        val node = rule.onNodeWithText("SUNFALL").assertIsDisplayed().fetchSemanticsNode()
        assertEquals(LayoutDirection.Rtl, node.layoutInfo.layoutDirection)
    }
}
