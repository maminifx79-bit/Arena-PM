package ir.projectmanager

import android.app.*
import android.content.*
import android.net.Uri
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*

private fun Context.noteAction(row: NoteAlarm,verb: String, minutes: Int = 0): PendingIntent {
    val intent = Intent(this,NoteReceiver::class.java).setAction(verb)
        .setData(Uri.Builder().scheme("projectmanager").authority("note").appendPath(row.id).appendPath(row.remind.toString()).appendPath(minutes.toString()).build())
    return PendingIntent.getBroadcast(this,0,intent,PendingIntent.FLAG_IMMUTABLE)
}

internal fun Context.postNote(note: Note, row: NoteAlarm, minutes: Int, privateText: Boolean, silent: Boolean = false): Boolean {
    if (!notificationsAllowed()) return false
    val manager = getSystemService(NotificationManager::class.java)
    val profile = alertProfile()
    val channel = ensureAlertChannel("notes",profile)
    if (!manager.channelDeliverable(channel)) return false
    val data = Uri.Builder().scheme("projectmanager").authority("note").appendPath(note.id).build()
    val open = Intent(this,MainActivity::class.java).setData(data).putExtra("openNote",note.id)
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val builder = NotificationCompat.Builder(this,channel).setContentTitle(tr("Note reminder", "یادآور یادداشت"))
        .setContentText(if (privateText) tr("Tap to read", "برای خواندن لمس کنید") else note.label())
        .setCategory(NotificationCompat.CATEGORY_REMINDER).setOnlyAlertOnce(false)
        .lockScreen(this,channel,profile.publicText && !privateText).setAutoCancel(true).setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
        .setContentIntent(PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE))
        .addAction(0,tr("Snooze $minutes min", "$minutes دقیقه بعد").faDigits(),noteAction(row,"later",minutes))
        .addAction(0,tr("Dismiss reminder", "پایان یادآوری"),noteAction(row,"dismiss"))
    if (silent) builder.setSilent(true)
    manager.makeNotificationRoom(note.id)
    return try { manager.notify(note.id,2,builder.build()); true } catch (_: SecurityException) { false }
}

class NoteReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context,intent: Intent) {
        val parts = intent.data?.pathSegments ?: return
        val id = parts.firstOrNull() ?: return
        val expected = parts.getOrNull(1)?.toLongOrNull() ?: return
        val minutes = parts.getOrNull(2)?.toIntOrNull() ?: return
        val work = goAsync()
        val lock = ctx.getSystemService(android.os.PowerManager::class.java)
            .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,"ProjectManager:noteAction")
        lock.setReferenceCounted(false)
        lock.acquire(9000L)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val now = System.currentTimeMillis()
                val next = when {
                    intent.action == "later" && minutes in 1..1440 -> now + minutes * 60000L
                    intent.action == "dismiss" -> null
                    else -> return@launch
                }
                ctx.db().notes().postpone(id,expected,next,now)
                ctx.refreshAlerts()
            } finally { if (lock.isHeld) lock.release(); work.finish() }
        }
    }
}
