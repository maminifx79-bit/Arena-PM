package ir.projectmanager

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class TaskIndexTest {
    @Test fun largeWorkspace() {
        val projects = (1..100).associate { "$it" to Project(id="$it",name="دفتر $it") }
        val section = Section(id="arch",project_id="1",name="آرشیو",archived=true)
        val tasks = List(5000) { i -> Task(id="$i",title="بررسی فایل شماره $i",project_id="${i%100+1}",
            due_date=if (i%2==0) null else "2026-12-15",section_id=if (i==0) "arch" else null,
            is_completed=i==3,deleted_at=if (i==5) 1L else null) }
        val index = TaskIndex(tasks,listOf(section),false)
        assertEquals(4998,index.active.size)
        assertEquals(4997,index.open.size)
        assertEquals(2499,index.unscheduled)
        assertEquals(49,index.counts["1"])
        val keys = index.searchKeys(projects,mapOf(section.id to section))
        assertEquals("4999",index.search(keys,"فايل شماره ۴۹۹۹").single().id)
        assertEquals(50,index.search(keys,"دفتر ۱۰۰").size)
        assertEquals(4999,TaskIndex(tasks,listOf(section),true).active.size)
    }
}
