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

    @Test fun alignsZwnjSplitsAndStripsStrayPunctuation() {
        val voskTokens = listOf(
            VoskToken("می", 0.90),
            VoskToken("خوام", 0.92),
            VoskToken("نان", 0.99),
            VoskToken("بخرم", 0.98),
        )
        val merged = DualEngineFusion.merge(
            voskTokens = voskTokens,
            voskText = "می خوام نان بخرم",
            shenavaText = "می‌خوام نان بخرم،",
        )
        assertEquals("می‌خوام نان بخرم", merged)
    }

    @Test fun prefersDomainAndProjectWordsOverHighConfVoskMisrecognition() {
        val voskTokens = listOf(
            VoskToken("برای", 0.98),
            VoskToken("فروش", 0.94),
            VoskToken("اسما", 0.88),
            VoskToken("گزارش", 0.99),
            VoskToken("بفرستم", 0.98),
        )
        val merged = DualEngineFusion.merge(
            voskTokens = voskTokens,
            voskText = "برای فروش اسما گزارش بفرستم",
            shenavaText = "برای پروژه آسمان گزارش بفرستم",
            preferredWords = setOf("آسمان"),
        )
        assertEquals("برای پروژه آسمان گزارش بفرستم", merged)
    }

    @Test fun usesAnchoredVoskNbestToConfirmShenavaWord() {
        val voskTokens = listOf(
            VoskToken("شیر", 0.98),
            VoskToken("و", 0.99),
            VoskToken("نام", 0.94),
            VoskToken("بخرم", 0.98),
        )
        val merged = DualEngineFusion.merge(
            voskTokens = voskTokens,
            voskText = "شیر و نام بخرم",
            shenavaText = "شیر و نان بخرم",
            voskAlternatives = listOf("شیر و نام بخرم", "شیر و نان بخرم"),
        )
        assertEquals("شیر و نان بخرم", merged)
    }

    @Test fun detectsTokenMismatchOnlyWhenEnginesDisagree() {
        val agreed = listOf(VoskToken("فردا", 0.99), VoskToken("نان", 0.90), VoskToken("بخرم", 0.98))
        assertEquals(false, DualEngineFusion.hasTokenMismatch(agreed, "فردا نان بخرم", "فردا نان بخرم."))
        assertEquals(false, DualEngineFusion.hasTokenMismatch(emptyList(), "", "فردا نان بخرم"))
        assertEquals(true, DualEngineFusion.hasTokenMismatch(agreed, "فردا نان بخرم", "فردا شیر بخرم"))
    }

    @Test fun v4ArbitratesZwnjSplitsAndPhoneticHomophonesAndGhostMa() {
        // 1. V4 joins split "می خواست" when neural emits "می‌خواست"
        val splitTokens = listOf(
            VoskToken("می", 0.91),
            VoskToken("خواست", 0.92),
            VoskToken("گزارش", 0.98),
            VoskToken("بده", 0.95),
        )
        val joined = DualEngineFusion.merge(
            voskTokens = splitTokens,
            voskText = "می خواست گزارش بده",
            shenavaText = "می‌خواست گزارش بده",
        )
        assertEquals("می‌خواست گزارش بده", joined)

        // 2. V4 drops trailing low-confidence Vosk "ما" ghost hallucination
        val ghostTokens = listOf(
            VoskToken("فردا", 0.98),
            VoskToken("شیر", 0.97),
            VoskToken("بخرم", 0.96),
            VoskToken("ما", 0.48),
        )
        val noGhost = DualEngineFusion.merge(
            voskTokens = ghostTokens,
            voskText = "فردا شیر بخرم ما",
            shenavaText = "فردا شیر بخرم",
        )
        assertEquals("فردا شیر بخرم", noGhost)

        // 3. V4 uses phonetic-stem tie-breaking on low-confidence Vosk substitution
        val phoneticTokens = listOf(
            VoskToken("فردا", 0.99),
            VoskToken("اسر", 0.58),
            VoskToken("تماس", 0.98),
            VoskToken("بگیرم", 0.97),
        )
        val phonetic = DualEngineFusion.merge(
            voskTokens = phoneticTokens,
            voskText = "فردا اسر تماس بگیرم",
            shenavaText = "فردا عصر تماس بگیرم",
        )
        assertEquals("فردا عصر تماس بگیرم", phonetic)
    }
}
