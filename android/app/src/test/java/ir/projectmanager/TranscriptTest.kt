package ir.projectmanager

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class TranscriptTest {
    @Test fun neverTrustMissingOrWeakWords() {
        assertTrue(Transcript.parse("""{"text":"جلسه"}""").uncertain)
        assertTrue(Transcript.parse("""{"text":"تماس فردا","result":[{"conf":1},{"conf":0.62}]}""").uncertain)
        val heard = Transcript.parse("""{"text":"ساعت نه","result":[{"conf":1},{"conf":1}]}""")
        assertFalse(heard.uncertain)
        assertTrue(heard.confusableClock())
        assertTrue(Transcript("فردا ساعت ده صبح",false).confusableClock())
        assertFalse(Transcript("خانه",false).confusableClock())
    }
}
