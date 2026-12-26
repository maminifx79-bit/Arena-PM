package ir.projectmanager

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import androidx.room.withTransaction

fun Context.exactAllowed() = Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
fun Context.notificationsAllowed() = (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
    getSystemService(NotificationManager::class.java).areNotificationsEnabled()

fun Context.openReminder(id: String? = null): PendingIntent {
    val intent = Intent(this,MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        data = Uri.parse("projectmanager://open/${id ?: "today"}")
        putExtra("openTask",id)
    }
    return PendingIntent.getActivity(this,0,intent,PendingIntent.FLAG_IMMUTABLE)
}

private fun Context.action(row: Reminder, verb: String, minutes: Int = 0): PendingIntent {
    val intent = Intent(this,AlarmReceiver::class.java).setAction(verb)
        .setData(Uri.Builder().scheme("projectmanager").authority("action").appendPath(row.reminder_at_utc.toString()).appendPath(minutes.toString()).appendPath(row.id).build())
    return PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_IMMUTABLE)
}

internal fun NotificationManager.channelDeliverable(channelId: String): Boolean {
    val channel = getNotificationChannel(channelId) ?: return true
    if (channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    if (Build.VERSION.SDK_INT >= 28) {
        val groupId = channel.group
        if (groupId != null && getNotificationChannelGroup(groupId)?.isBlocked == true) return false
    }
    return true
}

internal fun NotificationManager.makeNotificationRoom(keepTag: String?, maxActive: Int = 18) {
    val active = runCatching { activeNotifications }.getOrNull() ?: return
    if (active.size < maxActive) return
    val removable = active
        .filter { it.tag != keepTag }
        .sortedBy { it.postTime }
    val need = active.size - (maxActive - 1)
    for (item in removable.take(need)) {
        cancel(item.tag, item.id)
    }
}

internal fun Context.postReminder(task: Task? = null, row: Reminder? = null, location: String = "", snooze: Int = 10, sampleProfile: AlertProfile? = null, silent: Boolean = false): Boolean {
    if (!notificationsAllowed()) return false
    val notifications = getSystemService(NotificationManager::class.java)
    val urgent = task?.priority == "urgent"
    val profile = if (task == null && sampleProfile != null) sampleProfile else alertProfile()
    val channel = ensureAlertChannel(if (urgent) "urgent" else "reminders",profile)
    if (!notifications.channelDeliverable(channel)) return false
    val content = if (task == null) tr("Project Manager test notification", "اعلان آزمایشی Project Manager") else listOf(location,task.due_time?.faDigits().orEmpty()).filter { it.isNotBlank() }.joinToString("  ·  ")
    val builder = NotificationCompat.Builder(this,channel).setOnlyAlertOnce(false).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setCategory(NotificationCompat.CATEGORY_REMINDER).lockScreen(this,channel,profile.publicText)
        .setContentTitle(task?.title ?: tr("Reminders are on", "یادآورها فعال‌اند")).setContentText(content)
        .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(if (task == null) tr("Reminders are on", "یادآورها فعال‌اند") else content.ifBlank { tr("Task reminder", "یادآور کار") }).bigText(task?.title ?: content)).setContentIntent(openReminder(task?.id)).setAutoCancel(true)
    if (silent) builder.setSilent(true)
    if (row != null) {
        builder.addAction(0,tr("Done", "انجام شد"),action(row,"complete"))
            .addAction(0,tr("Snooze $snooze min", "$snooze دقیقه بعد").faDigits(),action(row,"snooze",snooze))
        notifications.makeNotificationRoom(row.id)
    }
    return try { notifications.notify(row?.id ?: "sample",1,builder.build()); true } catch (_: SecurityException) { false }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        // Keep the CPU awake only until the asynchronous Room read and the next
        // alarm have completed. Android releases its broadcast wake lock on return.
        val lock = context.getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"ProjectManager:delivery")
        lock.setReferenceCounted(false)
        lock.acquire(9000L)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.data?.host == "action") {
                    val parts = intent.data?.pathSegments ?: return@launch
                    val at = parts.firstOrNull()?.toLongOrNull() ?: return@launch
                    val minutes = parts.getOrNull(1)?.toIntOrNull() ?: return@launch
                    val id = parts.getOrNull(2) ?: return@launch
                    val db = context.db()
                    // Re-read in the same transaction as the mutation. Old buttons must not
                    // complete an edited, deleted, rescheduled or already snoozed task.
                    db.withTransaction<Unit> {
                        val dao = db.records()
                        val row = dao.activeReminders().find { it.id == id && it.reminder_at_utc == at } ?: return@withTransaction
                        when (intent.action) {
                            "complete" -> dao.setCompleted(row.task_id,true)
                            "snooze" -> if (minutes in 1..1440) dao.snooze(id,at,System.currentTimeMillis()+minutes*60000L)
                            else -> Unit
                        }
                    }
                }
                context.refreshAlerts()
            } finally { if (lock.isHeld) lock.release(); pending.finish() }
        }
    }
}

internal fun Context.createAlertChannels() {
    val high = NotificationManager.IMPORTANCE_HIGH
    getSystemService(NotificationManager::class.java).createNotificationChannels(listOf(
        NotificationChannel("reminders",tr("Reminders", "یادآورها"),high).apply { enableVibration(true) }, NotificationChannel("urgent",tr("Urgent tasks", "کارهای فوری"),high).apply { enableVibration(true) },
        NotificationChannel("notes",tr("Notes", "یادداشت‌ها"),high).apply { enableVibration(true) },NotificationChannel("late",tr("Overdue tasks", "وظایف عقب‌افتاده"),NotificationManager.IMPORTANCE_DEFAULT)
    ))
    val profile = alertProfile()
    alertKinds.keys.forEach { ensureAlertChannel(it,profile) }
}
