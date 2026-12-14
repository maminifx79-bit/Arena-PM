package ir.projectmanager

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SectionsTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()
    @Test fun migrateExistingV1Database() = runBlocking {
        val name = "migration-${newId()}.db"
        val db = Room.databaseBuilder(ctx,Store::class.java,name).addMigrations(migrateSections,migrateNotes).build()
        try {
            val json = InstrumentationRegistry.getInstrumentation().context.assets.open("ir.projectmanager.Store/1.json").bufferedReader().use { it.readText() }
            val entities = JSONObject(json).getJSONObject("database").getJSONArray("entities")
            ctx.openOrCreateDatabase(name,0,null).use { old ->
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    fun sql(row: JSONObject) = row.getString("createSql").replace("\${TABLE_NAME}",entity.getString("tableName"))
                    old.execSQL(sql(entity))
                    val indices = entity.optJSONArray("indices") ?: continue
                    for (j in 0 until indices.length()) old.execSQL(sql(indices.getJSONObject(j)))
                }
                old.execSQL("INSERT INTO projects VALUES ('legacy','قدیمی','',0,'folder',0,0,1,1,NULL)")
                old.version = 1
            }
            val dao = db.records()
            assertEquals("قدیمی",dao.project("legacy")?.name)
            dao.saveSection(Section(project_id = "legacy",name = "طرح"))
            assertEquals(1,dao.sectionsOf("legacy").size)
        } finally { db.close(); ctx.deleteDatabase(name) }
    }

    @Test fun voiceRouteMoveCopyArchiveDeleteRestore() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ctx,Store::class.java).build()
        try {
            val dao = db.records()
            val a = Project(name = "مهر")
            val b = Project(name = "باران")
            listOf(a,b).forEach { dao.saveProject(it,emptyList()) }
            val s = dao.saveSection(Section(project_id = a.id,name = "طراحی"))
            val t = dao.saveSection(Section(project_id = a.id,name = "تست"))
            dao.reorderSection(t,-1)
            assertEquals(t.id,dao.sectionsOf(a.id).first().id)
            assertTrue(runCatching { dao.saveSection(s.copy(name = t.name)) }.isFailure)
            val rows = QuickParser.parse("پروژه مهر سکشن طراحی فردا ساعت نه صبح پوستر رو بررسی کنم و نیم ساعت قبل یادم بنداز بعدش با علی تماس بگیرم پروژه باران خرید کنم",LocalDate.now(),ProjectVocabulary.build(listOf(a,b),emptyList(),emptyList()),sections = dao.sections().first())
            assertEquals(listOf(s.id,s.id,null),rows.map { it.section })
            db.saveSuggestions(rows,ZoneId.of("UTC"),true,newId())
            assertEquals(2,dao.members(s.id).size)
            val item = dao.members(s.id).first { it.due_time != null }
            assertTrue(item.description.contains("پوستر"))
            assertTrue(runCatching { dao.save(item.copy(project_id = b.id),emptyList(),emptyList()) }.isFailure)
            dao.saveSection(s.copy(archived = true))
            assertTrue(dao.alarms().first().isEmpty())
            val moved = dao.saveSection(s.copy(project_id = b.id))
            assertEquals(b.id,dao.task(item.id)?.project_id)
            assertEquals(1,dao.alarms().first().size)
            val copy = dao.saveSection(moved.copy(name = "نسخه دوم"),true)
            assertEquals(2,dao.members(copy.id).size)
            assertEquals(2,dao.alarms().first().size)
            val bytes = ByteArrayOutputStream().also { Backup.export(db,it) }.toByteArray()
            dao.removeSection(s.id)
            assertNull(dao.task(item.id)?.section_id)
            Backup.restore(ctx,db,Backup.read(bytes.inputStream()),true)
            assertEquals(s.id,dao.task(item.id)?.section_id)
        } finally { db.close() }
    }
}
