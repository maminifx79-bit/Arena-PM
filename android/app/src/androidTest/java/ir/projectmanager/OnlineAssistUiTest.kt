package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class OnlineAssistUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Before fun resetOffline() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            ctx.db().records().storeSettings(listOf(Setting("online.assist", "false")))
            CloudVault.save(ctx, OnlineConfig())
        }
    }

    @After fun cleanOffline() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        runBlocking {
            ctx.db().records().storeSettings(listOf(Setting("online.assist", "false")))
            CloudVault.save(ctx, OnlineConfig())
        }
    }

    @Test fun topSwitchTogglesOnOffDirectlyWithoutSetupForm() {
        ui.onNodeWithTag("onlineSwitch").assertIsDisplayed()

        // Single tap immediately enables Online+ with zero setup dialog or key prompt
        ui.onNodeWithTag("onlineSwitch").performClick()
        ui.onAllNodesWithTag("onlineBaseUrl").assertCountEquals(0)
        ui.onAllNodesWithTag("onlineSecret").assertCountEquals(0)

        ui.waitUntil(5_000) {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            runBlocking { ctx.db().records().setting("online.assist") == "true" }
        }

        // Open QuickAdd -> onlineAnalyzeTasks is immediately available
        ui.onNodeWithTag("newTask").performClick()
        ui.onNodeWithTag("quickInput").performTextInput("فردا خرید شیر")
        ui.onNodeWithTag("onlineAnalyzeTasks").assertIsDisplayed()
        ui.onNodeWithTag("closeCapture").performClick()

        // Navigate to Notes -> top switch is visible and NoteEditor shows online chips
        ui.onAllNodesWithText(tr("Notes", "یادداشت")).onFirst().performClick()
        ui.onNodeWithTag("onlineSwitch").assertIsDisplayed()
        ui.onNodeWithTag("newNote").performClick()
        ui.onNodeWithTag("noteBody").performTextInput("یادداشت آزمایشی")
        ui.onNodeWithTag("onlineNoteFormat").assertIsDisplayed()
        ui.onNodeWithTag("onlineNoteSummary").assertIsDisplayed()
        ui.onNodeWithTag("onlineNoteTasks").assertIsDisplayed()
        ui.onNodeWithTag("saveNote").performClick()

        // Single tap toggles back OFF -> pure offline mode hides online chips while keeping offline intact
        ui.onNodeWithTag("onlineSwitch").performClick()
        ui.waitUntil(5_000) {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            runBlocking { ctx.db().records().setting("online.assist") == "false" }
        }
        ui.onNodeWithTag("newNote").performClick()
        ui.onNodeWithTag("noteBody").performTextInput("متن آفلاین")
        ui.onAllNodesWithTag("onlineNoteFormat").assertCountEquals(0)
        ui.onNodeWithTag("saveNote").performClick()
    }
}
