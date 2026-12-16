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

            // Reopen completed task
            val reopen = LocalCommand.parse("کار قبض برق رو باز کن",today)!!
            val completedTask = dao.task(chosen.id)!!
            assertTrue(reopen.matches(dao.tasksIncludingTrash().first()).any { it.id == chosen.id })
            db.confirmCommand(reopen, completedTask)
            assertFalse(dao.task(chosen.id)!!.is_completed)

            // Project create / rename / archive / unarchive / delete
            db.confirmProjectCommand(LocalCommand.parse("یه پروژه جدید به نام مالی بساز",today)!!)
            val createdProj = dao.projects().first().first { it.name == "مالی" }
            val sec = dao.saveSection(Section(project_id = createdProj.id, name = "حسابرسی"))

            // Compound edit: move to project + section, rename, change description, priority, and date
            val reopened = dao.task(chosen.id)!!
            val compound = LocalCommand.parse("کار قبض برق رو ببر به پروژه مالی سکشن حسابرسی و اسمش رو عوض کن به قبض آب و اولویتش رو فوری کن",today)!!
            db.confirmCommand(compound, reopened)
            val movedTask = dao.task(chosen.id)!!
            assertEquals(createdProj.id, movedTask.project_id)
            assertEquals(sec.id, movedTask.section_id)
            assertEquals("قبض آب", movedTask.title)
            assertEquals("urgent", movedTask.priority)

            // Copy task to Inbox with preserved labels & reminders
            val copyCmd = LocalCommand.parse("از کار قبض آب کپی بگیر توی ورودی",today)!!
            db.confirmCommand(copyCmd, movedTask)
            val allAfterCopy = dao.tasksIncludingTrash().first()
            assertEquals(3, allAfterCopy.size)
            val copied = allAfterCopy.first { it.id != movedTask.id && it.title == "قبض آب" }
            assertNull(copied.project_id)
            assertEquals(listOf("قبض"), dao.labels(copied.id))

            // Rename, archive, unarchive, and delete project keeping tasks in Inbox
            db.confirmProjectCommand(LocalCommand.parse("اسم پروژه مالی رو عوض کن به حسابداری",today)!!, createdProj)
            val renamedProj = dao.project(createdProj.id)!!
            assertEquals("حسابداری", renamedProj.name)
            db.confirmProjectCommand(LocalCommand.parse("پروژه حسابداری رو بایگانی کن",today)!!, renamedProj)
            val archivedProj = dao.project(createdProj.id)!!
            assertTrue(archivedProj.is_archived)
            db.confirmProjectCommand(LocalCommand.parse("پروژه حسابداری رو از بایگانی دربیار",today)!!, archivedProj)
            val unarchivedProj = dao.project(createdProj.id)!!
            assertFalse(unarchivedProj.is_archived)
            db.confirmProjectCommand(LocalCommand.parse("پروژه حسابداری رو حذف کن",today)!!, unarchivedProj, keepTasksOnDelete = true)
            assertNull(dao.project(createdProj.id))
            assertNull(dao.task(chosen.id)!!.project_id)
        } finally { db.close() }
    }
}
