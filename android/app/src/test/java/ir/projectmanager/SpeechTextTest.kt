package ir.projectmanager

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
    @Test fun knownProjectsBiasCloseHypothesesButNeverAllowBlindSwitching() {
        val names = setOf("باران","بهار")
        val close = SpeechText.pick(listOf("پروژه بارن جلسه","پروژه باران جلسه"),floatArrayOf(.63f,.6f),true,names)
        assertEquals("پروژه باران جلسه",close.text)
        assertTrue(close.uncertain)
        assertTrue(SpeechText.pick(listOf("پروژه بهار جلسه","پروژه باران جلسه"),null,true,names).uncertain)
        assertEquals("با باران تماس بگیرم",SpeechText.clean("با باران تماس بگیرم",true))
        assertEquals("ساعت نه صبح",SpeechText.clean("ساعت نه صبح",true))
        assertEquals("پروژه بارن",SpeechText.pick(listOf("پروژه بارن","پروژه باران"),floatArrayOf(.98f,.3f),true,names).text)
    }
    @Test fun laterProjectConflictsRequireReviewEvenWhenFirstProjectAgrees() {
        val first = "پروژه مهر گزارش بفرستم بعدش پروژه باران خرید کنم"
        for (alternative in listOf("آسمان","بارن")) {
            val picked = SpeechText.pick(listOf(first,first.replace("باران",alternative)),floatArrayOf(.81f,.79f),true,setOf("مهر","باران","آسمان"))
            assertTrue(picked.uncertain)
            assertEquals(first,picked.text)
        }
    }
    @Test fun correctionIsNotASecondTask() {
        for (a in listOf("دوشنبه","اول ماه بعد","۱۴۰۵/۱۰/۰۲","پس‌فردا")) {
            for (b in listOf("پنجشنبه","بیست و پنجم ماه","1405/10/03","پس فردا")) {
                assertEquals("$b گزارش بفرستم",SpeechText.clean("$a، نه ببخشید، $b گزارش بفرستم",true))
            }
        }
        val rows = QuickParser.parse("برای خانه خرید کنم، بعدش برای دفتر قرارداد بفرستم",java.time.LocalDate.of(2026,12,13),
            listOf(Vocabulary("a",listOf("خانه")),Vocabulary("b",listOf("دفتر"))))
        assertEquals(listOf("a","b"),rows.map { it.project })
    }

    @Test fun standaloneShortWordsAreNotDeletedAsStutters() {
        assertEquals("خط خطی", SpeechText.clean("خط خطی", true))
        assertEquals("بار باران", SpeechText.clean("بار باران", true))
        assertEquals("بخش بخشنامه", SpeechText.clean("بخش بخشنامه", true))
        assertEquals("کم کمک کنیم", SpeechText.clean("کم کمک کنیم", true))
        assertEquals("چک چک‌لیست", SpeechText.clean("چک چک‌لیست", true))
        assertEquals("ما ماشین را آماده کنیم", SpeechText.clean("ما ماشین را آماده کنیم", true))
        assertEquals("بر بررسی فاکتور تمرکز کنیم", SpeechText.clean("بر بررسی فاکتور تمرکز کنیم", true))
        assertEquals("تماس بگیرم", SpeechText.clean("تما تماس بگیرم", true))
        assertEquals("ماشین", SpeechText.clean("ما- ماشین", true))
    }

    @Test fun clockPrioritySelfCorrectionsAndColloquialNormalization() {
        assertEquals("فردا ساعت ده گزارش بفرستم", SpeechText.clean("فردا ساعت نه نه ببخشید ساعت ده گزارش بفرستم", true))
        assertEquals("اولویت فوری خرید شیر", SpeechText.clean("اولویت معمولی نه ببخشید اولویت فوری خرید شیر", true))
        val norm = SpeechText.normalizeColloquial("می خوام برم خونه و گزارش رو بنویسم")
        assertTrue(norm.contains("می‌خوام"), norm)
        val noteClean = SpeechText.cleanForNote("اممم دیروز یه جلسه‌ی خوب داشتیم")
        assertFalse(noteClean.contains("اممم"), noteClean)
    }
}
