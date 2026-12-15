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

    @Test fun topSwitchVisibleOnTasksAndNotesAndTogglesCleanly() {
        ui.onNodeWithTag("onlineSwitch").assertIsDisplayed()

        // Tapping while unconfigured opens setup dialog
        ui.onNodeWithTag("onlineSwitch").performClick()
        ui.onNodeWithTag("onlineBaseUrl").assertIsDisplayed()
        ui.onNodeWithTag("onlineSecret").performScrollTo().performTextInput("unit-test-credential-value")
        ui.onNodeWithTag("saveOnlineConfig").performClick()

        // Switch is now ON and persisted
        ui.waitUntil(5_000) {
            val ctx = InstrumentationRegistry.getInstrumentation().targetContext
            runBlocking { ctx.db().records().setting("online.assist") == "true" }
        }

        // Open QuickAdd -> onlineAnalyzeTasks appears when text is typed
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

        // Toggle switch back OFF -> pure offline mode hides online chips while keeping offline features intact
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
