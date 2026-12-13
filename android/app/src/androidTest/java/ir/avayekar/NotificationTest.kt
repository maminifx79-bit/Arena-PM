package ir.avayekar

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class NotificationTest {
    @Test fun androidAlarmPostsAndActionsPersist() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (Build.VERSION.SDK_INT >= 33) ui.grantRuntimePermission(ctx.packageName,android.Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31) ui.executeShellCommand("appops set ${ctx.packageName} SCHEDULE_EXACT_ALARM allow").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val dao = ctx.db().records()
        val due = System.currentTimeMillis()+6500L
        val task = Task(title = "آزمایش اعلان",due_at_utc = due,priority = "urgent")
        try {
            assertTrue(ctx.notificationsAllowed())
            assertTrue(ctx.exactAllowed())
            dao.save(task,emptyList(),emptyList(),listOf(0))
            val alarm = dao.reminders(task.id).single()
            // Remove the system schedule and exercise the same no-data receiver path as boot/time changes.
            val intent = android.content.Intent(ctx,AlarmReceiver::class.java)
            val pending = android.app.PendingIntent.getBroadcast(ctx,alarm.id.hashCode(),
                android.content.Intent(intent).setData(android.net.Uri.parse("avaye://reminder/${alarm.id}")),
                android.app.PendingIntent.FLAG_IMMUTABLE)
            delay(600)
            ctx.getSystemService(android.app.AlarmManager::class.java).cancel(pending)
            ctx.sendBroadcast(intent)
            withTimeout(25000) { while (manager.activeNotifications.none { it.tag == alarm.id }) delay(200) }
            val shown = manager.activeNotifications.single { it.tag == alarm.id }.notification
            assertEquals("urgent",shown.channelId)
            assertNotNull(shown.contentIntent)
            assertEquals(2,shown.actions.size)
            shown.actions[1].actionIntent.send()
            withTimeout(8000) { while (dao.reminders(task.id).single().reminder_at_utc == due) delay(100) }
            val later = dao.reminders(task.id).single()
            assertTrue(later.reminder_at_utc >= due+590000L)
            assertTrue(ctx.postReminder(task,later))
            withTimeout(8000) { while (manager.activeNotifications.none { it.tag == alarm.id }) delay(100) }
            manager.activeNotifications.single { it.tag == alarm.id }.notification.actions[0].actionIntent.send()
            withTimeout(8000) { while (dao.task(task.id)?.is_completed != true) delay(100) }
            assertTrue(dao.task(task.id)!!.is_completed)
        } finally { dao.trash(task.id,true) }
    }
}
