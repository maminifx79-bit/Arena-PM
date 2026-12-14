package ir.projectmanager

import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SmartReviewTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun contextualNameIsSuggestedOnlyInTheTail() {
        val accepted = AtomicReference<String>()
        val p = SpeechPhrase("با بهرام تماس گرفتم",listOf("با بهنام تماس گرفتم"),doubtful=setOf(1))
        val activity = rule.activity
        rule.runOnUiThread {
            activity.setContent {
                SmartReview(" "+p.text,listOf(p),emptyMap(),500,{},"امروز با بهنام تماس داشتم") { accepted.set(it) }
            }
        }
        rule.waitUntil(8000) { rule.onAllNodesWithTag("compareNote").fetchSemanticsNodes().isNotEmpty() }
        assertNull(accepted.get())
        rule.onNodeWithTag("applyNote").performClick()
        assertEquals(" با بهنام تماس گرفتم.",accepted.get())
    }
    @Test fun previewWaitsForExplicitConsentAndPreservesPrefixSpace() {
        val accepted = AtomicReference<String>()
        val text = "آیا ساعت دو و نیم عصر جلسه داریم"
        val activity = rule.activity
        rule.runOnUiThread {
            activity.setContent {
                SmartReview(" $text",listOf(SpeechPhrase(text,emptyList())),emptyMap(),500,{}) { accepted.set(it) }
            }
        }
        rule.waitUntil(8000) { rule.onAllNodesWithTag("compareNote").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("compareNote").performClick()
        rule.onNodeWithTag("applyNote").assertIsNotEnabled()
        assertNull(accepted.get())
        rule.onNodeWithTag("compareNote").performClick()
        rule.onNodeWithTag("applyNote").performClick()
        assertEquals(" آیا ساعت ۰۲:۳۰ عصر جلسه داریم؟",accepted.get())
    }
}
