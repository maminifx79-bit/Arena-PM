package ir.projectmanager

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

    @Test fun conversationalRegressionCases() {
        // Additional cases used for debugging, not a blind evaluation of microphone accuracy.
        val cases = listOf(
            "یه زنگ به علی بزنم و ازش بپرسم که چه ساعتی میاد" to 1,
            "به محمد یه زنگ بزنم و در مورد فروش ماشین صحبت کنم" to 1,
            "با شرکت تماس بگیرم و شماره پیگیری رو ازشون بگیرم" to 1,
            "با مدیر بانک تماس بگیرم و ببینم وامم چی شد و کی باید برم بانک" to 1,
            "با مدیر بانک تماس بگیرم و ازش بپرسم فردا میاد یا نه و نتیجه رو برای مشتری بنویسم" to 2,
            "یه تماس با سارا بگیرم و بهش بگم فردا صبح قبل از اومدن بهم زنگ بزنه" to 1,
            "با استاد تماس بگیرم و درخواست تمدید مهلت بدم" to 1,
            "پیام بدم به سارا و آدرس خونه رو براش بفرستم" to 1,
            "با شرکت تماس بگیرم و در مورد زمان تحویل و هزینه نصب ازشون سوال کنم" to 1,
            "به وحید زنگ بزنم و سفارش دیروز رو لغو کنم" to 1,
            "با ندا تماس بگیرم و ازش آدرس بگیرم و به مهران زنگ بزنم و درباره سفر حرف بزنم" to 2,
            "فردا ساعت ده صبح به بهرام زنگ بزنم بگم پنجشنبه ساعت هشت صبح بیاد بعدش برم بانک" to 2,
            "به علی زنگ بزنم و گزارش کارم رو بنویسم" to 2,
            "با لیلا تماس بگیرم و گزارش رو بررسی کنم" to 2,
            "با سارا تماس بگیرم تا بگم پروژه کاری الان در چه مرحله ای هست" to 1,
            "با علی تماس بگیرم و در مورد کارهای پشتیبانی باهاش صحبت کنم بعدش به ندا زنگ بزنم که ساعت نه بیاد" to 2,
            "با استاد تماس بگیرم و دو تا سوال ازش بپرسم یکی درباره امتحان و یکی درباره نمره ها" to 1,
            "با پشتیبانی تماس بگیرم و مشکلم رو بهشون توضیح بدم و کد پیگیری بگیرم" to 1,
            "با مشتری تماس بگیرم، برای تمدید قرارداد و دریافت چک هماهنگی انجام بدم" to 1,
            "با تعمیرگاه تماس بگیرم که برای فردا ساعت ده بهم وقت بده و بعدش به علی زنگ بزنم" to 2,
        )
        for ((text,count) in cases) assertEquals(count,parse(text).size,text)
        val uncertain = parse("پروژه کاری با لیلا تماس بگیرم و گزارش رو بررسی کنم")
        assertFalse(canAutoFile(uncertain,emptyList()))
        val change = parse("پروژه کاری با لیلا تماس بگیرم و برای خانه کارها رو هماهنگ کنم")
        assertEquals(listOf("w","h"),change.map { it.project })
        assertTrue(canAutoFile(change,emptyList()))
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
