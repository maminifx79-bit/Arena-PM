package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SmartNoteTest {
    private fun draft(vararg pieces: String) = SmartNote.draft(pieces.map { SpeechPhrase(it,emptyList()) },emptyMap())
    @Test fun dictationBecomesReadableWithoutChangingNumbersOrMeaning() {
        assertEquals("امروز صحبت کردیم. فردا ساعت ۰۸:۳۰ صبح جلسه داریم. چرا هزینه زیاد شد؟",
            draft("امروز صحبت کردیم","فردا ساعت هشت و نیم صبح جلسه داریم","چرا هزینه زیاد شد"))
        assertEquals("هزینه ۲٬۳۵۰٬۰۰۰ تومان است.",draft("هزینه دو میلیون و سیصد","و پنجاه هزار تومان است"))
        assertEquals("موضوعات:\n۱) بررسی هزینه‌ها\n۲) تماس با مشتری",draft("موضوعات دو نقطه مورد اول بررسی هزینه ها مورد دوم تماس با مشتری"))
        assertEquals("خیلی خیلی مهم است!",draft("خیلی خیلی مهم است علامت تعجب"))
        assertEquals("آیا می‌توانیم ساعت ۱۱:۵۰ صبح برسیم؟",draft("آیا می توانیم ده دقیقه به دوازده ظهر برسیم"))
        assertEquals("ساعت ۰۴:۲۰ عصر",draft("ساعت چهار و بیست عصر"))
        for (line in listOf("شماره ۰۹۱۲۱۲۳۴۵۶۷", "یک میلیون میلیون تومان", "دو و نیم میلیون تومان", "مورد اول قرارداد",
            "سه تا کتاب", "نسخه ۲.۵", "کد ۱۲:۴۵", "یک ساعت و نیم", "چرا؟", "قیمت ۵۰۰ تومان", "مورد دوم قرارداد مورد اول دفتر")) {
            assertEquals(line,SmartNote.suggest(line),line)
        }
    }
    @Test fun currencyMatrix() {
        val values = mapOf("یک" to "۱", "یازده" to "۱۱", "هفتاد و دو" to "۷۲", "صد و پنجاه" to "۱۵۰",
            "دویست و بیست و پنج" to "۲۲۵", "نهصد و نود و نه" to "۹۹۹")
        var n = 0
        for ((word,number) in values) for ((scale,zeros) in mapOf("هزار" to "٬۰۰۰", "میلیون" to "٬۰۰۰٬۰۰۰", "میلیارد" to "٬۰۰۰٬۰۰۰٬۰۰۰")) {
            for (unit in listOf("ریال","تومان","تومن")) {
                val expected = "مبلغ $number$zeros $unit"
                assertEquals(expected,SmartNote.suggest("مبلغ $word $scale $unit"))
                assertEquals(expected,SmartNote.suggest(expected))
                n++
            }
        }
        println("GOLDEN $n spoken currency renderings and idempotence checks")
    }
    @Test fun voiceTimesAndOffsets() {
        val day = LocalDate.of(2026,12,13)
        val projects = listOf(Vocabulary("work",listOf("کاری")))
        fun parse(text: String) = QuickParser.parse(text,day,projects,voice=true,now=LocalTime.of(23,50))
        val hours = mapOf("هشت صبح" to 8,"یک عصر" to 13,"پنج عصر" to 17,"دوازده ظهر" to 12,"دوازده شب" to 24)
        val mins = mapOf("پنج" to 5,"ده" to 10,"بیست و پنج" to 25,"سی" to 30,"چهل و پنج" to 45)
        var n = 0
        for ((hour,h) in hours) for ((word,m) in mins) for (bridge in listOf("به","مونده به","مانده به ساعت")) {
            val spoken = "$word دقیقه $bridge $hour".replace(' ','\n')
            val input = "پروژه کاری فردا $spoken جلسه دارم و بیست\nو پنج\nدقیقه قبل\nبهم یادآوری کن"
            val row = parse(input).single()
            assertEquals(LocalTime.of(h-1,60-m),row.time,input)
            assertEquals(-25,row.reminder,input)
            assertEquals(day.plusDays(1),row.date,input)
            assertEquals("work",row.project,input)
            n++
        }
        assertEquals(LocalTime.of(18,25),parse("فردا ساعت شش و بیست و پنج عصر جلسه دارم").single().time)
        assertEquals(7,parse("ده دقیقه به هشت گزارش بفرستم").single().ambiguousHour)
        assertNull(parse("ده دقیقه به سارا فرصت بدم").single().time)
        assertNull(parse("ده دقیقه به دو نفر فرصت بدم").single().time)
        assertEquals("ده دقیقه به یک گروه فرصت دادیم.",SmartNote.suggest("ده دقیقه به یک گروه فرصت دادیم"))
        val timer = parse("بیست\nو پنج\nدقیقه\nدیگه تماس بگیرم").single()
        assertEquals(day.plusDays(1),timer.date)
        assertEquals(LocalTime.of(0,15),timer.time)
        println("GOLDEN $n conversational clocks with simultaneous split alert and destination")
    }
    @Test fun repairOnlyTheWeakWordNotAnUnrelatedChange() {
        val p = SpeechPhrase("ساعت هشت جلسه با علی",listOf("ساعت نه جلسه با رضا","ساعت نه و نیم جلسه با سارا"),doubtful=setOf(1))
        val (range,choices) = p.wordChoices().entries.single()
        assertEquals(listOf("نه","نه و نیم"),choices)
        val changed = p.edit(p.text.replaceRange(range,choices.last()))
        assertEquals("ساعت نه و نیم جلسه با علی",changed.text)
        assertTrue(changed.wordChoices().isEmpty())
        val ambiguous = SpeechPhrase("با علی تماس",listOf("با رضا تماس و با بهار تماس"),doubtful=setOf(1))
        assertTrue(ambiguous.wordChoices().isEmpty())
    }
    @Test fun smarterNotesPunctuationYearsAndLists() {
        assertEquals("موضوع دیر شد، چرا که ترافیک بود.", draft("موضوع دیر شد چرا که ترافیک بود"))
        assertEquals("جلسه آماده شد مگه نه؟", draft("جلسه آماده شد مگه نه"))
        assertEquals("برنامه:\n۱) طراحی\n۲) اجرا", draft("برنامه دو نقطه گام اول طراحی گام دوم اجرا"))
        assertEquals("قرارداد سال ۱۴۰۵ است.", draft("قرارداد سال هزار و چهارصد و پنج است"))
        assertEquals("تاریخ سال ۱۳۹۵", draft("تاریخ سال هزار و سیصد و نود و پنج"))
    }

    @Test fun formatsTrailingWhQuestionsPastImperfectAndCommonCompounds() {
        assertEquals("ساعت جلسه فردا چنده؟", draft("ساعت جلسه فردا چنده"))
        assertEquals("دلیل تاخیر پروژه چیه؟", draft("دلیل تاخیر پروژه چیه"))
        val spaced = NoteLanguage.spacing("به عنوان نمونه ما می خواستیم به راحتی گزارش را بنویسیم")
        assertTrue(spaced.contains("به‌عنوان"), spaced)
        assertTrue(spaced.contains("می‌خواستیم"), spaced)
        assertTrue(spaced.contains("به‌راحتی"), spaced)
    }
}
