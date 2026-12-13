package ir.avayekar

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import androidx.room.withTransaction

class DailyWorker(ctx: Context, params: WorkerParameters): CoroutineWorker(ctx,params) {
    companion object {
        fun schedule(ctx: Context) {
            // Hourly checks adapt to clock and zone changes without waking the device with exact alarms.
            val work = PeriodicWorkRequestBuilder<DailyWorker>(1,TimeUnit.HOURS)
                // Do not compete with first-run DB creation, migration or a backup import.
                .setInitialDelay(10,TimeUnit.MINUTES).build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("daily-maintenance",ExistingPeriodicWorkPolicy.KEEP,work)
        }
    }
    override suspend fun doWork(): Result {
        val db = applicationContext.db()
        val records = db.records()
        val now = ZonedDateTime.now(ZoneId.of(records.setting("timezone") ?: "Asia/Tehran"))
        val today = now.toLocalDate().toString()
        if (records.setting("cleanup") != today) db.withTransaction {
            records.purgeExpiredTasks(System.currentTimeMillis() - Duration.ofDays(30).toMillis())
            records.purgeOrphanHistory()
            records.storeSettings(listOf(Setting("cleanup",today)))
        }
        if (now.hour >= (records.setting("digestHour")?.toIntOrNull() ?: 9) && records.setting("digest") != "false" && records.setting("lastDigest") != today && applicationContext.notificationsAllowed()) {
            val count = records.overdue(today)
            if (count > 0) {
                val notifications = applicationContext.getSystemService(NotificationManager::class.java)
                notifications.createNotificationChannel(NotificationChannel("late","وظایف عقب‌افتاده",NotificationManager.IMPORTANCE_DEFAULT))
                notifications.notify(1003,NotificationCompat.Builder(applicationContext,"late").setContentTitle("آوای کار")
                    .setContentText("$count کار عقب‌افتاده دارید.".faDigits()).setContentIntent(applicationContext.openReminder()).setAutoCancel(true).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).build())
            }
            records.storeSettings(listOf(Setting("lastDigest",today)))
        }
        return Result.success()
    }
}
