package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class NoteUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun openNoteFromCombinedReminderCenter() {
        val dao = rule.activity.store.notes()
        val item = Note(title = "بررسی یادآور مشترک",remind = System.currentTimeMillis()+120000)
        runBlocking { dao.save(item) }
        try {
            rule.onNodeWithContentDescription("Reminders").performClick()
            rule.waitUntil(7000) { rule.onAllNodesWithText(item.title,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithText(item.title,useUnmergedTree=true).performClick()
            rule.waitUntil(7000) { rule.onAllNodesWithTag("noteTitle").fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("noteTitle").assertTextContains(item.title)
            rule.onNodeWithTag("saveNote").performClick()
            rule.waitUntil(7000) { rule.onAllNodesWithTag("noteTitle").fetchSemanticsNodes().isEmpty() }
        } finally { runBlocking { dao.remove(item.id) } }
    }

    @Test fun independentProjectAndAutosave() {
        val dao = rule.activity.store.notes()
        rule.onNodeWithText("Notes").performClick()
        rule.onNodeWithTag("newBook").performClick()
        rule.onAllNodes(hasSetTextAction())[0].performTextInput("دفتر ایده‌ها")
        rule.onNodeWithText("Save",useUnmergedTree = true).performClick()
        rule.waitUntil(7000) { rule.onAllNodesWithText("دفتر ایده‌ها",useUnmergedTree = true).fetchSemanticsNodes().size >= 2 }
        rule.onNodeWithTag("newNote").performClick()
        rule.waitUntil(7000) { rule.onAllNodesWithTag("noteTitle").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("noteTitle").performClick()
        rule.onNodeWithTag("noteTitle").assertIsFocused()
        rule.onNodeWithTag("noteTitle").performTextInput("اولین نوشته")
        rule.onNodeWithTag("noteBody").performClick()
        rule.onNodeWithTag("noteBody").assertIsFocused()
        rule.onNodeWithTag("noteBody").performTextInput("پروژه تست فردا خرید کنم")
        rule.waitUntil(7000) { runBlocking { dao.list("فردا خرید").first().any { it.book != null && it.title == "اولین نوشته" } } }
        rule.onNodeWithTag("saveNote").performClick()
        rule.waitUntil(7000) { rule.onAllNodesWithTag("noteTitle").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithText("اولین نوشته",useUnmergedTree = true).assertExists()
    }
}
