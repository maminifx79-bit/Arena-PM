package ir.projectmanager

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceTest {
    @Test fun largeRoomSnapshot() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(),Store::class.java).build()
        try {
            val dao = db.records()
            val projects = List(50) { Project(name="فروشگاه $it") }
            db.withTransaction {
                projects.forEach { dao.saveProject(it,emptyList()) }
                repeat(1000) { i ->
                    dao.save(Task(title="پیگیری پرونده $i",project_id=projects[i%50].id),emptyList(),emptyList())
                }
            }
            val index = TaskIndex(dao.tasksIncludingTrash().first(),emptyList(),false)
            assertEquals(1000,index.open.size)
            assertEquals(50,index.counts.size)
            assertEquals(20,index.counts[projects.first().id])
            val keys = index.searchKeys(projects.associateBy { it.id },emptyMap())
            assertEquals("پیگیری پرونده 999",index.search(keys,"پرونده ۹۹۹").single().title)
        } finally { db.close() }
    }
}
