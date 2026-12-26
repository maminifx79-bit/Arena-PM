package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class ReminderCenterTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun repeatedNavigationKeepsOneWindowAndLiveRows() {
        val db = rule.activity.store
        val dao = db.records()
        val due = System.currentTimeMillis() + 3600000
        val task = Task(title = "پیگیری تأییدیه",due_at_utc = due)
        val note = Note(title = "یادداشت جلسه فردا",remind = due+60000)
        fun open() {
            rule.onNodeWithContentDescription("Reminders").performClick()
            rule.onNodeWithTag("reminderList").assertIsDisplayed()
            rule.onAllNodes(isDialog()).assertCountEquals(0)
        }
        repeat(5) {
            open()
            rule.onNodeWithTag("closeReminders").performClick()
        }
        open()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        open()
        rule.onNodeWithText("Notification settings").performClick()
        rule.onNodeWithTag("saveSettings").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        open()
        try {
            runBlocking {
                dao.save(task,emptyList(),emptyList(),listOf(0))
                db.notes().save(note)
            }
            rule.waitUntil(8000) { rule.onAllNodesWithText(note.title).fetchSemanticsNodes().isNotEmpty() }
            rule.mainClock.advanceTimeBy(15100)
            rule.onNodeWithText(task.title).assertExists()
            rule.onNodeWithText(note.title).assertExists()
            runBlocking { db.notes().remove(note.id) }
            rule.waitUntil(8000) { rule.onAllNodesWithText(note.title).fetchSemanticsNodes().isEmpty() }
            rule.onNodeWithText(task.title).performClick()
            rule.onNodeWithTag("shiftDay1").assertExists()
        } finally {
            runBlocking { dao.trash(task.id,true); db.notes().remove(note.id) }
        }
    }

    @Test fun pastDueShowsTruthfulDeliveryStatus() {
        val db = rule.activity.store
        val dao = db.records()
        val pastAt = System.currentTimeMillis() - 120_000L
        val notifiedTask = Task(title = "کار اعلان‌شده", due_at_utc = pastAt)
        val unnotifiedTask = Task(title = "کار اعلان‌نشده", due_at_utc = pastAt - 1000L)
        try {
            lateinit var notifiedId: String
            runBlocking {
                dao.save(notifiedTask, emptyList(), emptyList(), listOf(0))
                dao.save(unnotifiedTask, emptyList(), emptyList(), listOf(0))
                notifiedId = dao.reminders(notifiedTask.id).single().id
                rule.activity.getSharedPreferences("alarm-queue", android.content.Context.MODE_PRIVATE)
                    .edit().putLong("t:$notifiedId", -pastAt).commit()
                AlertLedger.snapshot(rule.activity)
            }
            rule.onNodeWithContentDescription("Reminders").performClick()
            rule.waitUntil(8000) {
                rule.onAllNodesWithText(notifiedTask.title).fetchSemanticsNodes().isNotEmpty() &&
                    rule.onAllNodesWithText(unnotifiedTask.title).fetchSemanticsNodes().isNotEmpty()
            }
            rule.onNodeWithText("Notified").assertExists()
            rule.onNodeWithText("Not notified").assertExists()
        } finally {
            runBlocking {
                dao.trash(notifiedTask.id, true)
                dao.trash(unnotifiedTask.id, true)
            }
        }
    }
}
