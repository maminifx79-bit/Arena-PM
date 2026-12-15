package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AdaptiveMemoryTest {
    @Test fun learnsWordCorrectionsFromAlignmentAndAppliesOffline() {
        val (updated, pairs) = AdaptiveMemory.learnFromAlignment(
            existingRaw = "",
            offlineText = "فردا گزارش بفرستم به ارمان",
            betterText = "فردا گزارش بفرستم به آرمان",
        )
        assertEquals(listOf("ارمان" to "آرمان"), pairs)
        val offlineCorrected = AdaptiveMemory.applyWords("تماس با ارمان ساعت ۵", updated)
        assertEquals("تماس با آرمان ساعت ۵", offlineCorrected)
    }

    @Test fun skipsNumericAndUnrelatedEdits() {
        val (updated, pairs) = AdaptiveMemory.learnFromAlignment(
            existingRaw = "",
            offlineText = "ساعت ۵ جلسه",
            betterText = "ساعت ۸ جلسه",
        )
        assertTrue(pairs.isEmpty())
        assertEquals("", updated)
    }

    @Test fun learnsProjectRoutingForOfflineQuickParser() {
        var prefsRaw = AdaptiveMemory.learnProjectKeywords("", "تمدید دامنه فروشگاه", "p-web")
        prefsRaw = AdaptiveMemory.learnProjectKeywords(prefsRaw, "تمدید سرور فروشگاه", "p-web")
        val prefs = mapOf(AdaptiveMemory.KEY_PROJECTS to prefsRaw)
        val projects = listOf(
            Project(id = "p-home", name = "خانه"),
            Project(id = "p-web", name = "سایت"),
        )
        val adaptiveKeywords = AdaptiveMemory.projectKeywords(prefs, projects.map { it.id }.toSet())
        val vocab = ProjectVocabulary.build(projects, emptyList(), emptyList(), adaptiveKeywords = adaptiveKeywords)
        val parsed = QuickParser.parse(
            text = "فردا تمدید هاست فروشگاه",
            today = LocalDate.of(2026, 12, 13),
            vocabulary = vocab,
            currentProject = null,
            defaultDay = null,
            sections = emptyList(),
            initialSection = null,
            compact = true,
            voice = true,
            now = LocalTime.of(10, 0),
        )
        assertEquals(1, parsed.size)
        assertEquals("p-web", parsed.first().project)
    }
}
