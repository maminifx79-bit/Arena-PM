package ir.projectmanager

import android.app.NotificationManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LanguageTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun switchTo(code: String, settings: String, destination: String) {
        rule.onNodeWithContentDescription(settings).performClick()
        rule.onNodeWithTag("language-$code").performClick()
        rule.onNodeWithTag("saveSettings").performClick()
        rule.waitUntil(12000) { rule.onAllNodesWithContentDescription(destination).fetchSemanticsNodes().isNotEmpty() &&
            rule.onAllNodesWithTag("saveSettings").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun switchBothDirectionsAndKeepContent() {
        val dao = rule.activity.store.records()
        val before = runBlocking { dao.projects().first() }
        val channels = rule.activity.getSystemService(NotificationManager::class.java)
        try {
            assertEquals("en",UiLanguage.code)
            rule.onNodeWithText("Projects").performClick()
            switchTo("fa","Settings","تنظیمات")
            rule.activityRule.scenario.recreate()
            rule.waitUntil(8000) { rule.onAllNodesWithContentDescription("تنظیمات").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(LayoutDirection.Rtl,rule.onNodeWithContentDescription("تنظیمات").fetchSemanticsNode().layoutInfo.layoutDirection)
            assertEquals("یادآورها",channels.getNotificationChannel("reminders").name.toString())
            rule.onNodeWithContentDescription("تنظیمات").performClick()
            rule.onNodeWithTag("about").performClick()
            rule.onNodeWithTag("author").assertTextContains("محمد امینی",substring = true)
            rule.onNodeWithText("Project Manager").assertExists()
            rule.onNodeWithTag("closeAbout").performClick()
            rule.onNodeWithText("انصراف").performClick()
            switchTo("en","تنظیمات","Settings")
            assertEquals(LayoutDirection.Ltr,rule.onNodeWithContentDescription("Settings").fetchSemanticsNode().layoutInfo.layoutDirection)
            assertEquals("Reminders",channels.getNotificationChannel("reminders").name.toString())
            assertEquals(before,runBlocking { dao.projects().first() })
        } finally {
            if (UiLanguage.persian) rule.runOnUiThread { UiLanguage.apply(rule.activity.applicationContext,"en") }
        }
    }
}
