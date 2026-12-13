package ir.avayekar

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*

private fun Context.noteAction(row: NoteAlarm,verb: String): PendingIntent {
    val intent = Intent(this,NoteReceiver::class.java).setAction(verb)
        .setData(Uri.Builder().scheme("avaye").authority("note").appendPath(row.id).appendPath(row.remind.toString()).build())
    return PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_IMMUTABLE)
}

fun Context.scheduleNotes(rows: List<NoteAlarm>,old: List<NoteAlarm> = emptyList()) {
    val alarms = getSystemService(AlarmManager::class.java)
    val active = rows.toSet()
    for (row in old) if (row !in active) {
        alarms.cancel(noteAction(row,"ring"))
        getSystemService(NotificationManager::class.java).cancel(row.id,2)
    }
    val unchanged = old.toHashSet()
    for (row in rows) if (row !in unchanged && row.remind > System.currentTimeMillis()) {
        val pending = noteAction(row,"ring")
        try {
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,row.remind,pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,row.remind,pending)
        } catch (_: SecurityException) { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,row.remind,pending) }
    }
}

class NoteReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context,intent: Intent) {
        val parts = intent.data?.pathSegments ?: return
        val id = parts.firstOrNull() ?: return
        val expected = parts.getOrNull(1)?.toLongOrNull() ?: return
        val work = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = ctx.db()
                val note = db.notes().get(id)?.takeIf { it.remind == expected } ?: return@launch
                val delay = db.records().setting("note.delay")?.toIntOrNull()?.coerceIn(1,1440) ?: 15
                val manager = ctx.getSystemService(NotificationManager::class.java)
                val now = System.currentTimeMillis()
                val row = NoteAlarm(id,expected)
                if (intent.action == "later" || intent.action == "dismiss") {
                    val next = if (intent.action == "later") now + delay * 60000L else null
                    if (db.notes().postpone(id,expected,next,now) == 1) {
                        manager.cancel(id,2)
                        if (next != null) ctx.scheduleNotes(listOf(NoteAlarm(id,next)))
                    }
                    return@launch
                }
                if (!ctx.notificationsAllowed() || expected > now) return@launch
                manager.createNotificationChannel(NotificationChannel("notes","یادداشت‌ها",NotificationManager.IMPORTANCE_HIGH))
                val open = Intent(ctx,MainActivity::class.java).setData(intent.data).putExtra("openNote",id)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                val notification = NotificationCompat.Builder(ctx,"notes").setContentTitle("یادآور یادداشت")
                    .setContentText(if (db.records().setting("note.private") == "true") "برای خواندن لمس کنید" else note.label())
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentIntent(PendingIntent.getActivity(ctx,0,open,PendingIntent.FLAG_IMMUTABLE))
                    .addAction(0,"$delay دقیقه بعد".faDigits(),ctx.noteAction(row,"later"))
                    .addAction(0,"پایان یادآوری",ctx.noteAction(row,"dismiss")).build()
                try { manager.notify(id,2,notification) } catch (_: SecurityException) { /* permission revoked */ }
            } finally { work.finish() }
        }
    }
}
