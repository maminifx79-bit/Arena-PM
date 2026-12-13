package ir.avayekar

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private fun Context.intentFor(row: Reminder): PendingIntent {
    val intent = Intent(this, AlarmReceiver::class.java).setData(Uri.parse("avaye://reminder/${row.id}"))
    return PendingIntent.getBroadcast(this,row.id.hashCode(),intent,PendingIntent.FLAG_IMMUTABLE)
}

fun Context.exactAllowed() = Build.VERSION.SDK_INT < 31 || getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
fun Context.notificationsAllowed() = (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
    getSystemService(NotificationManager::class.java).areNotificationsEnabled()

fun Context.reschedule(rows: List<Reminder>, old: List<Reminder> = emptyList()) {
    val alarms = getSystemService(AlarmManager::class.java)
    val ids = rows.map { it.id }.toSet()
    old.filter { it.id !in ids }.forEach { alarms.cancel(intentFor(it)); getSystemService(NotificationManager::class.java).cancel(it.id,1) }
    val unchanged = old.toHashSet()
    rows.filter { it !in unchanged && it.reminder_at_utc > System.currentTimeMillis() }.forEach {
        val pending = intentFor(it)
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,it.reminder_at_utc,pending)
            } else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,it.reminder_at_utc,pending)
        } catch (_: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,it.reminder_at_utc,pending)
        }
    }
}

fun Context.openReminder(id: String? = null): PendingIntent {
    val intent = Intent(this,MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        data = Uri.parse("avaye://open/${id ?: "today"}")
        putExtra("openTask",id)
    }
    return PendingIntent.getActivity(this,0,intent,PendingIntent.FLAG_IMMUTABLE)
}

private fun Context.action(row: Reminder, verb: String): PendingIntent {
    val intent = Intent(this,AlarmReceiver::class.java).setAction(verb)
        .setData(Uri.parse("avaye://action/${row.reminder_at_utc}/${row.id}"))
    return PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_IMMUTABLE)
}

fun Context.postReminder(task: Task? = null, row: Reminder? = null, location: String = "", snooze: Int = 10): Boolean {
    if (!notificationsAllowed()) return false
    val notifications = getSystemService(NotificationManager::class.java)
    val urgent = task?.priority == "urgent"
    val channel = if (urgent) "urgent" else "reminders"
    notifications.createNotificationChannel(NotificationChannel(channel,if (urgent) "کارهای فوری" else "یادآورها",NotificationManager.IMPORTANCE_HIGH))
    if (notifications.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return false
    val content = if (task == null) "اعلان آزمایشی آوای کار" else listOf(location,task.due_time?.faDigits().orEmpty()).filter { it.isNotBlank() }.joinToString("  ·  ")
    val builder = NotificationCompat.Builder(this,channel).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setCategory(NotificationCompat.CATEGORY_REMINDER).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setContentTitle(task?.title ?: "یادآورها فعال‌اند").setContentText(content)
        .setStyle(NotificationCompat.BigTextStyle().setBigContentTitle(if (task == null) "یادآورها فعال‌اند" else content.ifBlank { "یادآور کار" }).bigText(task?.title ?: content)).setContentIntent(openReminder(task?.id)).setAutoCancel(true)
    if (row != null) builder.addAction(0,"انجام شد",action(row,"complete"))
        .addAction(0,"$snooze دقیقه بعد".faDigits(),action(row,"snooze"))
    return try { notifications.notify(row?.id ?: "sample",1,builder.build()); true } catch (_: SecurityException) { false }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = context.db().records()
                val reminders = dao.alarms().first()
                val id = intent.data?.lastPathSegment
                if (id == null) { context.reschedule(reminders); context.scheduleNotes(context.db().notes().alarms().first()); return@launch }
                val row = reminders.find { it.id == id } ?: return@launch
                val task = dao.task(row.task_id) ?: return@launch
                val snooze = dao.setting("snooze")?.toIntOrNull()?.coerceIn(1,1440) ?: 10
                val now = System.currentTimeMillis()
                if (intent.data?.host == "action") {
                    if (intent.data?.pathSegments?.firstOrNull()?.toLongOrNull() != row.reminder_at_utc) return@launch
                    when (intent.action) {
                        "complete" -> dao.setCompleted(task.id,true)
                        "snooze" -> {
                            val next = now + snooze * 60000L
                            if (dao.snooze(id,row.reminder_at_utc,next) == 1) context.reschedule(listOf(row.copy(reminder_at_utc = next)))
                        }
                    }
                    context.getSystemService(NotificationManager::class.java).cancel(id,1)
                } else if (row.reminder_at_utc > now) context.reschedule(listOf(row))
                else {
                    val project = task.project_id?.let { dao.project(it)?.name }
                    val section = task.section_id?.let { dao.section(it)?.name }
                    context.postReminder(task,row,listOfNotNull(project,section).joinToString(" / "),snooze)
                }
            } finally { pending.finish() }
        }
    }
}
