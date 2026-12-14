package ir.projectmanager

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EditingRegressionTest {
    private fun databaseTest(check: suspend (Store) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try { check(db) } finally { db.close() }
    }

    @Test fun titleEditDoesNotRewindSnoozeButMovingDeadlineDoes() = databaseTest { db ->
        val dao = db.records()
        val due = System.currentTimeMillis() + 3600000L
        val original = Task(title = "گزارش",due_at_utc = due)
        dao.save(original,emptyList(),emptyList(),listOf(-30,0))
        val first = dao.reminders(original.id).single { it.offset_minutes == -30 }
        val next = due-900000L
        assertEquals(1,dao.snooze(first.id,first.reminder_at_utc,next))
        val edited = original.copy(title = "ارسال گزارش")
        dao.save(edited,emptyList(),emptyList(),listOf(0,-30))
        assertEquals(next,dao.reminders(original.id).single { it.id == first.id }.reminder_at_utc)
        dao.save(edited.copy(due_at_utc = due+3600000),emptyList(),emptyList(),listOf(-30,0))
        assertEquals(listOf(due+1800000,due+3600000),dao.reminders(original.id).map { it.reminder_at_utc }.sorted())
        assertEquals(0,dao.snooze(first.id,next,next+300000))
    }

    @Test fun notificationActionsWinOverStaleEditorUnlessExplicitlyChanged() = databaseTest { db ->
        val dao = db.notes()
        val old = Note(title = "جلسه",remind = 1000L)
        dao.save(old)
        assertEquals(1,dao.postpone(old.id,1000L,2000L,100L))
        val saved = dao.saveDraft(old,old.copy(body = "متن"))
        assertEquals(2000L,saved.remind)
        assertEquals(1,dao.postpone(old.id,2000L,null,200L))
        assertNull(dao.saveDraft(saved,saved.copy(pinned = true)).remind)
        assertEquals(4000L,dao.saveDraft(saved,saved.copy(remind = 4000L)).remind)
        dao.remove(old.id)
        assertTrue(runCatching { dao.saveDraft(saved,saved) }.isFailure)
        assertNull(dao.get(old.id))
    }

    @Test fun staleEditorCannotOverwriteNewerText() = databaseTest { db ->
        val old = Note(body = "اول")
        val dao = db.notes()
        dao.save(old)
        val newer = dao.saveDraft(old,old.copy(body = "دوم"))
        assertTrue(runCatching { dao.saveDraft(old,old.copy(body = "سوم")) }.isFailure)
        assertTrue(runCatching { dao.removeDraft(old) }.exceptionOrNull() is StaleNote)
        val copy = dao.recoverCopy(old.copy(body="سوم",remind=1234L))
        assertEquals("سوم",dao.get(copy.id)?.body)
        assertNull(copy.remind)
        assertEquals(newer,dao.get(old.id))
    }

    @Test fun openEditorCannotReopenCompletedTaskOrResurrectTrash() = databaseTest { db ->
        val dao = db.records()
        val t = Task(title="قرار")
        dao.save(t,emptyList(),emptyList())
        val before = requireNotNull(dao.task(t.id))
        suspend fun commit(item: Task?) = dao.commitEditor(before,item,emptyList(),emptyList(),emptyList())
        dao.setCompleted(t.id,true)
        assertTrue(runCatching { commit(before.copy(title="قرار تازه")) }.exceptionOrNull() is StaleTask)
        assertTrue(runCatching { commit(null) }.exceptionOrNull() is StaleTask)
        assertTrue(dao.task(t.id)!!.is_completed)
        dao.trash(t.id,true)
        assertTrue(runCatching { commit(before) }.exceptionOrNull() is StaleTask)
        assertNotNull(dao.task(t.id)?.deleted_at)
    }

    @Test fun fullNoteKeepsFinalSpeechSegmentInSameNotebook() = databaseTest { db ->
        val dao = db.notes()
        val book = Notebook(name = "پژوهش")
        dao.saveBook(book)
        val full = Note(book = book.id,title = "گفتگو",body = "ب".repeat(NoteText.LIMIT),remind = 1000L,pinned = true)
        dao.save(full)
        val words = "ادامهٔ صحبت 🎤 و چند کلمهٔ دیگر"
        val next = dao.continueDraft(full,full,words)
        assertEquals(full.body,dao.get(full.id)?.body)
        assertEquals(words,dao.get(next.id)?.body)
        assertEquals(full.book,next.book)
        assertFalse(next.pinned)
        assertNull(next.remind)
        assertEquals(1,dao.alarms().first().size)
        assertTrue(runCatching { dao.continueDraft(full,full.copy(title="نباید ذخیره شود")," ") }.isFailure)
        assertEquals(full.title,dao.get(full.id)?.title)
    }
}
