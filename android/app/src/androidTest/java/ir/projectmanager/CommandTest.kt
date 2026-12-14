package ir.projectmanager

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CommandTest {
    @Test fun commandsRequireFreshSelectedTaskAndPreserveMetadata() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val today = LocalDate.of(2026,12,13)
            repeat(2) { dao.save(Task(title="پرداخت قبض برق",due_date=today.toString(),due_time="11:00",timezone="UTC",due_at_utc=123L),emptyList(),listOf("قبض"),listOf(-30)) }
            val move = LocalCommand.parse("مهلت قبض برق رو بنداز پنجشنبه",today)!!
            val targets = move.matches(dao.tasksIncludingTrash().first())
            assertEquals(2,targets.size)
            val chosen = targets.first()
            db.confirmCommand(move,chosen)
            val changed = dao.task(chosen.id)!!
            assertEquals("2026-12-17",changed.due_date)
            assertEquals(changed.due_at_utc!! - 1800000L,dao.reminders(chosen.id).single().reminder_at_utc)
            assertEquals(listOf("قبض"),dao.labels(chosen.id))
            val done = LocalCommand.parse("کار قبض برق رو انجام شده بزن",today)!!
            assertTrue(runCatching { db.confirmCommand(done,chosen) }.isFailure)
            db.confirmCommand(done,changed)
            assertTrue(dao.task(chosen.id)!!.is_completed)
            assertEquals(targets.last(),dao.task(targets.last().id))
            assertEquals(2,dao.tasksIncludingTrash().first().size)
        } finally { db.close() }
    }
}
