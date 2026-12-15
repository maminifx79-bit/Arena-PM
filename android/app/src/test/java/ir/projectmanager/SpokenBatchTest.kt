package ir.projectmanager

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SpokenBatchTest {
    private val today = LocalDate.of(2026,12,13)
    private val projects = listOf("کاری","خرید","شخصی","خانه").map { Project(id=it,name=it) }
    private val vocabulary = ProjectVocabulary.build(projects,emptyList(),emptyList())
    private fun parse(text: String) = QuickParser.parse(text,today,vocabulary,voice=true)

    @Test fun endpointNoiseNeverFilesAnExtraCard() {
        for (noise in listOf("ما","ما ما","ما،","و ما","مَا")) {
            assertEquals("",SpeechText.taskSegment(noise))
            val rows = parse("$noise\nپروژه کاری با علی تماس بگیرم\n$noise\nو درباره قرارداد صحبت کنم\n$noise")
            assertEquals("با علی تماس بگیرم و درباره قرارداد صحبت کنم",rows.single().title)
            assertTrue(canAutoFile(rows,emptyList()))
        }
        assertTrue(parse("ما").isEmpty())
        assertEquals(1,parse("پروژه کاری گزارش بفرستم و ما").size)
        assertEquals("جلسه ما رو یادداشت کنم",parse("پروژه کاری جلسه ما رو یادداشت کنم").single().title)
        assertEquals("ما",NoteText.append("","ما",true,true,false))
        assertEquals("ما",QuickParser.parse("ما",today,vocabulary).single().title)
        assertFalse(canAutoFile(listOf(Suggestion("ما","کاری",today,namedProject=true)),emptyList()))
    }

    @Test fun autoRouteExistingNewAndReturningDestinations() {
        val chunks = listOf("پروژه کاری گزارش بفرستم و با سارا تماس بگیرم","پروژه خونه قبض برق رو پرداخت کنم",
            "پروژه ساحل آبی فردا پوستر بفرستم","پروژه کاری فاکتور رو ارسال کنم","پروژه ساحل آبی لوگو رو بررسی کنم")
        for (separator in listOf(" و "," بعدش ","، ","\nما\n"," ")) {
            val rows = parse(chunks.joinToString(separator))
            assertEquals(listOf("کاری","کاری","خانه","ساحل آبی","کاری","ساحل آبی"),rows.map { it.project ?: it.newProject },separator)
            assertTrue(canAutoFile(rows,emptyList()),separator)
        }
        println("GOLDEN 5/5 spoken batch boundaries, 30 routed tasks")
        val numbered = parse("پروژه کاری کار اول گزارش بفرستم کار دوم با علی تماس بگیرم پروژه خانه کار اول قبض برق رو پرداخت کنم کار دوم اتاق رو تمیز کنم")
        assertEquals(listOf("کاری","کاری","خانه","خانه"),numbered.map { it.project })
        assertEquals("ارسال گزارش",numbered.first().title)
        val created = parse("پروژه جدید به اسم ساحل بساز و برای اون پروژه فردا با سارا تماس بگیرم و شیر بخرم")
        assertEquals(listOf("ساحل","ساحل"),created.map { it.newProject })
        assertTrue(canAutoFile(created,emptyList()))
    }

    @Test fun categoryRoutingKeepsAmbiguityAndDuplicateGuards() {
        val rows = parse("قبض برق رو پرداخت کنم و شیر بخرم و فاکتور بفرستم و پاسپورت رو تمدید کنم")
        assertEquals(listOf("خانه","خرید","کاری","شخصی"),rows.map { it.project })
        assertTrue(canAutoFile(rows,emptyList()))
        val aliases = ProjectVocabulary.build(projects + Project(id="custom",name="خونه"),emptyList(),emptyList())
        assertEquals("custom",QuickParser.parse("پروژه خونه قبض بدم",today,aliases,voice=true).single().project)
        val tied = QuickParser.parse("پوستر بفرستم",today,listOf(Vocabulary("a",listOf("الف"),listOf("پوستر")),
            Vocabulary("b",listOf("ب"),listOf("پوستر"))),voice=true)
        assertFalse(canAutoFile(tied,emptyList()))
        assertFalse(canAutoFile(rows + rows.last(),emptyList()))
        assertFalse(canAutoFile(parse("پروژه کاری ساعت هشت جلسه دارم"),emptyList()))
    }

    @Test fun singleSpokenSentenceAcrossPausesNeverSplits() {
        val hr = ProjectVocabulary.build(listOf(Project(id = "hr", name = "پروژه منابع")), emptyList(), emptyList())
        val sentence = "پروژه منابع\nقرارداد پرسنل\nرو تا اخر هفته\nباید ارسال کنم"
        val rows = QuickParser.parse(sentence, today, hr, voice = true)
        assertEquals(1, rows.size)
        assertEquals("hr", rows.single().project)
        assertEquals("ارسال قرارداد پرسنل", rows.single().title)
        assertEquals(today.plusDays(5), rows.single().date)
        assertTrue(canAutoFile(rows, emptyList()))
    }
}
