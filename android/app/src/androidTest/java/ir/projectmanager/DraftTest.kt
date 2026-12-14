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

    @Test fun editingAfterAnotherWriterKeepsItsDraftWhenLeaving() {
        val dao = rule.activity.store.records()
        val old = Setting("capture.draft","کار قبلی",100L)
        val newer = old.copy(value = "متن جدید در پنجره دیگر",updated_at = 200L)
        val previous = runBlocking { dao.draftSnapshot().first() }
        try {
            runBlocking { dao.storeSettings(listOf(old)) }
            rule.onNodeWithTag("newTask").performClick()
            rule.waitUntil(8000) { rule.onAllNodesWithTag("resumeDraft").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("resumeDraft").performClick()
            rule.onNodeWithTag("quickInput").assertTextContains(old.value)
            runBlocking { dao.storeSettings(listOf(newer)) }
            rule.onNodeWithTag("quickInput").performTextReplacement("ویرایش دیرهنگام")
            rule.waitUntil(8000) { rule.onAllNodesWithTag("leaveUnsaved").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("quickInput").assertTextContains("ویرایش دیرهنگام")
            rule.onNodeWithTag("leaveUnsaved").performClick()
            rule.waitUntil(8000) { rule.onAllNodesWithTag("quickInput").fetchSemanticsNodes().isEmpty() }
            assertEquals(newer,runBlocking { dao.draftSnapshot().first() })
        } finally {
            runBlocking {
                if (previous == null) dao.forgetDraft() else dao.storeSettings(listOf(previous))
            }
        }
    }

    @Test fun successfulOlderCaptureCannotConsumeNewerDraft() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val seen = Setting("capture.draft","گزارش بنویسم",100L)
            val newer = seen.copy(updated_at = 200L)
            dao.storeSettings(listOf(seen))
            val snapshot = dao.draftSnapshot().first()
            assertEquals(seen,snapshot)
            dao.storeSettings(listOf(newer))
            assertTrue(runCatching { dao.writeDraft(snapshot,"ویرایش دیرهنگام") }.exceptionOrNull() is StaleCaptureDraft)
            assertTrue(runCatching { dao.writeDraft(null,"ورودی مستقل") }.exceptionOrNull() is StaleCaptureDraft)
            val receipt = db.saveSuggestions(listOf(Suggestion(seen.value,null,null)),ZoneId.of("UTC"),false,newId(),draft = snapshot)
            assertEquals(1,receipt.tasks.size)
            assertEquals(newer,dao.draftSnapshot().first())
            assertEquals(0,dao.consumeDraft("متن دیگر",newer.updated_at))
            assertEquals(1,dao.consumeDraft(newer.value,newer.updated_at))
            assertNull(dao.draftSnapshot().first())
            val first = dao.writeDraft(null,"پیش‌نویس اول")
            val second = dao.writeDraft(first,"پیش‌نویس دوم")
            assertTrue(second.updated_at > first.updated_at)
            assertEquals(second,dao.draftSnapshot().first())
        } finally { db.close() }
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
