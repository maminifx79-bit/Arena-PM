package ir.projectmanager

import android.app.job.JobScheduler
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.time.Duration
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

    @Test fun pruneAutoBackupsAndTrimHistoryAndCompactStorage() {
        runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val folder = File(ctx.filesDir, "backups").apply { mkdirs() }
        val now = 2_000_000_000_000L
        val old = File(folder, "auto_${now - Duration.ofDays(20).toMillis()}.pmbackup")
        val f1 = File(folder, "auto_${now - 3000L}.pmbackup")
        val f2 = File(folder, "auto_${now - 2000L}.pmbackup")
        val f3 = File(folder, "auto_${now - 1000L}.pmbackup")
        val tmp = File(folder, "restore.tmp")
        val dbName = "compact-test-${System.nanoTime()}.db"
        val db = Room.databaseBuilder(ctx, Store::class.java, dbName).build()
        try {
            listOf(old, f1, f2, f3, tmp).forEach { it.writeBytes(ByteArray(256)) }
            val freed = Backup.pruneAutoBackups(ctx, keepLatest = 2, nowMs = now)
            assertTrue(freed >= 768L)
            assertFalse(old.exists())
            assertFalse(f1.exists())
            assertFalse(tmp.exists())
            assertTrue(f2.exists())
            assertTrue(f3.exists())

            val dao = db.records()
            val t = Task(id = "hist_t", title = "تست تاریخچه")
            dao.save(t, emptyList(), emptyList(), emptyList())
            val rawDb = db.openHelper.writableDatabase
            rawDb.execSQL(
                "INSERT INTO task_history (id, task_id, action, old_value, new_value, created_at) VALUES (?, ?, 'edit', NULL, NULL, ?)",
                arrayOf("h_old", "hist_t", 1_000L),
            )
            // Insert > 500 newer rows so h_old falls outside the recent 500 window.
            repeat(505) { idx ->
                rawDb.execSQL(
                    "INSERT INTO task_history (id, task_id, action, old_value, new_value, created_at) VALUES (?, ?, 'edit', NULL, NULL, ?)",
                    arrayOf("h_$idx", "hist_t", now - idx),
                )
            }
            dao.trimOldHistory(now - Duration.ofDays(90).toMillis())
            val remainingOld = rawDb
                .query("SELECT COUNT(*) FROM task_history WHERE id='h_old'")
                .use { c -> if (c.moveToFirst()) c.getInt(0) else -1 }
            assertEquals(0, remainingOld)

            // Compaction runs cleanly outside transactions.
            db.compactStorage(forceVacuum = true)
        } finally {
            db.close()
            ctx.deleteDatabase(dbName)
            listOf(old, f1, f2, f3, tmp).forEach { it.delete() }
        }
        }
    }
}
