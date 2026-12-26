package ir.projectmanager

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
    private fun authorize(ctx: Context) {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        if (Build.VERSION.SDK_INT >= 33) ui.grantRuntimePermission(ctx.packageName,android.Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31) ui.executeShellCommand("appops set ${ctx.packageName} SCHEDULE_EXACT_ALARM allow").use {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()
        }
    }

    @Test fun androidAlarmPostsAndActionsPersist() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        authorize(ctx)
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val dao = ctx.db().records()
        val due = System.currentTimeMillis()+6500L
        val task = Task(title = "آزمایش اعلان",due_at_utc = due,priority = "urgent")
        val longTask = Task(title = "آزمایش آلارم قفل",due_at_utc = System.currentTimeMillis() + 10L * 60_000L)
        try {
            assertTrue(ctx.notificationsAllowed())
            assertTrue(ctx.exactAllowed())
            dao.save(longTask,emptyList(),emptyList(),listOf(0))
            delay(500)
            assertNotNull(ctx.getSystemService(android.app.AlarmManager::class.java).nextAlarmClock)
            dao.trash(longTask.id,true)
            dao.save(task,emptyList(),emptyList(),listOf(0))
            val alarm = dao.reminders(task.id).single()
            // Remove the system schedule and exercise the same no-data receiver path as boot/time changes.
            val intent = android.content.Intent(ctx,AlarmReceiver::class.java)
            val pending = ctx.alertWake()
            delay(400)
            ctx.getSystemService(android.app.AlarmManager::class.java).cancel(pending)
            ctx.sendBroadcast(intent)
            withTimeout(25000) { while (manager.activeNotifications.none { it.tag == alarm.id }) delay(200) }
            val shown = manager.activeNotifications.single { it.tag == alarm.id }.notification
            assertEquals("urgent.bell.1",shown.channelId)
            assertNotNull(shown.contentIntent)
            assertEquals(2,shown.actions.size)
            // Changing defaults after posting must not alter the duration printed on this button.
            dao.storeSettings(listOf(Setting("snooze","5")))
            shown.actions[1].actionIntent.send()
            withTimeout(8000) { while (dao.reminders(task.id).single().reminder_at_utc == due) delay(100) }
            val later = dao.reminders(task.id).single()
            assertTrue(later.reminder_at_utc >= due+590000L)
            withTimeout(8000) { while (manager.activeNotifications.any { it.tag == alarm.id }) delay(100) }
            shown.actions[0].actionIntent.send()
            delay(500)
            assertFalse(dao.task(task.id)!!.is_completed)
            assertTrue(ctx.postReminder(task,later))
            withTimeout(8000) { while (manager.activeNotifications.none { it.tag == alarm.id }) delay(100) }
            manager.activeNotifications.single { it.tag == alarm.id }.notification.actions[0].actionIntent.send()
            withTimeout(8000) { while (dao.task(task.id)?.is_completed != true) delay(100) }
            assertTrue(dao.task(task.id)!!.is_completed)
        } finally {
            dao.storeSettings(listOf(Setting("snooze","10")))
            dao.trash(longTask.id,true)
            dao.trash(task.id,true)
            dao.reminders(task.id).forEach { manager.cancel(it.id,1) }
        }
    }

    @Test fun simultaneousMissedAlertsRecoverOnceAndRespectNotePrivacy() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        authorize(ctx)
        val db = ctx.db()
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val at = System.currentTimeMillis()+3500L
        val task = Task(title = "آزمایش بازیابی",due_at_utc = at)
        val note = Note(title = "عنوان خصوصی",remind = at)
        val dao = db.records()
        try {
            dao.storeSettings(listOf(Setting("note.private","true"),Setting("note.delay","15")))
            dao.save(task,emptyList(),emptyList(),listOf(0))
            db.notes().save(note)
            ctx.refreshAlerts()
            val id = dao.reminders(task.id).single().id
            delay(600)
            ctx.getSystemService(android.app.AlarmManager::class.java).cancel(ctx.alertWake())
            delay((at-System.currentTimeMillis()).coerceAtLeast(0)+350)
            assertFalse(manager.activeNotifications.any { it.tag == id || it.tag == note.id })
            ctx.refreshAlerts()
            withTimeout(8000) { while (manager.activeNotifications.count { it.tag == id || it.tag == note.id } != 2) delay(100) }
            val noteAlert = manager.activeNotifications.single { it.tag == note.id }.notification
            assertEquals("Tap to read",noteAlert.extras.getCharSequence(android.app.Notification.EXTRA_TEXT).toString())
            assertEquals("reminders.bell.1",manager.activeNotifications.single { it.tag == id }.notification.channelId)
            manager.cancel(id,1)
            dao.storeSettings(listOf(Setting("note.delay","5")))
            val before = System.currentTimeMillis()
            noteAlert.actions[0].actionIntent.send()
            withTimeout(8000) { while (db.notes().get(note.id)?.remind == at) delay(100) }
            val postponed = db.notes().get(note.id)!!.remind!!
            assertTrue(postponed >= before+900000L)
            noteAlert.actions[1].actionIntent.send()
            ctx.refreshAlerts()
            delay(500)
            assertEquals(postponed,db.notes().get(note.id)?.remind)
            assertFalse(manager.activeNotifications.any { it.tag == id || it.tag == note.id })
        } finally {
            dao.trash(task.id,true)
            db.notes().remove(note.id)
            dao.storeSettings(listOf(Setting("note.private","false"),Setting("note.delay","15")))
        }
    }

    @Test fun sameMinuteBurstBeyondFourAndRoomCapDeliverCleanly() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        authorize(ctx)
        val db = ctx.db()
        val dao = db.records()
        val manager = ctx.getSystemService(NotificationManager::class.java)
        val due = System.currentTimeMillis() - 1500L
        val tasks = (1..8).map { Task(title = "انفجار یادآور $it", due_at_utc = due + it * 10L) }
        val note = Note(title = "یادداشت هم‌زمان", remind = due + 100L)
        val reminderIds = mutableListOf<String>()
        try {
            for (t in tasks) {
                dao.save(t, emptyList(), emptyList(), listOf(0))
                reminderIds += dao.reminders(t.id).single().id
            }
            db.notes().save(note)
            ctx.refreshAlerts()
            withTimeout(15000) {
                while (reminderIds.any { id -> manager.activeNotifications.none { it.tag == id } } ||
                    manager.activeNotifications.none { it.tag == note.id }) {
                    delay(150)
                }
            }
            val ledger = AlertLedger.snapshot(ctx)
            for (id in reminderIds) assertTrue((ledger["t:$id"] ?: 0L) < 0L)
            assertTrue((ledger["n:${note.id}"] ?: 0L) < 0L)

            // Verify snooze refreshes created_at so snoozed reminders remain recoverable
            val firstId = reminderIds.first()
            val prevAt = dao.reminders(tasks.first().id).single().reminder_at_utc
            val snoozeAt = System.currentTimeMillis() + 60_000L
            assertEquals(1, dao.snooze(firstId, prevAt, snoozeAt))
            assertTrue(dao.reminders(tasks.first().id).single().created_at >= prevAt)
        } finally {
            for (t in tasks) dao.trash(t.id, true)
            db.notes().remove(note.id)
            for (id in reminderIds) manager.cancel(id, 1)
            manager.cancel(note.id, 2)
        }
    }
}
