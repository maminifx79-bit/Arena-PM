package ir.avayekar

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class SpeechTextTest {
    @Test fun repairAndProtect() {
        assertEquals("پروژه باران فردا تماس بگیرم",SpeechText.clean("اممم پروژه پروژه باران [نویز] امروز نه فردا تما تماس بگیرم",true))
        assertEquals("پروژه آفتاب کار",SpeechText.clean("پروژه باران نه ببخشید پروژه آفتاب کار",true))
        assertTrue(SpeechText.pick(listOf("[noise]","خرید"),null,true).uncertain)
        assertEquals("خرید",SpeechText.pick(listOf("[noise]","خرید"),null,true).text)
        assertTrue(SpeechText.pick(listOf("پروژه مهر"),floatArrayOf(0.3f),true).uncertain)
        assertFalse(SpeechText.pick(listOf("ساعت نه"),null,true).uncertain)
        assertEquals("",SpeechText.clean("[موسیقی] اممم",true))
    }
    @Test fun proseIsNotACommand() {
        val first = NoteText.append("","پروژه باران خیلی خیلی مهم است پایان جمله",true,true,false)
        assertEquals("پروژه باران خیلی خیلی مهم است.",first)
        assertEquals(first+"\n\nفردا، جلسه",NoteText.append(first,"پاراگراف جدید فردا ویرگول جلسه",true,true,false))
        assertEquals("اممم خط جدید",NoteText.append("","اممم خط جدید",false,false,false))
        assertEquals("الف\n\nب",NoteText.append("الف","ب",true,false,true))
    }
}
