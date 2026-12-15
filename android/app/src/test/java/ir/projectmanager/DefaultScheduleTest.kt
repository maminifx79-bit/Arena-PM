package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DefaultScheduleTest {
    private val today = LocalDate.of(2026,12,13)
    private fun task(text: String, prefs: Map<String,String> = emptyMap()) = QuickParser.parse(text,today,
        listOf(Vocabulary("work",listOf("دفتر آبی"))), voice = true, now = LocalTime.of(14,20),schedulePrefs = prefs).single()
    @Test fun periodsProjectAndExactOverride() {
        for ((period,expected) in mapOf("صبح" to "09:00","صبح زود" to "07:00","ظهر" to "12:00","بعد از ظهر" to "15:00",
            "بعدازظهر" to "15:00","عصر" to "18:00","غروب" to "18:00","شب" to "21:00")) {
            for (phrase in listOf(period,period.replace(' ','\n'))) {
                val row = task("توی لیست دفتر آبی فردا $phrase گزارش بفرستم")
                assertEquals(today.plusDays(1),row.date,row.toString())
                assertEquals("work",row.project,row.toString())
                assertEquals(expected,row.time.toString(),row.toString())
                assertEquals(listOf(0),row.offsets)
                assertTrue(row.defaultedTime && !row.needsReview,row.toString())
                assertFalse(row.title.contains(period),row.toString())
            }
        }
        assertEquals("16:30",task("فردا بعد از ظهر ساعت چهار و نیم جلسه دارم").time.toString())
        assertEquals("08:45",task("فردا صبح گزارش بفرستم",mapOf("clock.morning" to "۰۸:۴۵")).time.toString())
        assertEquals("14:35",task("امروز گزارش بفرستم").time.toString())
        assertEquals("09:00",task("فردا گزارش بفرستم").time.toString())
        assertEquals("21:00",task("امشب قبض بپردازم").time.toString())
        assertEquals(listOf(-30,0),task("فردا ساعت ۱۶:۴۵ جلسه دارم و نیم ساعت قبل بهم یادآوری کن").offsets)
        assertTrue(task("فردا ساعت ۲۵:۹۹ جلسه دارم").needsReview)
        assertTrue(task("فردا صبح یا عصر گزارش بفرستم").needsReview)
    }
    @Test fun exactAndDefaultAreDistinct() {
        for (i in 0..1439) {
            val time = LocalTime.of(i/60,i%60)
            val row = task("فردا ساعت $time جلسه دارم")
            assertEquals(time,row.time,row.toString())
            assertEquals(listOf(0),row.offsets)
            assertFalse(row.defaultedTime)
        }
        println("GOLDEN 1440 exact scheduled task times with due notification")
    }
    @Test fun rescheduleExistingTask() {
        val command = LocalCommand.parse("موعد تماس رو بذار برای فردا بعد از ظهر",today,mapOf("clock.afternoon" to "15:45"))!!
        assertEquals("update_task",command.intent)
        assertEquals(today.plusDays(1),command.date)
        assertEquals(LocalTime.of(15,45),command.time)
        assertEquals(LocalTime.of(11,35),LocalCommand.parse("موعد تماس رو بنداز فردا ساعت ۱۱:۳۵",today)!!.time)
        assertEquals("15:30",task("فردا بعد از ظهر ساعت ۱۵:۳۰ قرار دارم").time.toString())
    }
    @Test fun noteNumbers() {
        assertEquals("پیشرفت ۳۵٪ است.",SmartNote.suggest("پیشرفت سی و پنج درصد است"))
        assertEquals("شماره همراه ۰۹۱۲۳۴۵۶۷۸۹",SmartNote.suggest("شماره همراه صفر نه یک دو سه چهار پنج شش هفت هشت نه"))
        assertEquals("شماره همراه صفر نه یک",SmartNote.suggest("شماره همراه صفر نه یک"))
    }
    @Test fun untimedTasksNeverReceiveSpuriousTimeOrReminder() {
        val prefs30 = mapOf("automatic" to "-30")
        val untimed = QuickParser.parse("نان بخرم",today,emptyList(),voice=true,defaultDay=today,now=LocalTime.of(14,20),schedulePrefs=prefs30).single()
        assertEquals(today,untimed.date)
        assertNull(untimed.time)
        assertNull(untimed.reminder)
        assertTrue(untimed.offsets.isEmpty())
        assertFalse(untimed.defaultedTime)

        val dateOnly = QuickParser.parse("فردا گزارش بفرستم",today,emptyList(),voice=true,defaultDay=today,now=LocalTime.of(14,20),schedulePrefs=prefs30).single()
        assertEquals(today.plusDays(1),dateOnly.date)
        assertEquals("09:00",dateOnly.time.toString())
        assertNull(dateOnly.reminder)
        assertTrue(dateOnly.offsets.isEmpty())

        val weeklyUntimed = QuickParser.parse("هر دوشنبه ورزش کنم",today,emptyList(),voice=true,now=LocalTime.of(14,20),schedulePrefs=prefs30).single()
        assertEquals("FREQ=WEEKLY;BYDAY=MO",weeklyUntimed.repeat)
        assertNull(weeklyUntimed.time)
        assertNull(weeklyUntimed.reminder)

        val explicitOptIn = QuickParser.parse("نان بخرم",today,emptyList(),voice=true,defaultDay=today,now=LocalTime.of(14,20),schedulePrefs=mapOf("undated" to "on")).single()
        assertEquals("14:35",explicitOptIn.time.toString())
        assertNull(explicitOptIn.reminder)

        assertEquals("18:00",task("فردا دم غروب پیاده‌روی کنم").time.toString())
        assertEquals("07:00",task("فردا اول وقت گزارش بفرستم").time.toString())
    }
}
