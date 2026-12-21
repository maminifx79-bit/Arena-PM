package ir.projectmanager

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.room.withTransaction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val queueLock = Mutex()
internal fun Context.alertWake(): PendingIntent = PendingIntent.getBroadcast(this,0,
    Intent(this,AlarmReceiver::class.java).setAction("ir.projectmanager.DUE").addFlags(Intent.FLAG_RECEIVER_FOREGROUND),PendingIntent.FLAG_IMMUTABLE)

private fun Context.armNext(at: Long?) {
    val alarms = getSystemService(AlarmManager::class.java)
    val wake = alertWake()
    if (at == null) return alarms.cancel(wake)
    val now = System.currentTimeMillis()
    val triggerAt = maxOf(at, now + 500L)
    val delta = triggerAt - now
    try {
        if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()) {
            // Use AlarmClock for reminders 6m..7d away so Deep Doze and OEM battery sleep
            // (Xiaomi/Samsung/Huawei/etc.) always wake on time; within 6m use setExactAndAllowWhileIdle
            // so short alarms never block Android's deep-idle transitions.
            if (delta in (6L * 60_000L)..(7L * 24L * 3600_000L)) {
                alarms.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, openReminder()), wake)
            } else {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, wake)
            }
            return
        }
    } catch (_: SecurityException) { /* exact access changed between check and set */ }
    alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, wake)
}

/** Serialized across boot, foreground, Room observers and notification buttons. The private
 * ledger contains just IDs and times (positive = pending, negative = already posted).
 * Persist before the receiver finishes, so process death doesn't replay dismissed alerts. */
internal suspend fun Context.refreshAlerts() = queueLock.withLock {
    val store = db()
    val dao = store.records()
    val (tasks,notes) = store.withTransaction { dao.activeReminders() to store.notes().activeReminders() }
    val ledger = getSharedPreferences("alarm-queue",Context.MODE_PRIVATE)
    val previous = ledger.all.mapValues { it.value as Long }
    val byTask = tasks.associateBy { "t:${it.id}" }
    val byNote = notes.associateBy { "n:${it.id}" }
    val tickets = byTask.map { (key,row) -> Ticket(key,row.reminder_at_utc,"task:${row.task_id}",row.created_at) } +
        byNote.map { (key,row) -> Ticket(key,row.remind,key) }
    val current = tickets.associate { it.key to it.at }
    val manager = getSystemService(NotificationManager::class.java)
    var now = System.currentTimeMillis()
    var plan = AlarmPlan.build(now,tickets,previous)
    val nextGap = plan.next?.let { it - now }
    if (plan.due.isEmpty() && nextGap != null && nextGap in 1L..1500L) {
        kotlinx.coroutines.delay((nextGap + 25L).coerceAtMost(1550L))
        now = System.currentTimeMillis()
        plan = AlarmPlan.build(now,tickets,previous)
    }
    val state = plan.armed.toMutableMap()
    for ((key,stamp) in previous) if (stamp < 0) {
        if (current[key] == -stamp) state[key] = stamp
        else manager.cancel(key.substring(2),if (key.startsWith("t:")) 1 else 2)
    }
    var next = plan.next
    if (plan.due.isNotEmpty() && notificationsAllowed()) {
        val minutes = dao.setting("snooze")?.toIntOrNull()?.coerceIn(1,1440) ?: 10
        val noteMinutes = dao.setting("note.delay")?.toIntOrNull()?.coerceIn(1,1440) ?: 15
        val hidden = dao.setting("note.private") == "true"
        var sent = 0
        for (ticket in plan.due) {
            // Avoid Android's per-package notification burst limit.
            if (sent == 4) {
                next = minOf(next ?: Long.MAX_VALUE,now + 2500)
                break
            }
            val row = byTask[ticket.key]
            val posted = if (row != null) {
                val task = dao.task(row.task_id)?.takeIf { !it.is_completed && it.deleted_at == null } ?: continue
                val project = task.project_id?.let { dao.project(it)?.displayName }
                val section = task.section_id?.let { dao.section(it)?.name }
                postReminder(task,row,listOfNotNull(project,section).joinToString(" / "),minutes)
            } else {
                val alarm = byNote.getValue(ticket.key)
                val note = store.notes().get(alarm.id)?.takeIf { it.remind == alarm.remind } ?: continue
                postNote(note,alarm,noteMinutes,hidden)
            }
            if (posted) {
                sent++
                state[ticket.key] = -ticket.at
            }
        }
    }
    // Keep unsent reminders pending while permission/a channel is blocked.
    // A resume/settings change retries immediately, otherwise use a bounded
    // backoff rather than silently waiting for the next unrelated reminder.
    if (plan.due.any { state[it.key] == it.at }) next = minOf(next ?: Long.MAX_VALUE,now + 15*60_000L)
    if (state != previous) {
        val edit = ledger.edit().clear()
        state.forEach { (key,stamp) -> edit.putLong(key,stamp) }
        edit.commit()
    }
    armNext(next)
}
