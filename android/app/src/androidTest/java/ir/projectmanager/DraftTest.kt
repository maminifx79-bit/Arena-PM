package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.time.ZoneId

class DraftTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun draftSurvivesRecreationAndClearsOnlyAfterCommit() {
        val text = "فردا دفتر قرمز بخرم"
        val dao = rule.activity.store.records()
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput(text)
        rule.onNodeWithTag("closeCapture").performClick()
        rule.waitUntil(8000) { rule.onAllNodesWithTag("quickInput").fetchSemanticsNodes().isEmpty() }
        assertEquals(text,runBlocking { dao.draftText().first() })
        rule.activityRule.scenario.recreate()
        rule.onNodeWithTag("newTask").performClick()
        rule.waitUntil(8000) { rule.onAllNodesWithTag("resumeDraft").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("resumeDraft").assertIsDisplayed().performClick()
        rule.onNodeWithTag("quickInput").assertTextContains(text)
        rule.awaitCapturePreview()
        assertEquals(text,runBlocking { dao.draftText().first() })
        rule.onNodeWithTag("confirmQuick").assertIsEnabled().performClick()
        rule.waitUntil(8000) { runBlocking { dao.draftText().first() == null } }
    }

    @Test fun staleProjectSuggestionCannotCreateDuplicateOrEraseDraft() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val row = Suggestion("گزارش",null,null,newProject="ماه آبی",namedProject=true)
            db.saveSuggestions(listOf(row),ZoneId.of("UTC"),true,newId(),true)
            db.records().storeSettings(listOf(Setting("capture.draft","متن تازه")))
            val retry = row.copy(newProject="ماه‌آبی")
            assertTrue(runCatching { db.saveSuggestions(listOf(retry),ZoneId.of("UTC"),true,newId(),true) }.isFailure)
            assertEquals("متن تازه",db.records().draftText().first())
            assertEquals(1,db.records().projects().first().size)
            assertEquals(1,db.records().tasksIncludingTrash().first().size)
        } finally { db.close() }
    }
}
