package ir.projectmanager

import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class GuideSoundTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()
    @Test fun guideSearch() {
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Persian voice guide").performClick()
        rule.onNodeWithTag("guideSearch").performTextInput("برو سطر بعدی")
        rule.onNodeWithTag("guideResults").performScrollToNode(hasText("یادداشت • رفتن به سطر بعد"))
        rule.onNodeWithText("یادداشت • رفتن به سطر بعد").assertExists()
        rule.onNodeWithTag("guideSearch").performTextReplacement("سر موعد")
        rule.onNodeWithTag("guideResults").performScrollToNode(hasText("کار • یادآوری و هشدار"))
        rule.onNodeWithText("کار • یادآوری و هشدار").assertExists()
    }
    @Test fun defaultSoundAndMuteRestore() {
        val ctx = rule.activity
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val before = ctx.alertProfile()
        try {
            assertTrue(before.audible)
            for (kind in alertKinds.keys) {
                val channel = manager.getNotificationChannel(before.channel(kind))
                assertEquals(ctx.toneUri("bell"),channel.sound)
                assertEquals(AudioAttributes.USAGE_NOTIFICATION,channel.audioAttributes.usage)
                assertTrue(channel.importance >= NotificationManager.IMPORTANCE_DEFAULT)
            }
            for (tone in tones.keys - setOf("silent","system")) {
                val player = requireNotNull(MediaPlayer.create(ctx,ctx.toneUri(tone)))
                try { assertTrue(player.duration > 500) } finally { player.release() }
            }
            before.copy(audible=false).save(ctx)
            val muted = ctx.alertProfile()
            for (kind in alertKinds.keys) {
                assertNull(manager.getNotificationChannel(muted.channel(kind)).sound)
                assertEquals(before.tone(kind),muted.tone(kind))
            }
            muted.copy(audible=true).save(ctx)
            assertEquals(before,ctx.alertProfile())
        } finally { before.save(ctx) }
    }
}
