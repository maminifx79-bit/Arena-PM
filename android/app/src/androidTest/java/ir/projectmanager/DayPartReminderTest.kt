package ir.projectmanager

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DayPartReminderTest {
    @Test fun spokenDaysReachRoomWithIndependentReminders() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val db = ctx.db()
        val zone = ZoneId.of("Asia/Tehran")
        val today = LocalDate.now(zone)
        val rows = listOf("فردا صبح نان بخرم", "فردا بعد از ظهر با سارا تماس بگیرم", "فردا ساعت ۱۶:۲۵ گزارش بفرستم و نیم ساعت قبل یادم بنداز").map {
            QuickParser.parse(it,today,emptyList(),voice=true,now=LocalTime.NOON,schedulePrefs=emptyMap()).single()
        }
        val receipt = db.saveSuggestions(rows,zone,true,newId())
        try {
            ctx.refreshAlerts()
            val expected = listOf("09:00","15:00","15:55","16:25").map { today.plusDays(1).atTime(LocalTime.parse(it)).atZone(zone).toInstant().toEpochMilli() }
            val saved = receipt.tasks.flatMap { db.records().reminders(it) }
            assertEquals(expected,saved.map { it.reminder_at_utc }.sorted())
            val ledger = ctx.getSharedPreferences("alarm-queue",Context.MODE_PRIVATE)
            for (row in saved) assertEquals(row.reminder_at_utc,ledger.getLong("t:${row.id}",0L))
        } finally { db.undoCapture(receipt); ctx.refreshAlerts() }
    }

    @Test fun packagedChimesAndPrivacy() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        if (android.os.Build.VERSION.SDK_INT >= 33) InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(ctx.packageName,android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val before = ctx.alertProfile()
        val profile = AlertProfile(mapOf("reminders" to "rain","urgent" to "pulse","notes" to "silent"),false,false)
        try {
            val soundNames = tones.keys - setOf("silent","system")
            assertEquals(16,soundNames.size)
            for (sound in soundNames) ctx.contentResolver.openInputStream(ctx.toneUri(sound)!!)!!.use { assertEquals('R'.code,it.read()) }
            profile.save(ctx)
            assertEquals(ctx.toneUri("rain"),manager.getNotificationChannel(profile.channel("reminders")).sound)
            assertNull(manager.getNotificationChannel(profile.channel("notes")).sound)
            assertTrue(ctx.postReminder())
            runBlocking {
                kotlinx.coroutines.withTimeout(5000) {
                    while (manager.activeNotifications.none { it.tag == "sample" }) kotlinx.coroutines.delay(100)
                }
            }
            val notification = manager.activeNotifications.first { it.tag == "sample" }.notification
            assertEquals(profile.channel("reminders"),notification.channelId)
            assertNotNull(notification.publicVersion)
            val muted = profile.copy(audible=false)
            // A test notification previews the unsaved switch, without changing real reminders.
            assertTrue(ctx.postReminder(sampleProfile=muted))
            runBlocking {
                kotlinx.coroutines.withTimeout(5000) {
                    while (manager.activeNotifications.none { it.tag == "sample" && it.notification.channelId == muted.channel("reminders") }) kotlinx.coroutines.delay(100)
                }
            }
            assertNull(manager.getNotificationChannel(muted.channel("reminders")).sound)
            assertEquals("rain",ctx.alertProfile().effective("reminders"))
        } finally { manager.cancel("sample",1); before.save(ctx) }
    }
}
