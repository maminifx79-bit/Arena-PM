package ir.avayekar

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class StoreTest {
    @Test fun duplicateCompletionCreatesOneNextOccurrence() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Store::class.java).build()
        try {
            val dao = db.records()
            val task = Task(title = "تماس", recurrence_rule = "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU",
                series_id = newId(), due_date = "2026-12-15", occurrence_date = "2026-12-15")
            dao.save(task, emptyList(), emptyList())
            repeat(2) { dao.setCompleted(task.id,true) }
            dao.setCompleted(task.id,false)
            dao.setCompleted(task.id,true)
            val next = dao.tasksIncludingTrash().first().single { !it.is_completed }
            assertEquals("2026-12-29", next.due_date)
        } finally { db.close() }
    }

    @Test fun transferAndRestore() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Store::class.java).build()
        try {
            val dao = db.records()
            val a = Project(name = "SUNFALL", is_default = true)
            val b = Project(name = "شخصی", is_default = true)
            dao.saveProject(a, emptyList())
            dao.saveProject(b, emptyList())
            assertFalse(dao.project(a.id)!!.is_default)
            val task = Task(title = "خرید", project_id = a.id)
            dao.save(task, listOf(Subtask(task_id = task.id, title = "نان", position = 0)), listOf("يك", "یک"))
            assertEquals(listOf("یک"), dao.labels(task.id))
            assertEquals(1, dao.steps(task.id).size)
            assertTrue(runCatching { dao.removeProject(a.id, a.id) }.isFailure)
            assertNotNull(dao.project(a.id))
            dao.removeProject(a.id, b.id)
            assertEquals(b.id, dao.task(task.id)?.project_id)
            dao.setCompleted(task.id, true)
            assertEquals("COMPLETED", dao.task(task.id)?.status)
            dao.removeProject(b.id, null)
            assertNotNull(dao.task(task.id)?.deleted_at)
            dao.trash(task.id, false)
            assertNull(dao.task(task.id)?.deleted_at)
            assertNull(dao.task(task.id)?.project_id)
        } finally {
            db.close()
        }
    }
}
