package ir.projectmanager

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SpeechReplayTest {
    @Test fun replayDoesNotReadUnusedSamplesOrModifyAudio() {
        val input = shortArrayOf(0,100,200,300,Short.MIN_VALUE)
        assertArrayEquals(shortArrayOf(0,94,188,282,300),SpeechReplay.resample(input,4,94))
        assertArrayEquals(shortArrayOf(0,106,212,300),SpeechReplay.resample(input,4,106))
        assertEquals(Short.MIN_VALUE,input.last())
        assertThrows(IllegalArgumentException::class.java) { SpeechReplay.resample(input,6,94) }
        assertThrows(IllegalArgumentException::class.java) { SpeechReplay.resample(input,0,106) }
    }
    @Test fun extraReadingsCannotInfluenceTheAutomaticDestination() {
        val base = listOf("پروژه بار","پروژه باغ","پروژه بارش","پروژه بازار")
        val result = Transcript("پروژه بارن",true,base,listOf("پروژه باران","پروژه باران"))
        assertEquals(base.take(3)+"پروژه باران",result.choices())
        assertEquals(result.words,SpeechContext.choose(result.words,result.alternatives,setOf("باران")))
        assertTrue(result.uncertain)
        assertEquals(base.take(3),result.copy(replay=listOf("پروژه بارن"," ")).choices())
    }
    @Test fun markOnlyAlignedUncertainWordsAndClearOnEdit() {
        val item = Transcript.parse("""{"text":"جلسه فردا صبح","result":[{"word":"جلسه","conf":1},{"word":"فردا","conf":0.51},{"word":"صبح","conf":1}]}""")
        assertEquals(setOf(1),item.weak)
        val phrase = SpeechPhrase(item.words,emptyList(),true,doubtful=item.weak)
        assertEquals(listOf(5..8),phrase.markedRanges())
        assertTrue(phrase.edit("جلسه امروز صبح").markedRanges().isEmpty())
        assertTrue(Transcript.parse("""{"text":"جلسه فردا","result":[{"word":"جلسه","conf":0.1}]}""").weak.isEmpty())
        val variants = SpeechReplay.merge("جلسه فردا صبح با علی",emptyList(),listOf("جلسه شنبه صبح با مریم"),setOf(1))
        assertEquals("جلسه شنبه صبح با علی",variants.first())
    }
}
