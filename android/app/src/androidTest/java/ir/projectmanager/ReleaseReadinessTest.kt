package ir.projectmanager

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ReleaseReadinessTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun testStores(check: suspend (Store,Store) -> Unit) = runBlocking {
        val a = Room.inMemoryDatabaseBuilder(context,Store::class.java).build()
        val b = Room.inMemoryDatabaseBuilder(context,Store::class.java).build()
        try { check(a,b) } finally { a.close(); b.close() }
    }
    private suspend fun merge(source: Store, target: Store, replace: Boolean = false) {
        val bytes = ByteArrayOutputStream().also { Backup.export(source,it) }.toByteArray()
        Backup.restore(context,target,Backup.read(bytes.inputStream()),replace)
    }

    @Test fun sameLabelFromIndependentDevicesKeepsBothLinks() = testStores { a,b ->
        val local = Task(title="Local")
        val imported = Task(title="Imported")
        a.records().save(imported,emptyList(),listOf("urgent"))
        b.records().save(local,emptyList(),listOf("urgent"))
        repeat(2) { merge(a,b) }
        for (row in listOf(local,imported)) assertEquals(listOf("urgent"),b.records().labels(row.id))
    }

    @Test fun olderBackupCannotResurrectRemovedReminders() = testStores { source,dest ->
        val dao = dest.records()
        val old = Task(title="Before",due_at_utc=2_000_000_000_000L)
        source.records().save(old,emptyList(),emptyList(),listOf(-15,0))
        merge(source,dest)
        dao.save(old.copy(title="After"),emptyList(),emptyList(),emptyList())
        merge(source,dest)
        assertEquals("After",dao.task(old.id)?.title)
        assertEquals("Replayed old alerts",0,dao.activeReminders().size)
    }

    @Test fun newerTaskScheduleReplacesOldOffsetsWithoutRewindingSnooze() = testStores { source,dest ->
        val task = Task(title="Original",due_at_utc=2_000_000_000_000L)
        source.records().save(task,emptyList(),emptyList(),listOf(-15,0))
        merge(source,dest)
        val dao = dest.records()
        val due = dao.reminders(task.id).single { it.offset_minutes == 0 }
        val later = due.reminder_at_utc + 900000L
        assertEquals(1,dao.snooze(due.id,due.reminder_at_utc,later))
        val previous = dao.task(task.id)!!.updated_at
        source.records().save(task.copy(title="Edited"),emptyList(),emptyList(),listOf(-30,0))
        source.openHelper.writableDatabase.execSQL("UPDATE tasks SET updated_at=? WHERE id=?",arrayOf(previous+1000L,task.id))
        merge(source,dest)
        assertEquals("Edited",dao.task(task.id)?.title)
        assertEquals(listOf(-30,0),dao.reminders(task.id).mapNotNull { it.offset_minutes }.sorted())
        assertEquals(later,dao.reminders(task.id).single { it.id == due.id }.reminder_at_utc)
    }

    @Test fun noteAutosaveCannotUndoConcurrentPinOrNotebookRemoval() = testStores { db,_ ->
        val dao = db.notes()
        val book = Notebook(name="Drafts")
        dao.saveBook(book)
        val note = Note(body="a",book=book.id)
        dao.save(note)
        dao.save(note.copy(pinned=true))
        val saved = dao.saveDraft(note,note.copy(body="b"))
        assertTrue("Silent pin overwrite",saved.pinned)
        dao.removeBook(book.id)
        val edited = dao.saveDraft(saved,saved.copy(body="c"))
        assertNull(edited.book)
        assertEquals("c",dao.get(note.id)?.body)
    }

    @Test fun fullBatchRollbackAndLargeMultilingualRoundTrip() = testStores { db,dest ->
        val dao = db.records()
        val zone = ZoneId.of("Europe/London")
        val start = LocalDate.of(2031,3,15)
        val words = "متن یادداشت • Project Manager 🎤\n".repeat(3000)
        val note = Note(body=words,remind=2_000_000_000_000L)
        db.notes().save(note)
        repeat(12) { batch ->
            val rows = List(30) { i -> Suggestion("Task $batch — کار $i",null,start.plusDays(i.toLong()),
                time=LocalTime.of(12,i),reminder=0,newProject="Project ${i%6}",namedProject=true,
                extraReminders=listOf(-15,-60),tags=listOf("QA","گروه")) }
            if (batch == 0) {
                val duplicate = rows.dropLast(1) + rows.first()
                assertTrue(runCatching { db.saveSuggestions(duplicate,zone,true,newId(),true) }.isFailure)
                assertTrue(dao.projects().first().isEmpty())
                assertTrue(dao.tasksIncludingTrash().first().isEmpty())
            }
            db.saveSuggestions(rows,zone,true,newId(),true)
        }
        val first = dao.tasksIncludingTrash().first().first()
        val alarm = dao.reminders(first.id).first()
        val snoozed = alarm.reminder_at_utc+900000L
        assertEquals(1,dao.snooze(alarm.id,alarm.reminder_at_utc,snoozed))
        dao.configure("dark","Europe/London",true,"QA")
        dao.configure("light","Asia/Tehran",true,"QA")
        assertEquals(snoozed,dao.reminders(first.id).single { it.id==alarm.id }.reminder_at_utc)
        merge(db,dest,true)
        merge(db,dest)
        val restored = dest.records()
        assertEquals(6,restored.projects().first().size)
        assertEquals(360,restored.tasksIncludingTrash().first().size)
        assertEquals(1080,restored.activeReminders().size)
        assertEquals(dao.activeReminders().toSet(),restored.activeReminders().toSet())
        assertEquals(dao.tasksIncludingTrash().first().toSet(),restored.tasksIncludingTrash().first().toSet())
        assertEquals(note,dest.notes().get(note.id))
        assertEquals(setOf("qa","گروه"),restored.labels(first.id).toSet())
    }
}
