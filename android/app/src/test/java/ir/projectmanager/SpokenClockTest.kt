package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SpokenClockTest {
    private val today = LocalDate.of(2026,12,13)
    private val projects = listOf(Vocabulary("office",listOf("کاری")),Vocabulary("house",listOf("خانه")))
    private fun parse(text: String) = QuickParser.parse(SpeechText.clean(text,true),today,projects)

    @Test fun explicitAlertsRemainAttachedToOneTask() {
        val cases = mapOf("یک ساعت و نیم قبل یادم بنداز" to -90,"یک ساعت و ربع قبل بهم یادآوری کن" to -75,
            "یک روز قبل یادم بنداز" to -1440,"سر موعد یادم بنداز" to 0,"سر ساعت بهم یادآوری کن" to 0,
            "سی دقیقه زودتر بهم خبر بده" to -30,"پنج دقیقه قبل به من یادآوری کن" to -5)
        for ((phrase,minutes) in cases) {
            val row = parse("فردا ساعت هشت صبح جلسه دارم و $phrase").single()
            assertEquals(listOf(minutes),row.offsets,phrase)
            assertEquals("جلسه دارم",row.title,phrase)
        }
        val row = parse("فردا ساعت هشت صبح جلسه دارم و یک ساعت قبل و ده دقیقه قبل و سر موعد یادم بنداز").single()
        assertEquals(listOf(-60,-10,0),row.offsets)
        assertEquals("جلسه دارم",row.title)
        assertNull(parse("فردا ساعت نه صبح به علی خبر بده").single().reminder)
        assertNull(parse("یک ساعت قبل از سفر پاسپورت رو بردارم").single().reminder)
        println("GOLDEN reminder phrases 7/7 and three distinct alerts on one task")
    }

    @Test fun nestedTopicKeepsTheActualReminder() {
        val row = parse("پروژه کاری فردا ساعت نه و نیم صبح با علی تماس بگیرم و نیم ساعت قبل یادم بنداز که درباره پروژه خانه شنبه ساعت هشت صحبت کنم").single()
        assertTrue(row.title.contains("درباره پروژه خانه شنبه ساعت هشت"))
        assertEquals("office",row.project)
        assertEquals(today.plusDays(1),row.date)
        assertEquals("09:30",row.time.toString())
        assertEquals(-30,row.reminder)
        assertEquals(2,parse("فردا ساعت نه صبح به سارا زنگ بزنم و یادم بنداز که نان بخرم").size)
    }

    @Test fun correctedTimeWinsEvenAcrossRecognitionBreaks() {
        val cases = mapOf("ساعت نه صبح نه ساعت ده صبح" to "10:00", "ساعت نه نه ده صبح" to "10:00",
            "ساعت چهار عصر، نه ببخشید، پنج" to "17:00", "ساعت ۱۴:۳۰ نه ببخشید ۱۵:۴۵" to "15:45",
            "ساعت دو نه منظورم سه عصر" to "15:00", "ساعت نه صبح\nنه ساعت ده و ربع صبح" to "10:15")
        for ((expression,expected) in cases) {
            val row = parse("فردا $expression با سارا تماس بگیرم").single()
            assertEquals(expected,row.time.toString(),expression)
            assertEquals(today.plusDays(1),row.date)
            assertEquals("تماس با سارا",row.title)
            assertNull(row.ambiguousHour)
        }
        assertEquals("پنج نه شش نسخه",SpokenClock.repair("پنج نه شش نسخه"))
        assertEquals(9,parse("ساعت نه جلسه").single().ambiguousHour)
    }

    @Test fun spokenMinutesAndOffsetsDoNotTurnIntoTasks() {
        val hours = mapOf("هشت صبح" to 8,"سه عصر" to 15,"هفت شب" to 19,"دوازده ظهر" to 12,"دوازده شب" to 0,"بیست و دو" to 22)
        val minutes = mapOf("پنج" to 5,"یازده" to 11,"هفده" to 17,"بیست و یک" to 21,"سی" to 30,"چهل و پنج" to 45,"پنجاه و نه" to 59)
        for ((phrase,hour) in hours) for ((word,minute) in minutes) {
            val clock = if (hour == 22) "$phrase و $word دقیقه" else phrase.replaceFirst(" "," و $word دقیقه ")
            val row = parse("پروژه کاری فردا ساعت $clock به سارا زنگ بزنم و بیست و پنج دقیقه قبل بهم یادآوری کن").single()
            assertEquals(LocalTime.of(hour,minute),row.time,clock)
            assertEquals(-25,row.reminder)
            assertEquals("تماس با سارا",row.title)
            assertTrue(canAutoFile(listOf(row),emptyList()),clock)
        }
        println("GOLDEN spoken clock 42/42 combinations")
        assertNull(parse("بیست و پنج دقیقه ورزش کنم").single().time)
        assertEquals(LocalTime.of(16,45),parse("یه ربع به پنج عصر نان بخرم").single().time)
        assertEquals(LocalTime.of(11,45),parse("ربع به دوازده ظهر جلسه").single().time)
        assertEquals(8,parse("فردا یک ربع به نه تماس بگیرم").single().ambiguousHour)
    }

    @Test fun everyMinuteOfADayAndRotatingReminders() {
        // Generate from a separate numeric oracle, never from the parser's lexicon.
        val small = "صفر یک دو سه چهار پنج شش هفت هشت نه ده یازده دوازده سیزده چهارده پانزده شانزده هفده هجده نوزده".split(' ')
        val tens = listOf("بیست","سی","چهل","پنجاه")
        fun word(n: Int): String = if (n < 20) small[n] else tens[n/10-2] + if (n%10 == 0) "" else " و ${small[n%10]}"
        for (hour in 0..23) for (minute in 0..59) {
            val suffix = when (hour) { 0 -> " شب"; in 1..11 -> " صبح"; 12 -> " ظهر"; else -> "" }
            val clock = "${word(if (hour == 0) 12 else hour)} و ${word(minute)} دقیقه$suffix"
            val offset = (hour + minute)%59 + 1
            val text = "پروژه کاری فردا ساعت $clock با علی تماس بگیرم و ${word(offset)} دقیقه قبل بهم یادآوری کن"
            val row = parse(text).single()
            assertEquals(LocalTime.of(hour,minute),row.time,text)
            assertEquals(-offset,row.reminder,text)
            assertEquals("تماس با علی",row.title,text)
            assertEquals("office",row.project,text)
            assertEquals(today.plusDays(1),row.date,text)
        }
        println("GOLDEN full day 1440/1440 synthetic minute cases")
    }

    @Test fun twoCallsKeepDayButNotPurposeTimeOrReminder() {
        val rows = parse("پروژه کاری فردا ساعت نه و نیم صبح به علی زنگ بزنم و بگم شنبه ساعت دو بیاد و ساعت ده و ربع صبح به مریم زنگ بزنم و دو ساعت قبل بهم یادآوری کن")
        assertEquals(listOf("09:30","10:15"),rows.map { it.time.toString() })
        assertTrue(rows.all { it.date == today.plusDays(1) && it.project == "office" })
        assertTrue(rows.first().title.contains("شنبه ساعت دو"))
        assertNull(rows.first().reminder)
        assertEquals(-120,rows.last().reminder)
        val moved = parse("پروژه کاری فردا ساعت نه صبح جلسه دارم بعدش پروژه خانه ساعت شش عصر خرید کنم")
        assertEquals(today,moved.last().date)
        assertNull(parse("با مریم تماس بگیرم و قرارمون رو از شنبه به یکشنبه تغییر بدم").single().date)
    }

    @Test fun rejectBlindFilingOfInvalidOrCompetingClocks() {
        for (time in listOf("۲۵:۶۰","۱۳ صبح","هفت و شصت دقیقه صبح","نه صبح یا ساعت ده صبح")) {
            val row = parse("پروژه کاری فردا ساعت $time گزارش بفرستم").single()
            assertTrue(row.needsReview,time)
            assertFalse(canAutoFile(listOf(row),emptyList()))
        }
    }
}
