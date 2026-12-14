package ir.projectmanager

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AutoFileTest {
    @Test fun newOnceReuseAliasRollbackAndUndo() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val old = Project(name = "SUNFALL")
            dao.saveProject(old,listOf(Alias(project_id = old.id,alias = "سان فال",normalized_key = "سانفال",kind = "alias")))
            val rows = QuickParser.parse("پروژه آسمان آبی فردا گزارش بفرستم و با علی تماس بگیرم پروژه سان فال جلسه بذارم",LocalDate.now(),emptyList())
            assertTrue(canAutoFile(rows,emptyList()))
            val zone = ZoneId.of("Asia/Tehran")
            assertTrue(runCatching { db.saveSuggestions(rows + rows.first().copy(needsReview = true),zone,true,newId()) }.isFailure)
            assertEquals(1,dao.projects().first().size)
            assertTrue(dao.tasksIncludingTrash().first().isEmpty())
            val receipt = db.saveSuggestions(rows,zone,true,newId())
            assertEquals(1,receipt.created.size)
            assertEquals("آسمان آبی",receipt.created.single().name)
            assertEquals(listOf(receipt.created.single().id,receipt.created.single().id,old.id),receipt.rows.map { it.project })
            assertEquals(3,dao.tasksIncludingTrash().first().size)
            db.undoCapture(receipt)
            assertEquals(listOf(old.id),dao.projects().first().map { it.id })
            assertTrue(dao.tasksIncludingTrash().first().all { it.deleted_at != null })
        } finally { db.close() }
    }
}
