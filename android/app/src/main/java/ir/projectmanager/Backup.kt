package ir.projectmanager

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

object Backup {
    private const val MAX = 50 * 1024 * 1024
    private val tables = listOf("projects", "project_aliases", "sections", "tasks", "subtasks", "reminders", "tags", "task_tags", "task_history", "notebooks", "notes")
    private fun rows(sql: SupportSQLiteDatabase, table: String): JSONArray {
        require(table in tables)
        return sql.query("SELECT * FROM `$table`").use { cursor ->
            val result = JSONArray()
            while (cursor.moveToNext()) {
                val row = JSONObject()
                cursor.columnNames.forEachIndexed { index, name ->
                    row.put(name, when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                        Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
                        else -> error("unsupported field")
                    })
                }
                result.put(row)
            }
            result
        }
    }

    suspend fun export(db: Store, output: OutputStream) {
        val counts = JSONObject()
        val data = db.withTransaction {
            val root = JSONObject()
            for (table in tables) {
                val array = rows(db.openHelper.readableDatabase, table)
                counts.put(table, array.length())
                root.put(table, array)
            }
            root
        }.toString().toByteArray()
        val manifest = JSONObject().put("format_version",3).put("app_version","1.0.0")
            .put("created_at", Instant.now().toString()).put("timezone","Asia/Tehran").put("counts",counts)
            .put("checksums",JSONObject().put("data.json",data.sha256())).toString().toByteArray()
        require(data.size + manifest.size <= MAX)
        ZipOutputStream(output).use { zip ->
            for ((name,bytes) in listOf("manifest.json" to manifest,"data.json" to data)) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
        }
    }

    fun read(input: InputStream): JSONObject {
        val entries = mutableMapOf<String,ByteArray>()
        var remaining = MAX
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(entry.name in setOf("manifest.json","data.json") && entry.name !in entries)
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    remaining -= count
                    require(remaining >= 0)
                    out.write(buffer,0,count)
                }
                entries[entry.name] = out.toByteArray()
            }
        }
        val manifest = JSONObject(String(entries.getValue("manifest.json"), Charsets.UTF_8))
        val bytes = entries.getValue("data.json")
        val legacy = manifest.getInt("format_version") == 1
        require(manifest.getInt("format_version") in 1..3)

        require(manifest.getJSONObject("checksums").getString("data.json") == bytes.sha256())
        val data = JSONObject(String(bytes,Charsets.UTF_8))
        if (legacy) {
            data.put("sections",JSONArray())
            manifest.getJSONObject("counts").put("sections",0)
            val tasks = data.getJSONArray("tasks")
            for (i in 0 until tasks.length()) tasks.getJSONObject(i).put("section_id",JSONObject.NULL)
        }
        if (manifest.getInt("format_version") < 3) for (name in listOf("notebooks","notes")) {
            data.put(name,JSONArray())
            manifest.getJSONObject("counts").put(name,0)
        }
        require(data.length() == tables.size)
        for (table in tables) {
            val items = data.getJSONArray(table)
            require(items.length() == manifest.getJSONObject("counts").getInt(table))
            for (index in 0 until items.length()) {
                val row = items.getJSONObject(index)
                when (table) {
                    "projects" -> require(row.getString("name").isNotBlank() && row.getInt("color") in 0..4)
                    "notebooks" -> require(row.getString("name").isNotBlank())
                    "notes" -> require(row.getString("body").length <= 250000 && row.getString("title").length <= 200)
                    "sections" -> require(row.getString("name").isNotBlank())
                    "tasks" -> {
                        require(row.getString("title").isNotBlank())
                        if (!row.isNull("due_date")) SolarDate.from(LocalDate.parse(row.getString("due_date")))
                        if (!row.isNull("due_time")) java.time.LocalTime.parse(row.getString("due_time"))
                        java.time.ZoneId.of(row.getString("timezone"))
                    }
                }
            }
        }
        return data
    }

    suspend fun restore(context: Context, db: Store, data: JSONObject, replace: Boolean) {
        db.withTransaction {
            val sql = db.openHelper.writableDatabase
            if (replace) {
                val folder = File(context.filesDir, "backups").apply { mkdirs() }
                File(folder,"auto_${System.currentTimeMillis()}.pmbackup").outputStream().use { export(db,it) }
                db.records().forgetDraft()
                tables.reversed().forEach { sql.delete(it,null,null) }
            }
            // A reminder has no updated_at. Its parent task owns the schedule;
            // never mix reminder generations from two edits of the same task.
            val keepLocalSchedule = mutableSetOf<String>()
            val localSnoozes = mutableMapOf<String,Long>()
            val tagIds = mutableMapOf<String,String>()
            for (table in tables) {
                val columns = sql.query("SELECT * FROM `$table` LIMIT 0").use { it.columnNames.toSet() }
                val items = data.getJSONArray(table)
                for (index in 0 until items.length()) {
                    val row = items.getJSONObject(index)
                    require(row.keys().asSequence().toSet() == columns)
                    val values = ContentValues()
                    for (name in columns) {
                        when (val value = row.get(name)) {
                            JSONObject.NULL -> values.putNull(name)
                            is String -> values.put(name,value)
                            is Int -> values.put(name,value)
                            is Long -> values.put(name,value)
                            is Double -> values.put(name,value)
                            else -> error("unsupported type")
                        }
                    }
                    if (!replace) when (table) {
                        "reminders" -> {
                            if (row.getString("task_id") in keepLocalSchedule) continue
                            // A title-only edit elsewhere must not undo a local snooze.
                            localSnoozes[row.getString("id")]?.let { snoozed ->
                                if (row.getString("reminder_type") != "snoozed") {
                                    values.put("reminder_type","snoozed")
                                    values.put("reminder_at_utc",snoozed)
                                }
                            }
                        }
                        "tags" -> {
                            // Independent installations generate different UUIDs for the same label.
                            val existing = db.records().tagId(row.getString("name"))
                            if (existing != null) {
                                tagIds[row.getString("id")] = existing
                                continue
                            }
                            sql.insert(table,SQLiteDatabase.CONFLICT_ABORT,values)
                            continue
                        }
                        "task_tags" -> tagIds[row.getString("tag_id")]?.let { values.put("tag_id",it) }
                    }
                    if (!replace && "updated_at" in columns) {
                        val id = row.getString("id")
                        val old = sql.query("SELECT updated_at FROM `$table` WHERE id=?", arrayOf(id)).use { if (it.moveToFirst()) it.getLong(0) else null }
                        if (old != null) {
                            if (old < row.getLong("updated_at") && row.isNull("deleted_at")) {
                                if (table == "tasks") {
                                    db.records().reminders(id).filter { it.reminder_type == "snoozed" }.forEach {
                                        localSnoozes[it.id] = it.reminder_at_utc
                                    }
                                    sql.delete("reminders","task_id=?",arrayOf(id))
                                }
                                sql.update(table,SQLiteDatabase.CONFLICT_ABORT,values,"id=?", arrayOf(id))
                            } else if (table == "tasks") keepLocalSchedule += id
                            continue
                        }
                    }
                    if (!replace) {
                        val exists = if (table == "task_tags") sql.query("SELECT 1 FROM task_tags WHERE task_id=? AND tag_id=?", arrayOf(row.getString("task_id"),values.getAsString("tag_id")))
                            else sql.query("SELECT 1 FROM `$table` WHERE id=?", arrayOf(row.getString("id")))
                        if (exists.use { it.moveToFirst() }) continue
                    }
                    sql.insert(table,SQLiteDatabase.CONFLICT_ABORT,values)
                }
            }
            sql.query("SELECT COUNT(*) FROM projects WHERE is_default=1 AND deleted_at IS NULL").use {
                require(it.moveToFirst() && it.getInt(0) <= 1)
            }
            sql.query("SELECT 1 FROM tasks t JOIN sections s ON s.id=t.section_id WHERE t.project_id IS NOT s.project_id LIMIT 1").use { require(!it.moveToFirst()) }
            sql.query("PRAGMA foreign_key_check").use { require(!it.moveToFirst()) }
        }
        db.invalidationTracker.refreshVersionsAsync()
    }

    fun csv(db: Store, projects: Boolean, output: OutputStream) {
        fun quote(value: String): String {
            val escaped = value.replace("\"","\"\"")
            val safe = if (escaped.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$escaped" else escaped
            return "\"$safe\""
        }
        val readable = db.openHelper.readableDatabase
        val items = rows(readable, if (projects) "projects" else "tasks")
        val projectNames = if (projects) emptyMap() else buildMap {
            val allProjects = rows(readable, "projects")
            for (i in 0 until allProjects.length()) {
                val p = allProjects.getJSONObject(i)
                put(p.getString("id"), p.optString("name"))
            }
        }
        val sectionNames = if (projects) emptyMap() else buildMap {
            val allSections = rows(readable, "sections")
            for (i in 0 until allSections.length()) {
                val s = allSections.getJSONObject(i)
                put(s.getString("id"), s.optString("name"))
            }
        }
        output.bufferedWriter(Charsets.UTF_8).use { out ->
            out.write("\uFEFF")
            out.write(if (projects) tr("Name,Description,Created,Solar Hijri date\r\n", "نام,توضیحات,تاریخ ایجاد,تاریخ شمسی\r\n") else tr("Title,Project,Section,Status,Priority,Gregorian date,Solar Hijri date,Time\r\n", "عنوان,پروژه,سکشن,وضعیت,اولویت,تاریخ میلادی,تاریخ شمسی,ساعت\r\n"))
            for (i in 0 until items.length()) {
                val item = items.getJSONObject(i)
                if (!item.isNull("deleted_at")) continue
                fun field(key: String) = if (item.isNull(key)) "" else item.getString(key)
                val date = if (projects) Instant.ofEpochMilli(item.getLong("created_at")).atZone(java.time.ZoneId.of("Asia/Tehran")).toLocalDate()
                    else field("due_date").takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
                val dates = listOf(date?.toString().orEmpty(),date?.let { SolarDate.from(it).numeric() }.orEmpty())
                val fields = if (projects) listOf(field("name"),field("description")) + dates else
                    listOf(
                        field("title"),
                        field("project_id").let { projectNames[it] ?: it },
                        field("section_id").let { sectionNames[it] ?: it },
                        field("status"),
                        field("priority")
                    ) + dates + field("due_time")
                out.write(fields.joinToString(",") { quote(it) } + "\r\n")
            }
        }
    }
}
