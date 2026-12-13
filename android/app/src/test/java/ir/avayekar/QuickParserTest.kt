package ir.avayekar

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class QuickParserTest {
    private val today = LocalDate.of(2026,12,13)
    private val projects = listOf(Vocabulary("sun",listOf("SUNFALL","سان‌فال"),listOf("کاراکتر")), Vocabulary("home",listOf("شخصی"),listOf("قبض برق")))
    private fun parse(text: String) = QuickParser.parse(text,today,projects)

    @Test fun splitsUnpunctuatedSpeech() {
        val tasks = parse("فردا قبض برق رو پرداخت کنم و شنبه خرید خونه رو انجام بدم و دوشنبه با علی تماس بگیرم")
        assertEquals(listOf(today.plusDays(1),today.plusDays(6),today.plusDays(1)),tasks.map { it.date })
        assertEquals("home",tasks.first().project)
        assertNull(tasks.last().project)
    }
    @Test fun projectsAndClock() {
        val rows = parse("برای پروژه سان فال فردا ساعت نه صبح طراحی رو شروع کنم و نیم ساعت قبل یادم بنداز بعدش برای شخصی شنبه خرید کنم فوری")
        assertEquals(2,rows.size)
        assertEquals(listOf("sun","home"), rows.map { it.project })
        assertEquals(LocalTime.of(9,0),rows.first().time)
        assertEquals(-30,rows.first().reminder)
        assertEquals("urgent",rows.last().priority)
        assertFalse(rows.first().title.contains("پروژه"))
    }
    @Test fun aliasesAndContext() {
        assertEquals("sun",parse("بررسی کاراکتر").single().project)
        assertEquals("sun",parse("جلسه #Sunfall p1").single().project)
        assertEquals("sun",parse("برای سانفال طراحی کنم").single().project)
        assertNull(parse("برای پروژه نامعلوم جلسه بذارم").single().project)
        assertNull(QuickParser.parse("بررسی کاراکتر",today,projects + Vocabulary("two",listOf("دوم"),listOf("کاراکتر"))).single().project)
        assertNull(QuickParser.parse("کارخانه",today,listOf(Vocabulary("x",listOf("کار")))).single().project)
    }
    @Test fun datesAndNumbers() {
        assertEquals(today.plusDays(9),parse("اول ماه بعد خرید").single().date)
        assertEquals(today.plusDays(9),parse("۱ دی خرید").single().date)
        assertEquals(today.plusDays(2),parse("پس‌فردا جلسه").single().date)
        assertEquals(LocalTime.of(21,30),parse("تماس ساعت نه و نیم شب").single().time)
        assertEquals(9,parse("جلسه ساعت نه").single().ambiguousHour)
        assertEquals("FREQ=WEEKLY;INTERVAL=2;BYDAY=TU",parse("هر دو هفته سه‌شنبه گزارش بفرستم").single().repeat)
        assertEquals(1,parse("نان و پنیر بخرم").size)
    }
}
