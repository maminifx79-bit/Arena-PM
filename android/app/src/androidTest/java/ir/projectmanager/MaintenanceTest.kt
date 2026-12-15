package ir.projectmanager

import android.app.job.JobScheduler
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

    @Test fun emptyTrashAndSingleDeletePurgeOnlyTrashedRecords() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val trashedProject = Project(id = "p_old", name = "قدیمی")
            val liveProject = Project(id = "p_live", name = "زنده")
            dao.saveProject(trashedProject, emptyList())
            dao.saveProject(liveProject, emptyList())

            val t1 = Task(id = "t1", title = "حذف اول", project_id = "p_old", due_date = "2026-12-13", due_time = "10:00", due_at_utc = 123L)
            val t2 = Task(id = "t2", title = "حذف دوم")
            val t3 = Task(id = "t3", title = "زنده", project_id = "p_live")
            dao.save(t1, listOf(Subtask(task_id = "t1", title = "گام", position = 0)), listOf("تگ"), listOf(0))
            dao.save(t2, emptyList(), emptyList(), emptyList())
            dao.save(t3, emptyList(), emptyList(), emptyList())
            dao.removeProject("p_old", null)
            dao.trash("t2", true)

            assertEquals(1, dao.deleteFromTrash("t2"))
            assertNull(dao.task("t2"))
            assertNotNull(dao.task("t1"))

            assertEquals(1, dao.emptyTrash())
            assertNull(dao.task("t1"))
            assertTrue(dao.steps("t1").isEmpty())
            assertTrue(dao.reminders("t1").isEmpty())
            assertEquals(listOf("t3"), dao.tasksIncludingTrash().first().map { it.id })
            assertEquals(listOf("p_live"), dao.projects().first().map { it.id })
        } finally { db.close() }
    }
}
