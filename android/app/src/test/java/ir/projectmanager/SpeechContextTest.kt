package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SpeechContextTest {
    private val names = setOf("باران","بارانآبی","بهار")
    @Test fun onlyRepairTheExplicitDestination() {
        val source = "پروژه بارن آبی فردا ساعت هشت به سارا زنگ بزنم"
        val better = source.replace("بارن","باران")
        assertEquals(better,SpeechContext.choose(source,listOf(better),names))
        for (other in listOf(better.replace("سارا","مریم"),better.replace("هشت","ده"),better.replace("فردا","امشب"))) {
            assertEquals(source,SpeechContext.choose(source,listOf(other),names))
        }
        assertEquals(source,SpeechContext.choose(source,listOf(better,better.replace("باران آبی","بهار")),names))
        assertEquals(better,SpeechContext.choose(better,listOf(better.replace("باران آبی","بهار")),names))
        val quote = "به علی زنگ بزنم و بگم پروژه بارن آبی تموم شد"
        assertEquals(quote,SpeechContext.choose(quote,listOf(quote.replace("بارن","باران")),names))
    }
    @Test fun literalDictionaryDoesNotChain() {
        val words = SpeechDictionary("بارن=باران\nبارن آبی = نام تازه\nباران = مهر\nسی پلاس = C++")
        assertTrue(words.valid)
        assertEquals("باران نام تازه بارندگی C++",words.apply("بارن بارن آبی بارندگی سی پلاس"))
        for (line in listOf("الف=", "ب=الف\nب=ج", "الف=ب=ج", "=د", "الف")) assertFalse(SpeechDictionary(line).valid)
    }
    @Test fun recognitionPausesDoNotInventTasks() {
        val day = LocalDate.of(2026,12,13)
        val vocabulary = listOf(Vocabulary("blue",listOf("باران آبی")),Vocabulary("spring",listOf("بهار")))
        val raw = "پروژه باران\nآبی فردا\nساعت\nهشت\nو نیم صبح گزارش رو\nبفرستم\nپروژه بهار با علی تماس\nبگیرم"
        val rows = QuickParser.parse(raw,day,vocabulary,voice=true)
        assertEquals(listOf("blue","spring"),rows.map { it.project },rows.toString())
        assertEquals(day.plusDays(1),rows[0].date)
        assertEquals(LocalTime.of(8,30),rows[0].time)
        assertTrue("گزارش" in rows[0].title)
        assertTrue("علی" in rows[1].title)
    }
    @Test fun punctuationAndEmphasisAcrossPauses() {
        val a = NoteText.append("","گیومه باز خیلی خیلی خوب گیومه بسته علامت",true,true,false)
        val (base,words) = NoteText.bridge(a,"تعجب پاراگراف جدید موارد دو نقطه مورد بعدی کار",0)
        assertEquals("«خیلی خیلی خوب»!\n\nموارد:\n• کار",NoteText.append(base,words,true,true,false))
        assertEquals(a,NoteText.bridge(a,"سوال",a.length).first)
        assertEquals("سطر جدید",NoteText.append("","سطر جدید",true,false,false))
        assertEquals("کار کارگاه",SpeechText.taskSegment("کار کارگاه"))
    }

    @Test fun projectReferenceUsesTheLastOwnerAndNeverCreatesOne() {
        val day = LocalDate.of(2026,12,13)
        val projects = listOf(Vocabulary("blue",listOf("باران آبی")))
        for (header in listOf("توی همون پروژه", "برای همین پروژه", "این پروژه")) {
            val rows = QuickParser.parse("پروژه باران آبی گزارش بفرستم و $header فردا فاکتور بفرستم",day,projects,voice=true)
            assertEquals(listOf("blue","blue"),rows.map { it.project },rows.toString())
            assertEquals(day.plusDays(1),rows.last().date)
            val missing = QuickParser.parse("$header فاکتور بفرستم",day,projects,voice=true).single()
            assertNull(missing.newProject)
            assertTrue(missing.needsReview)
        }
    }
    @Test fun choicesRemainReversible() {
        val phrase = SpeechPhrase("کارت",listOf("کار","بار"))
        assertEquals(phrase,phrase.select("کار").select("کارت"))
        assertThrows(IllegalArgumentException::class.java) { phrase.select("متن دلخواه") }
    }
}
