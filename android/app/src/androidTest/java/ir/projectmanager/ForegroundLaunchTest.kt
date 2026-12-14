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
