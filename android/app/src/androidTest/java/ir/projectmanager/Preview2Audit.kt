package ir.projectmanager

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Acceptance probes for the published snapshot. No audio engine or user data.
 * Each scheduling case accepts an explicit request for review instead of guessing. */
class Preview2Audit {
    private val today = LocalDate.of(2026,12,13)
    private val work = Project(name = "کاری")
    private val vocabulary = ProjectVocabulary.build(listOf(work),emptyList(),emptyList())
    private fun capture(text: String) = QuickParser.parse(SpeechText.taskSegment("پروژه کاری $text"),
        today,vocabulary,defaultDay=today,voice=true).map {
        if (it.time != null && it.date != null && it.reminder == null) it.copy(reminder=0) else it
    }
    private fun verify(text: String, day: LocalDate, time: LocalTime? = null) {
        val rows = capture(text)
        assertTrue(rows.isNotEmpty())
        if (canAutoFile(rows,emptyList())) {
            assertEquals(rows.toString(),1,rows.size)
            assertEquals(day,rows.single().date)
            assertEquals(time,rows.single().time)
        }
    }
    @Test fun explicitTomorrow() = verify("فردا ساعت ۰۱:۰۰ گزارش بفرستم",today.plusDays(1),LocalTime.of(1,0))
    @Test fun afterMidnight() = verify("امشب ساعت یک بامداد گزارش بفرستم",today.plusDays(1),LocalTime.of(1,0))
    @Test fun relativeDays() = verify("سه روز دیگه گزارش بفرستم",today.plusDays(3))
    @Test fun relativeDaysNotTwoTasks() = verify("دو روز بعد گزارش بفرستم",today.plusDays(2))
    @Test fun hyphenDate() = verify("۱۴۰۵-۱۰-۱۲ ساعت ۸ صبح گزارش بفرستم",LocalDate.of(2027,1,2),LocalTime.of(8,0))
    @Test fun slashDate() = verify("۱۴۰۵/۱۰/۱۲ ساعت ۸ صبح گزارش بفرستم",LocalDate.of(2027,1,2),LocalTime.of(8,0))
    @Test fun relativeMinutes() {
        val rows = capture("پانزده دقیقه دیگه به سارا زنگ بزنم")
        assertTrue(rows.isNotEmpty())
        if (canAutoFile(rows,emptyList())) assertNotNull(rows.single().time)
    }
    @Test fun twoWeekdays() {
        val rows = capture("هر شنبه و دوشنبه گزارش بفرستم")
        assertTrue(rows.isNotEmpty())
        if (canAutoFile(rows,emptyList())) assertTrue(rows.toString(),rows.all { it.repeat != null && "گزارش" in it.title })
    }
    @Test fun conflictingDatesNeedReview() {
        val rows = capture("سه شنبه یا چهارشنبه گزارش بفرستم")
        assertTrue(rows.single().needsReview)
        assertFalse(canAutoFile(rows,emptyList()))
    }
    @Test fun nearDuplicate() {
        val rows = capture("فردا گزارش مالی شرکت را برای مدیر ارسال کنم")
        val other = Task(project_id=work.id,title=rows.single().title+" امروز",due_date=today.plusDays(1).toString())
        assertFalse(canAutoFile(rows,listOf(other)))
    }
    @Test fun deletionIsNotCreation() {
        assertNotNull(LocalCommand.parse("کار بررسی مدل‌ها رو حذف کن",today))
    }
    @Test fun priorityEditIsNotCreation() {
        assertNotNull(LocalCommand.parse("بررسی مدل شخصیت‌ها رو فوری کن",today))
    }
    @Test fun laterTimeEntryUsesConfiguredZone() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val day = LocalDate.of(2027,2,10)
            val task = Task(title="گزارش",due_date=day.toString(),timezone="Asia/Tehran")
            dao.save(task,emptyList(),emptyList())
            dao.configure("system","Europe/Istanbul",false,"")
            val stored = requireNotNull(dao.task(task.id))
            // Same conversion as TaskEditor when adding a time to an untimed task.
            val at = day.atTime(10,0)
            val instant = at.atZone(ZoneId.of(stored.timezone)).toInstant().toEpochMilli()
            dao.commitEditor(stored,stored.copy(due_time="10:00",due_at_utc=instant),emptyList(),emptyList(),listOf(0))
            val alarm = dao.reminders(task.id).single()
            assertEquals(at.atZone(ZoneId.of("Europe/Istanbul")).toInstant().toEpochMilli(),alarm.reminder_at_utc)
        } finally { db.close() }
    }

    @Test fun explicitRelativeClockAndSharedWeekdays() {
        fun rows(text: String) = QuickParser.parse("پروژه کاری $text",today,vocabulary,
            defaultDay=today,voice=true,now=LocalTime.of(23,55))
        val timer = rows("پانزده دقیقه دیگه به سارا زنگ بزنم").single()
        assertEquals(today.plusDays(1),timer.date)
        assertEquals(LocalTime.of(0,10),timer.time)
        assertEquals(LocalTime.of(1,25),rows("یک ساعت و نیم دیگه گزارش بفرستم").single().time)
        assertEquals(today.plusDays(22),rows("بیست و دو روز بعد گزارش بفرستم").single().date)
        val weekly = rows("هر شنبه و دوشنبه ساعت هشت صبح گزارش بفرستم")
        assertEquals(listOf("FREQ=WEEKLY;BYDAY=SA","FREQ=WEEKLY;BYDAY=MO"),weekly.map { it.repeat })
        assertTrue(weekly.all { it.time == LocalTime.of(8,0) && "گزارش" in it.title })
    }

    @Test fun duplicateBatchAndReportedCommands() {
        val row = capture("فردا گزارش مالی شرکت را برای مدیر ارسال کنم").single()
        val other = row.copy(title=row.title+" امروز")
        assertFalse(canAutoFile(listOf(row,other),emptyList()))
        assertTrue(canAutoFile(listOf(row,other.copy(date=today.plusDays(2))),emptyList()))
        assertNull(LocalCommand.parse("به سارا زنگ بزنم و بگم کار بررسی مدل‌ها رو حذف کن",today))
    }

    @Test fun mutationsOnlyAffectSelectedFreshTask() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val first = Task(title="بررسی مدل‌ها",due_at_utc=2000000000000L)
            val second = first.copy(id=newId())
            for (item in listOf(first,second)) dao.save(item,emptyList(),listOf("کار"),listOf(-30))
            val before = dao.task(first.id)!!
            val priority = LocalCommand.parse("بررسی مدل‌ها رو فوری کن",today)!!
            val remove = LocalCommand.parse("کار بررسی مدل‌ها رو حذف کن",today)!!
            assertEquals(2,remove.matches(listOf(before,second)).size)
            db.confirmCommand(priority,before)
            val updated = dao.task(first.id)!!
            assertEquals("urgent",updated.priority)
            assertEquals(listOf("کار"),dao.labels(first.id))
            assertEquals(-30,dao.reminders(first.id).single().offset_minutes)
            assertTrue(runCatching { db.confirmCommand(remove,before) }.isFailure)
            db.confirmCommand(remove,updated)
            assertNotNull(dao.task(first.id)!!.deleted_at)
            assertNull(dao.task(second.id)!!.deleted_at)
            assertEquals("none",dao.task(second.id)!!.priority)
        } finally { db.close() }
    }
}
