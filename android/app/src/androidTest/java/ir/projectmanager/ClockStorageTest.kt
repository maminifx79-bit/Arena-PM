package ir.projectmanager

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ClockStorageTest {
    private fun databaseTest(block: suspend (Store) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try { block(db) } finally { db.close() }
    }

    @Test fun correctedConsecutiveCallsHaveDistinctAlarms() = databaseTest { db ->
        val zone = ZoneId.of("Asia/Tehran")
        val today = LocalDate.of(2026,12,13)
        val dao = db.records()
        val p = Project(name="کاری")
        dao.saveProject(p,emptyList())
        val text = "پروژه کاری فردا ساعت نه صبح نه ساعت ده صبح با علی تماس بگیرم و پانزده دقیقه قبل یادم بنداز و ساعت یازده و بیست دقیقه صبح با سارا تماس بگیرم و نیم ساعت قبل یادم بنداز"
        val rows = QuickParser.parse(SpeechText.clean(text,true),today,listOf(Vocabulary(p.id,listOf(p.name))))
        assertTrue(canAutoFile(rows,emptyList()))
        val receipt = db.saveSuggestions(rows,zone,true,newId(),automatic=true)
        assertEquals(2,receipt.tasks.size)
        val day = today.plusDays(1)
        val expected = listOf(day.atTime(9,45),day.atTime(10,50)).map { it.atZone(zone).toInstant().toEpochMilli() }
        assertEquals(expected,receipt.tasks.map { dao.reminders(it).single().reminder_at_utc })
        assertEquals(listOf("تماس با علی","تماس با سارا"),receipt.tasks.map { dao.task(it)?.title })
    }

    @Test fun multipleSpokenRemindersSurviveStorageAndPreview() = databaseTest { db ->
        val zone = ZoneId.of("Asia/Tehran")
        val today = LocalDate.of(2026,12,13)
        val text = "فردا ساعت هشت صبح جلسه دارم و یک ساعت قبل و ده دقیقه قبل و سر موعد یادم بنداز"
        val rows = QuickParser.parse(SpeechText.clean(text,true),today,emptyList())
        val preview = rows.single().reminderPreview(zone)!!
        assertTrue(preview.contains("07:00") && preview.contains("07:50") && preview.contains("at due time"))
        val id = db.saveSuggestions(rows,zone,true,newId()).tasks.single()
        val due = today.plusDays(1).atTime(8,0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(listOf(due-3600000L,due-600000L,due),db.records().reminders(id).map { it.reminder_at_utc }.sorted())
        assertTrue(rows.single().hasPastAlert(zone,due-3599999L))
        assertFalse(rows.single().hasPastAlert(zone,due-3600001L))
    }

    @Test fun changingZoneAndAddingAlarmDoNotResetSnooze() = databaseTest { db ->
        val dao = db.records()
        val date = LocalDate.of(2027,2,10)
        val utc = date.atTime(10,0).atZone(ZoneId.of("Asia/Tehran")).toInstant().toEpochMilli()
        val t = Task(title="جلسه",due_date=date.toString(),due_time="10:00",due_at_utc=utc)
        dao.save(t,emptyList(),emptyList(),listOf(-30,0))
        val early = dao.reminders(t.id).single { it.offset_minutes == -30 }
        val later = utc-600000L
        assertEquals(1,dao.snooze(early.id,early.reminder_at_utc,later))
        dao.save(t,emptyList(),emptyList(),listOf(-60,-30,0))
        assertEquals(later,dao.reminders(t.id).single { it.id == early.id }.reminder_at_utc)
        dao.configure("light","UTC",false,"")
        val shifted = date.atTime(10,0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        val rows = dao.reminders(t.id)
        assertEquals(3,rows.size)
        assertEquals(later,rows.single { it.id == early.id }.reminder_at_utc)
        assertEquals(shifted,rows.single { it.offset_minutes == 0 }.reminder_at_utc)
        assertEquals(shifted-3600000L,rows.single { it.offset_minutes == -60 }.reminder_at_utc)
    }
}
