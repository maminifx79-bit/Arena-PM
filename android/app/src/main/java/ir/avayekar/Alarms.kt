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
fun Context.notificationsAllowed() = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

fun Context.reschedule(rows: List<Reminder>, old: List<Reminder> = emptyList()) {
    val alarms = getSystemService(AlarmManager::class.java)
    val ids = rows.map { it.id }.toSet()
    old.filter { it.id !in ids }.forEach { alarms.cancel(intentFor(it)) }
    rows.filter { it.reminder_at_utc > System.currentTimeMillis() }.forEach {
        val pending = intentFor(it)
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,it.reminder_at_utc,pending)
            } else alarms.setWindow(AlarmManager.RTC_WAKEUP,it.reminder_at_utc,600000,pending)
        } catch (_: SecurityException) {
            alarms.setWindow(AlarmManager.RTC_WAKEUP,it.reminder_at_utc,600000,pending)
        }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = context.db().records()
                val reminders = dao.alarms().first()
                val id = intent.data?.lastPathSegment
                if (id == null) { context.reschedule(reminders); return@launch }
                val row = reminders.find { it.id == id } ?: return@launch
                val task = dao.task(row.task_id) ?: return@launch
                if (!context.notificationsAllowed()) return@launch
                val notifications = context.getSystemService(NotificationManager::class.java)
                notifications.createNotificationChannel(NotificationChannel("reminders", "یادآورها", NotificationManager.IMPORTANCE_HIGH))
                val open = PendingIntent.getActivity(context,0,Intent(context,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
                notifications.notify(id.hashCode(),NotificationCompat.Builder(context,"reminders")
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("یادآور آوای کار")
                    .setContentText(task.title).setContentIntent(open).setAutoCancel(true).build())
            } finally { pending.finish() }
        }
    }
}
