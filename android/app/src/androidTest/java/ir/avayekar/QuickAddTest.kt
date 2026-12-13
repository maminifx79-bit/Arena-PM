package ir.avayekar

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

class QuickAddTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun quickInputRequiresConfirmation() {
        val dao = rule.activity.store.records()
        val initial = runBlocking { dao.tasksIncludingTrash().first().size }
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("فردا نان بخرم و شنبه با سارا تماس بگیرم")
        rule.onNodeWithText("ثبت ۲ کار",useUnmergedTree = true).assertExists()
        assertEquals(initial,runBlocking { dao.tasksIncludingTrash().first().size })
        rule.onNodeWithTag("confirmQuick").performClick()
        rule.waitUntil(7000) { runBlocking { dao.tasksIncludingTrash().first().size } == initial + 2 }
    }

    @Test fun transcriptToProjectsWithoutServer() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val a = Project(name = "استودیو")
            val b = Project(name = "خانه")
            dao.saveProject(a,listOf(Alias(project_id=a.id,alias="رندر",normalized_key="رندر",kind="keyword")))
            dao.saveProject(b,emptyList())
            val vocabulary = ProjectVocabulary.build(dao.projects().first(),dao.vocabulary().first(),emptyList())
            val rows = QuickParser.parse("فردا ساعت نه صبح رندر بگیرم و نیم ساعت قبل یادم بنداز بعدش شنبه قبض برق رو پرداخت کنم",LocalDate.of(2026,12,13),vocabulary)
            assertEquals(listOf(a.id,b.id),rows.map { it.project })
            val batch = newId()
            db.saveSuggestions(rows,ZoneId.of("Asia/Tehran"),true,batch)
            val tasks = dao.tasksIncludingTrash().first()
            assertEquals(2,tasks.size)
            assertEquals("2026-12-14",tasks.first().due_date)
            assertEquals("09:00",tasks.first().due_time)
            assertEquals(-30,dao.reminders(tasks.first().id).single().offset_minutes)
            assertEquals("2026-12-19",tasks.last().due_date)
            assertTrue(tasks.all { it.source_type == "voice" && it.source_request_id == batch })
        } finally { db.close() }
    }
    @Test fun completingByTextDoesNotCreateAnotherTask() {
        val dao = rule.activity.store.records()
        val item = Task(title = "مرور نمودار فروش")
        runBlocking { dao.save(item,emptyList(),emptyList()) }
        val count = runBlocking { dao.tasksIncludingTrash().first().size }
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("کار نمودار فروش رو انجام شده بزن")
        rule.onNodeWithTag("confirmQuick").assertDoesNotExist()
        rule.waitUntil(6000) { rule.onAllNodesWithTag("confirmCommand").fetchSemanticsNodes().size == 1 }
        assertFalse(runBlocking { dao.task(item.id)!!.is_completed })
        rule.onNodeWithTag("confirmCommand").performClick()
        rule.waitUntil(6000) { runBlocking { dao.task(item.id)!!.is_completed } }
        assertEquals(count,runBlocking { dao.tasksIncludingTrash().first().size })
    }
}
