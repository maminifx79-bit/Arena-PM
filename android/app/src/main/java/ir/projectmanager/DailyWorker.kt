package ir.projectmanager

import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import kotlinx.coroutines.*
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import androidx.room.withTransaction

/** Maintenance only. User reminders continue to use AlarmManager. */
class DailyWorker : JobService() {
    companion object {
        internal const val JOB_ID = 1003
        fun schedule(ctx: Context) {
            val scheduler = ctx.getSystemService(JobScheduler::class.java)
            val service = ComponentName(ctx,DailyWorker::class.java)
            val interval = TimeUnit.HOURS.toMillis(1)
            val current = scheduler.getPendingJob(JOB_ID)
            if (current?.service == service && current.intervalMillis == interval && current.isPersisted) return
            val job = JobInfo.Builder(JOB_ID,service)
                .setPeriodic(interval,TimeUnit.MINUTES.toMillis(15))
                .setPersisted(true).build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                android.util.Log.w("DailyWorker","Maintenance scheduling deferred until next start")
            }
        }
    }

    private var running: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            val retry = try {
                withContext(Dispatchers.IO) { maintain() }
                false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { true }
            running = null
            jobFinished(params,retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    override fun onDestroy() {
        running?.cancel()
        super.onDestroy()
    }

    private suspend fun maintain() {
        applicationContext.refreshAlerts()
        val db = applicationContext.db()
        val records = db.records()
        val now = ZonedDateTime.now(ZoneId.of(records.setting("timezone") ?: "Asia/Tehran"))
        val today = now.toLocalDate().toString()
        val nowMs = System.currentTimeMillis()
        if (records.setting("cleanup") != today) db.withTransaction {
            records.purgeExpiredTasks(nowMs - Duration.ofDays(30).toMillis())
            records.purgeOrphanHistory()
            records.trimOldHistory(nowMs - Duration.ofDays(90).toMillis())
            records.storeSettings(listOf(Setting("cleanup",today)))
        }
        Backup.pruneAutoBackups(applicationContext, nowMs = nowMs)
        PersianModel.sweepLegacyModels(applicationContext)
        PersianModel.sweepStaleCache(applicationContext)
        db.compactStorage(forceVacuum = false)
        if (now.hour >= (records.setting("digestHour")?.toIntOrNull() ?: 9) && records.setting("digest") != "false" && records.setting("lastDigest") != today && applicationContext.notificationsAllowed()) {
            val count = records.overdue(today)
            if (count > 0) {
                val notifications = applicationContext.getSystemService(NotificationManager::class.java)
                val channel = applicationContext.ensureAlertChannel("late",applicationContext.alertProfile())
                if (notifications.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return
                notifications.notify(1003,NotificationCompat.Builder(applicationContext,channel).setContentTitle("Project Manager")
                    .setContentText(tr("Overdue tasks: $count", "$count کار عقب‌افتاده دارید.").faDigits()).setContentIntent(applicationContext.openReminder()).setAutoCancel(true).setSmallIcon(android.R.drawable.ic_lock_idle_alarm).build())
            }
            records.storeSettings(listOf(Setting("lastDigest",today)))
        }
    }
}
