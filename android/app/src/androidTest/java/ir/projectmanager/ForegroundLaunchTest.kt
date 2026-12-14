package ir.projectmanager

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test

class ForegroundLaunchTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @OptIn(ExperimentalTestApi::class)
    @Test fun rapidTypingBeforeCursorMotionDoesNotLoseText() {
        rule.onNodeWithTag("newTask").performClick()
        val field = rule.onNodeWithTag("quickInput")
        field.performClick()
        field.performTextClearance()
        field.performKeyInput {
            repeat(8) {
                pressKey(androidx.compose.ui.input.key.Key.A)
                pressKey(androidx.compose.ui.input.key.Key.DirectionRight)
            }
        }
        field.assertTextContains("aaaaaaaa")
        field.performTextClearance()
        rule.onNodeWithTag("closeCapture").performClick()
    }
    @Test fun rotatingTheEditorKeepsItsWindowAndText() {
        val original = rule.activity
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val portrait = original.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val target = if (portrait) android.content.res.Configuration.ORIENTATION_LANDSCAPE
            else android.content.res.Configuration.ORIENTATION_PORTRAIT
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("جلسه فردا")
        try {
            val rotation = if (portrait) android.app.UiAutomation.ROTATION_FREEZE_90 else android.app.UiAutomation.ROTATION_FREEZE_0
            check(automation.setRotation(rotation))
            rule.waitUntil(10000) { original.resources.configuration.orientation == target }
            rule.waitForIdle()
            assertSame(original,rule.activity)
            rule.onNodeWithTag("quickInput").assertTextContains("جلسه فردا")
            rule.onNodeWithTag("quickInput").performTextClearance()
        } finally {
            automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
            automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        }
        rule.onNodeWithTag("closeCapture").performClick()
    }
    @Test fun reopenKeepsTheActiveEditor() {
        val original = rule.activity
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("بررسی پیش نویس")
        val monitor = InstrumentationRegistry.getInstrumentation()
        rule.runOnIdle { original.startActivity(Intent(original,MainActivity::class.java)) }
        monitor.waitForIdleSync()
        rule.waitForIdle()
        assertSame(original,rule.activity)
        rule.onNodeWithTag("quickInput").assertTextContains("بررسی پیش نویس")
        rule.onNodeWithTag("quickInput").performTextClearance()
        rule.onNodeWithTag("closeCapture").performClick()
    }
}
