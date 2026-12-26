package ir.projectmanager

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * Real Android SQLite / Room + Backup streaming + Index/Parser stress test
 * with 5,000 tasks, 200 projects, 400 sections, 500 reminders, and 200 notes.
 */
class HighVolumeScaleInstrumentedTest {
    @Test
    fun roomQueriesStreamingBackupAndIndexingHandleFiveThousandTasksWithoutOomOrStall() = runBlocking {
        val ctx: Context = ApplicationProvider.getApplicationContext()
        val source = Room.inMemoryDatabaseBuilder(ctx, Store::class.java).build()
        val target = Room.inMemoryDatabaseBuilder(ctx, Store::class.java).build()
        val today = LocalDate.of(2026, 12, 13)
        val now = System.currentTimeMillis()
        try {
            val projects = List(200) { p ->
                Project(id = "hp$p", name = "مقیاس $p", color = p % 5, is_archived = p >= 190)
            }
            val sections = buildList(400) {
                for (p in 0 until 200) {
                    add(Section(id = "hs_${p}_0", project_id = "hp$p", name = "فاز اول $p", position = 0))
                    add(Section(id = "hs_${p}_1", project_id = "hp$p", name = "فاز دوم $p", position = 1))
                }
            }
            val aliases = List(200) { p ->
                Alias(project_id = "hp$p", alias = "کدپروژه$p", normalized_key = Persian.key("کدپروژه$p"), kind = "alias")
            }
            val tasks = List(5000) { i ->
                val p = i % 190
                Task(
                    id = "ht$i",
                    project_id = if (i % 20 == 0) null else "hp$p",
                    section_id = if (i % 20 == 0 || i % 2 == 1) null else "hs_${p}_0",
                    title = "تسک عملیاتی شماره $i",
                    description = if (i % 5 == 0) "توضیح پرونده $i" else "",
                    due_date = if (i % 6 == 0) null else today.plusDays((i % 30).toLong()).toString(),
                    due_time = if (i % 6 == 0) null else "10:30",
                    due_at_utc = if (i % 10 == 0) now + (i + 1) * 60_000L else null,
                    is_completed = i % 8 == 0,
                )
            }
            val reminders = tasks.filter { it.due_at_utc != null }.map { t ->
                Reminder(task_id = t.id, reminder_at_utc = t.due_at_utc!!, reminder_type = "at_time", offset_minutes = 0)
            }
            val notes = List(200) { n ->
                Note(id = "hn$n", title = "یادداشت حجیم $n", body = "متن یادداشت شماره $n ".repeat(20), remind = if (n % 4 == 0) now + (n + 1) * 60_000L else null)
            }

            source.withTransaction {
                val sql = source.openHelper.writableDatabase
                val pStmt = sql.compileStatement("INSERT INTO projects(id,name,description,color,icon,is_default,is_archived,created_at,updated_at,deleted_at) VALUES(?,?,?,?,?,?,?,?,?,NULL)")
                for (p in projects) {
                    pStmt.bindString(1, p.id); pStmt.bindString(2, p.name); pStmt.bindString(3, p.description)
                    pStmt.bindLong(4, p.color.toLong()); pStmt.bindString(5, p.icon); pStmt.bindLong(6, 0L)
                    pStmt.bindLong(7, if (p.is_archived) 1L else 0L); pStmt.bindLong(8, p.created_at); pStmt.bindLong(9, p.updated_at)
                    pStmt.executeInsert()
                }
                val sStmt = sql.compileStatement("INSERT INTO sections(id,project_id,name,position,archived,updated_at) VALUES(?,?,?,?,?,?)")
                for (s in sections) {
                    sStmt.bindString(1, s.id); sStmt.bindString(2, s.project_id); sStmt.bindString(3, s.name)
                    sStmt.bindLong(4, s.position.toLong()); sStmt.bindLong(5, 0L); sStmt.bindLong(6, s.updated_at)
                    sStmt.executeInsert()
                }
                val aStmt = sql.compileStatement("INSERT INTO project_aliases(id,project_id,alias,normalized_key,kind) VALUES(?,?,?,?,?)")
                for (a in aliases) {
                    aStmt.bindString(1, a.id); aStmt.bindString(2, a.project_id); aStmt.bindString(3, a.alias)
                    aStmt.bindString(4, a.normalized_key); aStmt.bindString(5, a.kind)
                    aStmt.executeInsert()
                }
                val tStmt = sql.compileStatement("INSERT INTO tasks(id,project_id,section_id,parent_task_id,title,description,status,priority,start_date,due_date,due_time,due_at_utc,timezone,time_hint,recurrence_rule,series_id,occurrence_date,source_type,source_request_id,dedupe_key,confidence,is_completed,completed_at,created_at,updated_at,deleted_at) VALUES(?,?,?,NULL,?,?,?, ?,NULL,?,?,?, ?,NULL,NULL,NULL,NULL, ?,NULL,NULL,NULL, ?,NULL,?,?,NULL)")
                for (t in tasks) {
                    tStmt.bindString(1, t.id)
                    if (t.project_id == null) tStmt.bindNull(2) else tStmt.bindString(2, t.project_id)
                    if (t.section_id == null) tStmt.bindNull(3) else tStmt.bindString(3, t.section_id)
                    tStmt.bindString(4, t.title); tStmt.bindString(5, t.description); tStmt.bindString(6, t.status); tStmt.bindString(7, t.priority)
                    if (t.due_date == null) tStmt.bindNull(8) else tStmt.bindString(8, t.due_date)
                    if (t.due_time == null) tStmt.bindNull(9) else tStmt.bindString(9, t.due_time)
                    if (t.due_at_utc == null) tStmt.bindNull(10) else tStmt.bindLong(10, t.due_at_utc)
                    tStmt.bindString(11, t.timezone); tStmt.bindString(12, t.source_type)
                    tStmt.bindLong(13, if (t.is_completed) 1L else 0L); tStmt.bindLong(14, t.created_at); tStmt.bindLong(15, t.updated_at)
                    tStmt.executeInsert()
                }
                val rStmt = sql.compileStatement("INSERT INTO reminders(id,task_id,reminder_at_utc,reminder_type,offset_minutes,is_enabled,created_at) VALUES(?,?,?,?,?,?,?)")
                for (r in reminders) {
                    rStmt.bindString(1, r.id); rStmt.bindString(2, r.task_id); rStmt.bindLong(3, r.reminder_at_utc)
                    rStmt.bindString(4, r.reminder_type); rStmt.bindLong(5, (r.offset_minutes ?: 0).toLong())
                    rStmt.bindLong(6, 1L); rStmt.bindLong(7, r.created_at)
                    rStmt.executeInsert()
                }
                for (n in notes) source.notes().save(n)
            }

            val loadedTasks = source.records().tasksIncludingTrash().first()
            assertEquals(5000, loadedTasks.size)
            assertEquals(50, source.notes().activeReminders().size)
            assertEquals(375, source.records().activeReminders().size)

            val exportOut = ByteArrayOutputStream()
            val exportMs = measureTimeMillis { Backup.export(source, exportOut) }
            val zipBytes = exportOut.toByteArray()
            assertTrue(zipBytes.isNotEmpty())

            val parsed = Backup.read(zipBytes.inputStream())
            val restoreMs = measureTimeMillis { Backup.restore(ctx, target, parsed, replace = true) }
            assertEquals(5000, target.records().tasksIncludingTrash().first().size)
            assertEquals(200, target.records().projects().first().size)
            assertEquals(400, target.records().sections().first().size)
            assertEquals(50, target.notes().activeReminders().size)
            assertEquals(375, target.records().activeReminders().size)

            val csvOut = ByteArrayOutputStream()
            Backup.csv(target, projects = false, output = csvOut)
            assertTrue(csvOut.toByteArray().size > 100_000)

            val index = TaskIndex(loadedTasks, sections, false)
            val keys = index.searchKeys(projects.associateBy { it.id }, sections.associateBy { it.id })
            assertEquals("ht4999", index.search(keys, "شماره ۴۹۹۹").single().id)

            val vocab = ProjectVocabulary.build(projects, aliases, loadedTasks)
            val suggestions = QuickParser.parse("پروژه مقیاس 120 گزارش مالی فردا ساعت 11 ارسال کنم", today, vocab, sections = sections, voice = true)
            assertEquals("hp120", suggestions.single().project)
            assertTrue("export=${exportMs}ms restore=${restoreMs}ms", exportMs < 20_000 && restoreMs < 20_000)
        } finally {
            source.close()
            target.close()
        }
    }
}
