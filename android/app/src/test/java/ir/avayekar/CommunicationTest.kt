package ir.avayekar

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CommunicationTest {
    private val today = LocalDate.of(2026,12,13)
    private val projects = listOf(Vocabulary("w",listOf("کاری")),Vocabulary("a",listOf("آسمان")),Vocabulary("h",listOf("خانه")))
    private fun parse(text: String, compact: Boolean = true): List<Suggestion> {
        val clean = SpeechText.pick(listOf(text),floatArrayOf(.91f),true).text
        assertNull(LocalCommand.parse(clean,today),clean)
        return QuickParser.parse(clean,today,projects,sections=listOf(Section("s","w","فروش")),compact=compact)
    }

    @Test fun oneConversationEvenAcrossRecognitionResults() {
        val heads = listOf("با علی تماس بگیرم","به علی زنگ بزنم","به علی پیام بدم","به علی ایمیل بزنم")
        val reasons = listOf("در مورد قرارداد صحبت کنم","قیمت رو ازش بپرسم","بهش بگم شنبه ساعت دو بیاد دفتر",
            "ازش بخوام فاکتور رو امضا کنه و برام بفرسته","درباره پروژه آسمان سوال کنم","وقت دکتر بگیرم")
        var passed = 0
        for (head in heads) for (link in listOf(" و ","، ","\n"," ")) for (reason in reasons) {
            val input = head + link + reason
            val row = parse(input).singleOrNull()
            assertNotNull(row,input)
            assertEquals(Persian.key(input),Persian.key(row!!.title),input)
            assertTrue(row.detail.contains(reason),input)
            assertNull(row.date,input)
            assertNull(row.time,input)
            assertNull(row.project,input)
            assertNull(row.newProject,input)
            passed++
        }
        println("GOLDEN communication $passed/96 synthetic combinations")
    }

    @Test fun preserveScopeAndPurposeWithSummaryOnOrOff() {
        for (compact in listOf(true,false)) {
            val text = "پروژه کاری سکشن فروش فردا ساعت نه صبح، با علی تماس بگیرم و بهش بگم جلسه شنبه ساعت دو در مورد پروژه آسمان برگزار میشه و نیم ساعت قبل یادم بنداز بعدش پروژه خانه نان بخرم"
            val rows = parse(text,compact)
            assertEquals(2,rows.size)
            val call = rows.first()
            assertEquals("w",call.project)
            assertEquals("s",call.section)
            assertEquals(today.plusDays(1),call.date)
            assertEquals(LocalTime.of(9,0),call.time)
            assertEquals(-30,call.reminder)
            assertTrue(call.title.contains("جلسه شنبه ساعت دو در مورد پروژه آسمان"))
            assertTrue(call.detail.contains("فردا ساعت نه صبح"))
            assertEquals("h",rows.last().project)
            assertNull(rows.last().section)
            assertNull(rows.last().reminder)
        }
    }

    @Test fun quotedQuestionAndImperativeAreNotCommands() {
        assertNull(parse("به علی زنگ بزنم و ازش بپرسم فردا چه کار دارم").single().date)
        assertTrue(parse("به علی پیام بدم و بگم که کار رو انجام شده علامت بزن").single().title.contains("علامت بزن"))
        assertEquals("complete_task",LocalCommand.parse("کار تماس با علی رو انجام شده علامت بزن",today)?.intent)
    }

    @Test fun preserveOrderingAndLongSpeech() {
        val call = parse("با علی در مورد پروژه آسمان تماس بگیرم و قیمت رو بپرسم").single()
        assertNull(call.project)
        assertTrue(call.title.contains("پروژه آسمان"))
        assertNull(parse("با سارا راجع به جلسه شنبه ساعت پنج عصر صحبت کنم").single().time)
        assertTrue(parse("زنگ بزنم به علی و ازش بپرسم ساعت چند میاد").single().title.contains("علی"))
        assertTrue(parse("با علی\nتماس\nبگیرم و بهش بگم\nفردا ساعت نه صبح بیاد").single().title.contains("فردا"))
        val turns = (1..18).joinToString(" بعدش ") { "با مشتری $it تماس بگیرم و راجع به قیمت و زمان تحویل سفارش $it صحبت کنم" }
        val rows = parse(turns)
        assertEquals(18,rows.size)
        rows.forEachIndexed { i,row -> assertTrue(row.title.contains("سفارش ${i+1} صحبت کنم")) }
    }

    @Test fun alternativesCanRecoverTruncatedSpeechOnlyWithReview() {
        val short = "پروژه کاری با هانیه تماس بگیرم"
        val full = "$short و زمان تحویل رو هماهنگ کنم"
        val close = floatArrayOf(.62f,.59f)
        val repaired = SpeechText.pick(listOf(short,full),close,true)
        assertEquals(full,repaired.text)
        assertTrue(repaired.uncertain)
        assertEquals(short,SpeechText.pick(listOf(short,full),floatArrayOf(.91f,.3f),true).text)
        assertEquals(short,SpeechText.pick(listOf(short,"$full بعدش قبض بدم"),close,true).text)
        val changed = SpeechText.pick(listOf(full,full.replace("هانیه","هادی")),close,true)
        assertEquals(full,changed.text)
        assertTrue(changed.uncertain)
        assertEquals(short,SpeechText.pick(listOf(short,full),close,false).text)
    }

    @Test fun mergeGuards() {
        val first = Suggestion("تماس با علی","w",today,time=LocalTime.NOON,reminder=-15)
        val second = Suggestion("تعیین قیمت","w",today)
        assertEquals(-15,first.joinWith(second)?.reminder)
        assertNull(first.joinWith(second.copy(project="a")))
        assertNull(first.joinWith(second.copy(section="s")))
        assertNull(first.joinWith(second.copy(date=today.plusDays(1))))
        assertNull(first.joinWith(second.copy(time=LocalTime.MIDNIGHT)))
        assertNull(first.joinWith(second.copy(needsReview=true)))
    }

    @Test fun separateRealTasks() {
        for (other in listOf("با سحر تماس بگیرم","به سارا پیام بدم","قبض آب رو پرداخت کنم","شنبه نان بخرم","برای خانه خرید کنم")) {
            for (join in listOf(" و "," بعدش ","، "," کار بعدی ")) {
                assertEquals(2,parse("با علی تماس بگیرم$join$other").size,other)
                assertEquals(2,parse("با علی تماس بگیرم و قیمت رو بپرسم$join$other").size,other)
            }
        }
    }
}
