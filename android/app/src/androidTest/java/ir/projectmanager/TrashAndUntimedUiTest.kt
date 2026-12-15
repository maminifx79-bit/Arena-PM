package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TrashAndUntimedUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun manualEmptyTrashDeletesAllTrashedTasksPermanently() {
        val dao = rule.activity.store.records()
        val trashed = Task(title = "کار آزمایشی سطل", due_date = "1999-01-01")
        runBlocking {
            dao.save(trashed, emptyList(), emptyList(), emptyList())
            dao.trash(trashed.id, true)
        }
        try {
            rule.waitUntil(8000) { runBlocking { dao.task(trashed.id)?.deleted_at != null } }
            rule.onNodeWithText(tr("Projects", "پروژه‌ها")).performClick()
            rule.waitUntil(8000) { rule.onAllNodesWithText(tr("Trash", "سطل بازیابی")).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText(tr("Trash", "سطل بازیابی")).performClick()
            rule.waitUntil(8000) { rule.onAllNodesWithText("کار آزمایشی سطل").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText("کار آزمایشی سطل").assertIsDisplayed()
            rule.onNodeWithTag("emptyTrash").performClick()
            rule.waitUntil(5000) { rule.onAllNodesWithTag("confirmEmptyTrash").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("confirmEmptyTrash").performClick()
            rule.waitUntil(8000) { runBlocking { dao.task(trashed.id) == null } }
            rule.waitUntil(5000) { rule.onAllNodesWithText(tr("Trash is empty", "سطل بازیابی خالی است")).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText(tr("Trash is empty", "سطل بازیابی خالی است")).assertIsDisplayed()
        } finally {
            runBlocking { dao.deleteFromTrash(trashed.id) }
        }
    }

    @Test fun untimedVoiceCaptureFromTodaySavesWithoutTimeOrReminder() {
        val today = LocalDate.now(ZoneId.of("Asia/Tehran"))
        val rows = QuickParser.parse(
            "خرید نان تازه",
            today,
            emptyList(),
            voice = true,
            defaultDay = today,
            schedulePrefs = mapOf("automatic" to "-30")
        )
        val receipt = runBlocking { rule.activity.store.saveSuggestions(rows, ZoneId.of("Asia/Tehran"), true, newId()) }
        try {
            val saved = runBlocking { rule.activity.store.records().task(receipt.tasks.single())!! }
            assertEquals(today.toString(), saved.due_date)
            assertNull(saved.due_time)
            assertNull(saved.due_at_utc)
            assertTrue(runBlocking { rule.activity.store.records().reminders(saved.id).isEmpty() })
            assertTrue(runBlocking { rule.activity.store.records().tasksIncludingTrash().first().any { it.id == saved.id } })
        } finally {
            runBlocking {
                rule.activity.store.undoCapture(receipt)
                receipt.tasks.forEach { rule.activity.store.records().deleteFromTrash(it) }
            }
        }
    }
}
