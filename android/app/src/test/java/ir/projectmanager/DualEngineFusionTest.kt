package ir.projectmanager

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DualEngineFusionTest {
    @Test fun replacesLowConfidenceVoskWordsWithShenava() {
        val voskTokens = listOf(
            VoskToken("فردا", 1.0),
            VoskToken("ساعت", 1.0),
            VoskToken("نه", 1.0),
            VoskToken("با", 1.0),
            VoskToken("سران", 0.54),
            VoskToken("تماس", 1.0),
            VoskToken("بگیرم", 1.0),
        )
        val merged = DualEngineFusion.merge(
            voskTokens = voskTokens,
            voskText = "فردا ساعت نه با سران تماس بگیرم",
            shenavaText = "فردا ساعت نه با سارا تماس بگیرم",
        )
        assertEquals("فردا ساعت نه با سارا تماس بگیرم", merged)
    }

    @Test fun keepsHighConfidenceVoskSpellingOverNoisyNeuralEnding() {
        val voskTokens = listOf(
            VoskToken("گزارش", 0.98),
            VoskToken("فروش", 0.99),
            VoskToken("را", 1.0),
            VoskToken("آماده", 0.97),
            VoskToken("کنم", 0.96),
        )
        val merged = DualEngineFusion.merge(
            voskTokens = voskTokens,
            voskText = "گزارش فروش را آماده کنم",
            shenavaText = "گزارش فروش را آماده کنند",
        )
        assertEquals("گزارش فروش را آماده کنم", merged)
    }

    @Test fun insertsWordMissedByVoskAndNormalizesArabicCharacters() {
        val voskTokens = listOf(
            VoskToken("براي", 0.95),
            VoskToken("پروژه", 0.96),
            VoskToken("نان", 0.99),
            VoskToken("بخرم", 0.97),
        )
        val merged = DualEngineFusion.merge(
            voskTokens = voskTokens,
            voskText = "براي پروژه نان بخرم",
            shenavaText = "برای پروژه آسمان شیر و نان بخرم",
        )
        assertEquals("برای پروژه آسمان شیر و نان بخرم", merged)
    }
}
