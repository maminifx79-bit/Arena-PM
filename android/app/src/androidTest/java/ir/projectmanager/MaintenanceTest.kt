package ir.projectmanager

import android.app.job.JobScheduler
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test

class MaintenanceTest {
    @Test fun repeatedStartRegistersOnePersistentHourlyJob() {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        repeat(3) { DailyWorker.schedule(ctx) }
        val job = ctx.getSystemService(JobScheduler::class.java).allPendingJobs.single { it.id == DailyWorker.JOB_ID }
        assertEquals(DailyWorker::class.java.name,job.service.className)
        assertTrue(job.isPersisted && job.isPeriodic)
        assertEquals(3600000L,job.intervalMillis)
    }
}
