package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class EndpointTest {
    // Enumerate every possible subset of spaces at which the recognizer may stop.
    private fun breaks(text: String): Sequence<String> = sequence {
        val words = text.split(' ')
        for (mask in 0 until (1 shl (words.size-1))) yield(buildString {
            append(words.first())
            for (i in 1 until words.size) {
                append(if (mask and (1 shl (i-1)) == 0) ' ' else '\n')
                append(words[i])
            }
        })
    }

    @Test fun projectAndClockAreAtomic() {
        val name = "توسعه بازار شمال کشور"
        val keys = setOf(Persian.key(name))
        val day = LocalDate.of(2026,12,13)
        val vocab = listOf(Vocabulary("north",listOf(name)))
        var count = 0
        for (source in listOf("پروژه $name", "ساعت هشت و بیست و پنج دقیقه صبح", "ساعت یک ربع به شش عصر", "ساعت ده و نیم بعد از ظهر", "توی همون پروژه", "پس فردا")) {
            for (broken in breaks(source)) {
                assertEquals(source,SpeechText.taskBatch(broken,keys),broken)
                count++
            }
        }
        val raw = "پروژه توسعه\nبازار\nشمال\nکشور فردا ساعت هشت\nو بیست\nو پنج\nدقیقه صبح گزارش بفرستم\nپروژه بهار خرید کنم"
        val rows = QuickParser.parse(raw,day,vocab,voice=true)
        assertEquals(2,rows.size,rows.toString())
        assertEquals("north",rows.first().project)
        assertEquals(day.plusDays(1),rows.first().date)
        assertEquals(LocalTime.of(8,25),rows.first().time)
        assertEquals("بهار",rows.last().newProject)
        assertEquals("جلسه ساعت هشت\nخرید نان",SpeechText.taskBatch("جلسه ساعت هشت\nخرید نان"))
        val sentence = "پروژه منابع قرارداد پرسنل رو تا اخر هفته باید ارسال کنم"
        val hr = listOf(Vocabulary("hr", listOf("منابع")))
        val friday = day.plusDays(5)
        var sentencePauses = 0
        for (broken in breaks(sentence)) {
            assertEquals(sentence, SpeechText.taskBatch(broken, setOf("منابع")), broken)
            val rows = QuickParser.parse(broken, day, hr, voice = true)
            assertEquals(1, rows.size, broken)
            assertEquals("hr", rows.single().project, broken)
            assertEquals(friday, rows.single().date, broken)
            assertEquals("ارسال قرارداد پرسنل", rows.single().title, broken)
            assertFalse(rows.single().needsReview, broken)
            sentencePauses++
        }
        println("GOLDEN $count+$sentencePauses atomic project/date/time pause combinations")
    }

    @Test fun punctuationSurvivesAnySplitAndReview() {
        var count = 0
        for ((command,expected) in mapOf("نقطه برو خط بعد" to ".\n", "علامت پرسش" to "؟", "علامت تعجب" to "!",
            "برو سطر بعدی" to "\n", "خط بعدی" to "\n", "پاراگراف جدید" to "\n\n", "نقطه سر سطر" to ".\n",
            "نقطه ویرگول" to "؛", "دو نقطه" to ":", "مورد بعدی" to "\n• ")) {
            for (broken in breaks(command)) for (paragraph in listOf(false,true)) {
                val prefs = mapOf("note.paragraph" to paragraph.toString())
                val segments = listOf("متن") + broken.lines()
                val result = segments.fold("") { base,words -> NoteText.render(base,words,0,prefs) }
                assertEquals("متن$expected",result,broken)
                assertEquals(result,NoteText.replay("",segments.map { SpeechPhrase(it,emptyList()) },prefs))
                count++
            }
        }
        println("GOLDEN $count punctuation pause and replay combinations")
    }

    @Test fun optInSpacingNeverTouchesOlderText() {
        val prefs = mapOf("note.spacing" to "true")
        val prefix = "یادداشت قبلی ".repeat(18000)+"می"
        val parts = listOf("روم برای خرید کتاب", "ها و دفتر های جدید می", "روم و نمی توانم بمانم پایان جمله")
        val replay = NoteText.replay(prefix,parts.map { SpeechPhrase(it,emptyList()) },prefs)
        assertEquals("$prefix روم برای خرید کتاب‌ها و دفتر‌های جدید می‌روم و نمی‌توانم بمانم.",replay)
        assertEquals(parts.fold(prefix) { base,s -> NoteText.render(base,s,prefix.length,prefs) },replay)
        assertEquals("می روم کتاب ها",NoteText.render("","می روم کتاب ها",0,emptyMap()))
        assertEquals("علامت پرسش",NoteText.render("علامت","پرسش",5,prefs))
        assertEquals("می روستا",NoteText.render("می","روستا",0,prefs))
    }
}
