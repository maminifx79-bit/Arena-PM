package ir.projectmanager

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import kotlin.math.*

class NoteLanguageTest {
    private fun dictation(vararg parts: String) = SmartNote.draft(parts.map { SpeechPhrase(it,emptyList()) },emptyMap())
    @Test fun sentenceBoundariesDoNotRequireASpeechEndpoint() {
        for ((spoken,expected) in listOf(
            "جلسه تمام شد فردا به دفتر می روم" to "جلسه تمام شد. فردا به دفتر می‌روم.",
            "چطور می توانیم بهتر کار کنیم آیا آماده هستیم" to "چطور می‌توانیم بهتر کار کنیم؟ آیا آماده هستیم؟",
            "هوا خوب بود اما خسته بودیم" to "هوا خوب بود، اما خسته بودیم.",
            "قرار شد فردا گزارش را بفرستیم" to "قرار شد فردا گزارش را بفرستیم.",
            "گفتیم فردا به تهران می رویم" to "گفتیم فردا به تهران می‌رویم.",
            "نسخه جدید نرم افزار سریع تر است" to "نسخه جدید نرم‌افزار سریع‌تر است.",
            "هزینه دو میلیون و نیم تومان بود" to "هزینه ۲٬۵۰۰٬۰۰۰ تومان بود.",
            "هزینه دو و نیم میلیون تومان است" to "هزینه ۲٬۵۰۰٬۰۰۰ تومان است.",
            "مسافت سه ممیز پنج کیلومتر" to "مسافت ۳٫۵ کیلومتر",
            "پیشرفت نود و دو درصد" to "پیشرفت ۹۲٪",
            "شماره یک دو سه چهار" to "شماره یک دو سه چهار",
            "موضوع برو به سطر بعدی سوال" to "موضوع\nسوال",
            "من خیلی خیلی خوشحال بودم" to "من خیلی خیلی خوشحال بودم."
        )) {
            assertEquals(expected,dictation(spoken),spoken)
            for (i in spoken.indices.filter { spoken[it]==' ' }) {
                assertEquals(expected,dictation(spoken.take(i),spoken.drop(i+1)),"$spoken at $i")
            }
        }
    }
    @Test fun approvedPairIsMinimalAndBounded() {
        val pair = NoteCorrection.difference("امروز با بهرام تماس گرفتم","امروز با بهنام تماس گرفتم")!!
        assertEquals("بهرام" to "بهنام",pair)
        val source = NoteCorrection.store("درخت=درختان\nبهرام=باران",pair)!!
        assertEquals("با بهنام و بهرامی",SpeechDictionary(source).apply("با بهرام و بهرامی"))
        for (s in listOf("", "۱۲۳", "خط جدید", "نام=جدید", "چند کلمه بیشتر از ظرفیت مجاز")) assertNull(NoteCorrection.difference("نام",s))
    }
    @Test fun contextRequiresBothAnchorsAndAnActualCandidate() {
        val p = SpeechPhrase("با بهرام تماس گرفتم",listOf("با بهنام تماس گرفتم"),doubtful=setOf(1))
        val earlier = "امروز با بهنام تماس داشتم"
        assertEquals("با بهنام تماس گرفتم.",SmartNote.draft(listOf(p),emptyMap(),earlier))
        for (prefix in listOf("با بهنام صحبت","بهنام تماس گرفت", "با بهرام تماس گرفتم $earlier"))
            assertEquals(p.text, NoteCorrection.contextual(listOf(p),prefix).single().text)
        assertEquals("با بهرام تماس گرفتم.",SmartNote.draft(listOf(p),mapOf("note.context" to "false"),earlier))
    }
    @Test fun silenceAndNoiseDoNotChangeLengthOrInput() {
        val zero = ShortArray(32000)
        assertFalse(NoteAudio.noisy(zero,zero.size))
        assertArrayEquals(zero,NoteAudio.filter(zero,zero.size))
        val rng = java.util.Random(14)
        val clip = ShortArray(32000) { i -> (rng.nextGaussian()*350 + if (i in 8000..23999) 8000*sin(2*PI*320*i/16000) else 0.0).toInt().toShort() }
        val before = clip.copyOf()
        assertTrue(NoteAudio.noisy(clip,clip.size))
        val out = NoteAudio.filter(clip,clip.size)
        assertArrayEquals(before,clip)
        assertEquals(before.size,out.size)
        fun energy(x:ShortArray, r:IntRange) = r.sumOf { x[it].toDouble()*x[it] }
        assertTrue(energy(out,1000..7000)<.7*energy(before,1000..7000))
        assertTrue(energy(out,9000..22000)>.7*energy(before,9000..22000))
    }
    @Test fun richerPersianMorphologyAndContextualRepair() {
        assertEquals("زمان‌بندی درست می‌شود، البته فردا بررسی می‌کنیم.",
            dictation("زمان بندی درست می شود البته فردا بررسی می کنیم"))
        val p = SpeechPhrase("با ارمان صحبت کردیم", listOf("با آرمان صحبت کردیم"), doubtful = setOf(1))
        val earlier = "دیروز با آرمان صحبت داشتیم"
        assertEquals("با آرمان صحبت کردیم.", SmartNote.draft(listOf(p), emptyMap(), earlier))
    }
}
