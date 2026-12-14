package ir.projectmanager

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CommunicationUiTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun oneCardWithCompletePurposeAndNoAccidentalProject() {
        val dao = rule.activity.store.records()
        val before = runBlocking { dao.tasksIncludingTrash().first().size }
        val input = "با بهزاد تماس بگیرم و در مورد پروژه کوهستان و قیمت قرارداد صحبت کنم"
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput(input)
        rule.awaitCapturePreview()
        rule.onNodeWithTag("confirmQuick").assertTextContains("Add task").performClick()
        rule.waitUntil(8000) { runBlocking { dao.tasksIncludingTrash().first().any { it.title == input } } }
        assertEquals(before+1,runBlocking { dao.tasksIncludingTrash().first().size })
        assertFalse(runBlocking { dao.projects().first().any { it.name == "کوهستان" } })
    }

    @Test fun manualJoinCanBeUndoneBeforeConfirming() {
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("با الهام تماس بگیرم و گزارش بنویسم")
        rule.awaitCapturePreview()
        rule.onNodeWithTag("joinSuggestions").performClick()
        rule.onNodeWithTag("confirmQuick").assertTextContains("Add task")
        rule.onNodeWithTag("undoJoin").performClick()
        rule.onNodeWithTag("confirmQuick").assertTextContains("Add 2 tasks")
        rule.onNodeWithTag("joinSuggestions").performClick()
        rule.onNodeWithTag("confirmQuick").performClick()
        val dao = rule.activity.store.records()
        rule.waitUntil(8000) { runBlocking { dao.tasksIncludingTrash().first().any { it.title == "تماس با الهام و گزارش بنویسم" } } }
    }

    @Test fun spokenTaskStoresEntireContentAndOnlyTheCallReminder() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val p = Project(name="کارگاه")
            dao.saveProject(p,emptyList())
            val s = dao.saveSection(Section(project_id=p.id,name="هماهنگی"))
            val today = LocalDate.of(2026,12,13)
            val input = "پروژه کارگاه سکشن هماهنگی فردا ساعت نه صبح به سارا زنگ بزنم\nو ازش بپرسم درباره پروژه نسترن شنبه ساعت دو تصمیم میگیرن و نیم ساعت قبل یادم بنداز"
            val text = SpeechText.pick(listOf(input),floatArrayOf(.95f),true).text
            val rows = QuickParser.parse(text,today,listOf(Vocabulary(p.id,listOf(p.name))),sections=listOf(s))
            assertTrue(canAutoFile(rows,emptyList()))
            val zone = ZoneId.of("Asia/Tehran")
            db.saveSuggestions(rows,zone,true,newId(),true)
            val task = dao.tasksIncludingTrash().first().single()
            assertTrue(task.title.contains("نسترن شنبه ساعت دو"))
            assertTrue(task.description.contains("فردا ساعت نه صبح"))
            assertTrue(task.description.contains("نیم ساعت قبل یادم بنداز"))
            assertEquals(s.id,task.section_id)
            assertEquals(p.id,dao.projects().first().single().id)
            assertEquals(today.plusDays(1).atTime(8,30).atZone(zone).toInstant().toEpochMilli(),dao.reminders(task.id).single().reminder_at_utc)
        } finally { db.close() }
    }
}
