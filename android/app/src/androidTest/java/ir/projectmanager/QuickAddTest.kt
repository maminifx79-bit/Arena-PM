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

internal fun androidx.compose.ui.test.junit4.ComposeTestRule.awaitCapturePreview() {
    waitUntil(8000) { onAllNodesWithTag("checkingText").fetchSemanticsNodes().isEmpty() }
}

class QuickAddTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test fun shiftToTomorrowPreservesHourAndReminder() {
        val dao = rule.activity.store.records()
        val zone = ZoneId.of("Asia/Tehran")
        val day = LocalDate.now(zone)
        val t = Task(title="بررسی پرونده ویژه",due_date=day.toString(),due_time="16:30",
            due_at_utc=day.atTime(16,30).atZone(zone).toInstant().toEpochMilli())
        runBlocking { dao.save(t,emptyList(),emptyList(),listOf(-30)) }
        try {
            rule.waitUntil(7000) { rule.onAllNodesWithText(t.title,useUnmergedTree=true).fetchSemanticsNodes().isNotEmpty() }
        } catch (err: Throwable) {
            val allTasks = runBlocking { dao.tasksIncludingTrash().first() }
            val tz = runBlocking { dao.setting("timezone") }
            val visibleTexts = rule.onAllNodes(hasText("", substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes().take(20)
                .mapNotNull {
                    val prop = androidx.compose.ui.semantics.SemanticsProperties.Text
                    if (prop in it.config) it.config[prop].joinToString("|") { s -> s.text } else null
                }
            throw AssertionError("Task missing on TODAY (day=$day, tz=$tz, tasks=${allTasks.size}, activeToday=${allTasks.count { it.deleted_at == null && it.due_date == day.toString() }}, overdue=${allTasks.count { it.deleted_at == null && !it.is_completed && it.due_date != null && it.due_date < day.toString() }}, ui=$visibleTexts)", err)
        }
        rule.onNodeWithText(t.title,useUnmergedTree=true).performClick()
        rule.onNodeWithTag("shiftDay1").performScrollTo().performClick()
        rule.waitUntil(7000) { rule.onAllNodesWithText("Save").fetchSemanticsNodes().firstOrNull()?.config?.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) == false }
        rule.onNodeWithText("Save").performClick()
        val next = day.plusDays(1)
        rule.waitUntil(7000) { runBlocking { dao.task(t.id)?.due_date == next.toString() } }
        assertEquals(next.atTime(16,0).atZone(zone).toInstant().toEpochMilli(),runBlocking { dao.reminders(t.id).single().reminder_at_utc })
    }

    @Test fun invalidClockBlocksSaveAndMidnightPreviewShowsPreviousDay() {
        val dao = rule.activity.store.records()
        rule.onNodeWithTag("newTask").performClick()
        val input = rule.onNodeWithTag("quickInput")
        input.performTextInput("فردا ساعت ۲۵:۶۰ گزارش جلسه بنویسم")
        rule.awaitCapturePreview()
        rule.onNodeWithTag("confirmQuick").assertIsNotEnabled()
        input.performTextReplacement("فردا ساعت ۰۰:۱۰ گزارش جلسه بنویسم و نیم ساعت قبل بهم یادآوری کن")
        rule.awaitCapturePreview()
        rule.onNodeWithText("Reminder previous day, 23:40",substring=true,useUnmergedTree=true).assertExists()
        rule.onNodeWithTag("confirmQuick").assertIsEnabled().performClick()
        rule.waitUntil(8000) { runBlocking { dao.tasksIncludingTrash().first().any { it.title == "گزارش جلسه بنویسم" } } }
        val task = runBlocking { dao.tasksIncludingTrash().first().first { it.title == "گزارش جلسه بنویسم" } }
        val times = runBlocking { dao.reminders(task.id).map { it.reminder_at_utc }.sorted() }
        assertEquals(listOf(task.due_at_utc!! - 1800000L,task.due_at_utc),times)
    }

    @Test fun replacingLargeBatchCannotSaveSupersededRows() {
        val dao = rule.activity.store.records()
        val before = runBlocking { dao.tasksIncludingTrash().first().map { it.id }.toSet() }
        rule.onNodeWithTag("newTask").performClick()
        val input = rule.onNodeWithTag("quickInput")
        input.performTextInput("فردا نان بخرم و شنبه با سارا تماس بگیرم")
        rule.awaitCapturePreview()
        rule.onNodeWithTag("confirmQuick").assertTextContains("Add 2 tasks")
        input.performTextReplacement((1..30).joinToString("\n") { "فردا گزارش شماره $it بنویسم" })
        input.performTextReplacement("فردا گزارش نهایی بنویسم")
        rule.awaitCapturePreview()
        rule.onNodeWithTag("confirmQuick").assertTextContains("Add task").assertIsEnabled().performClick()
        rule.waitUntil(8000) { runBlocking { dao.tasksIncludingTrash().first().any { it.id !in before } } }
        val added = runBlocking { dao.tasksIncludingTrash().first().filter { it.id !in before } }
        assertEquals("گزارش نهایی بنویسم",added.single().title)
    }

    @Test fun quickInputRequiresConfirmation() {
        val dao = rule.activity.store.records()
        val initial = runBlocking { dao.tasksIncludingTrash().first().size }
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("quickInput").performTextInput("فردا نان بخرم و شنبه با سارا تماس بگیرم")
        rule.awaitCapturePreview()
        rule.onNodeWithText("Add 2 tasks",useUnmergedTree = true).assertExists()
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
        rule.awaitCapturePreview()
        rule.onNodeWithTag("confirmQuick").assertDoesNotExist()
        rule.waitUntil(6000) { rule.onAllNodesWithTag("confirmCommand").fetchSemanticsNodes().size == 1 }
        assertFalse(runBlocking { dao.task(item.id)!!.is_completed })
        rule.onNodeWithTag("confirmCommand").performClick()
        rule.waitUntil(6000) { runBlocking { dao.task(item.id)!!.is_completed } }
        assertEquals(count,runBlocking { dao.tasksIncludingTrash().first().size })
    }

    @Test fun clearQuickInputButtonResetsTypedTextAndPreview() {
        rule.onNodeWithTag("newTask").performClick()
        rule.onNodeWithTag("clearQuickInput").assertDoesNotExist()
        rule.onNodeWithTag("quickInput").performTextInput("فردا گزارش فروش")
        rule.awaitCapturePreview()
        rule.onNodeWithTag("clearQuickInput").assertExists().performClick()
        rule.onNodeWithTag("clearQuickInput").assertDoesNotExist()
        rule.onNodeWithTag("confirmQuick").assertIsNotEnabled()
        rule.onNodeWithTag("closeCapture").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithTag("quickInput").fetchSemanticsNodes().isEmpty() }
    }
}
