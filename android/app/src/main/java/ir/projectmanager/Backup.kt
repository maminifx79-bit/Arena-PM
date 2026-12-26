package ir.projectmanager

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.util.JsonWriter
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.security.DigestOutputStream
import java.security.MessageDigest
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
    private class BoundedOutputStream(out: OutputStream, private val limit: Int) : FilterOutputStream(out) {
        var count = 0
            private set
        override fun write(b: Int) {
            count += 1
            require(count <= limit)
            out.write(b)
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            count += len
            require(count <= limit)
            out.write(b, off, len)
        }
        override fun close() { out.flush() }
    }

    private fun streamRows(sql: SupportSQLiteDatabase, table: String, writer: JsonWriter): Int {
        require(table in tables)
        var total = 0
        writer.beginArray()
        sql.query("SELECT * FROM `$table`").use { cursor ->
            val names = cursor.columnNames
            while (cursor.moveToNext()) {
                total++
                writer.beginObject()
                for (index in names.indices) {
                    writer.name(names[index])
                    when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> writer.nullValue()
                        Cursor.FIELD_TYPE_INTEGER -> writer.value(cursor.getLong(index))
                        Cursor.FIELD_TYPE_FLOAT -> writer.value(cursor.getDouble(index))
                        Cursor.FIELD_TYPE_STRING -> writer.value(cursor.getString(index))
                        else -> error("unsupported field")
                    }
                }
                writer.endObject()
            }
        }
        writer.endArray()
        return total
    }

    suspend fun export(db: Store, output: OutputStream) {
        val counts = JSONObject()
        val digest = MessageDigest.getInstance("SHA-256")
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("data.json"))
            val bounded = BoundedOutputStream(zip, MAX)
            val digestStream = DigestOutputStream(bounded, digest)
            db.withTransaction {
                val sql = db.openHelper.readableDatabase
                val writer = JsonWriter(OutputStreamWriter(digestStream, Charsets.UTF_8))
                writer.beginObject()
                for (table in tables) {
                    writer.name(table)
                    counts.put(table, streamRows(sql, table, writer))
                }
                writer.endObject()
                writer.flush()
            }
            digestStream.flush()
            zip.closeEntry()
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val manifest = JSONObject().put("format_version",3).put("app_version","1.0.0")
                .put("created_at", Instant.now().toString()).put("timezone","Asia/Tehran").put("counts",counts)
                .put("checksums",JSONObject().put("data.json",sha)).toString().toByteArray()
            require(bounded.count + manifest.size <= MAX)
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest)
            zip.closeEntry()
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
                val colList = sql.query("SELECT * FROM `$table` LIMIT 0").use { it.columnNames.toList() }
                val hasUpdatedAt = "updated_at" in colList
                val values = ContentValues(colList.size)
                val items = data.getJSONArray(table)
                for (index in 0 until items.length()) {
                    val row = items.getJSONObject(index)
                    require(row.length() == colList.size && colList.all { row.has(it) })
                    values.clear()
                    for (name in colList) {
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
                    if (!replace && hasUpdatedAt) {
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
        if ((context.applicationContext as? ProjectManagerApp)?.store === db) {
            AlertLedger.markImportedSettled(context, db, System.currentTimeMillis())
            context.refreshAlerts()
        }
        if (replace) {
            pruneAutoBackups(context)
            db.compactStorage(forceVacuum = true)
        }
        db.invalidationTracker.refreshVersionsAsync()
    }

    internal fun pruneAutoBackups(
        context: Context,
        keepLatest: Int = 2,
        maxAgeMs: Long = 14L * 24 * 3600_000L,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val folder = File(context.filesDir, "backups")
        if (!folder.isDirectory) return 0L
        var freed = 0L
        val autoFiles = mutableListOf<Pair<Long, File>>()
        folder.listFiles().orEmpty().forEach { file ->
            if (!file.isFile) return@forEach
            val name = file.name
            if (name.endsWith(".tmp")) {
                freed += file.length()
                file.delete()
                return@forEach
            }
            if (name.startsWith("auto_") && name.endsWith(".pmbackup")) {
                val stamp = name.removePrefix("auto_").removeSuffix(".pmbackup").toLongOrNull() ?: file.lastModified()
                autoFiles += stamp to file
            }
        }
        autoFiles.sortByDescending { it.first }
        autoFiles.forEachIndexed { idx, (stamp, file) ->
            if (idx >= keepLatest || (nowMs - stamp > maxAgeMs)) {
                freed += file.length()
                file.delete()
            }
        }
        return freed
    }

    fun csv(db: Store, projects: Boolean, output: OutputStream) {
        fun quote(value: String): String {
            val escaped = value.replace("\"","\"\"")
            val safe = if (escaped.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$escaped" else escaped
            return "\"$safe\""
        }
        val readable = db.openHelper.readableDatabase
        val projectNames = if (projects) emptyMap() else buildMap {
            readable.query("SELECT id, name FROM projects").use { c ->
                while (c.moveToNext()) put(c.getString(0), c.getString(1).orEmpty())
            }
        }
        val sectionNames = if (projects) emptyMap() else buildMap {
            readable.query("SELECT id, name FROM sections").use { c ->
                while (c.moveToNext()) put(c.getString(0), c.getString(1).orEmpty())
            }
        }
        val tehran = java.time.ZoneId.of("Asia/Tehran")
        output.bufferedWriter(Charsets.UTF_8).use { out ->
            out.write("\uFEFF")
            out.write(if (projects) tr("Name,Description,Created,Solar Hijri date\r\n", "نام,توضیحات,تاریخ ایجاد,تاریخ شمسی\r\n") else tr("Title,Project,Section,Status,Priority,Gregorian date,Solar Hijri date,Time\r\n", "عنوان,پروژه,سکشن,وضعیت,اولویت,تاریخ میلادی,تاریخ شمسی,ساعت\r\n"))
            val query = if (projects) {
                "SELECT name, description, created_at FROM projects WHERE deleted_at IS NULL"
            } else {
                "SELECT title, project_id, section_id, status, priority, due_date, due_time FROM tasks WHERE deleted_at IS NULL"
            }
            readable.query(query).use { cursor ->
                while (cursor.moveToNext()) {
                    fun col(idx: Int) = if (cursor.isNull(idx)) "" else cursor.getString(idx).orEmpty()
                    val date = if (projects) {
                        Instant.ofEpochMilli(cursor.getLong(2)).atZone(tehran).toLocalDate()
                    } else {
                        col(5).takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
                    }
                    val dates = listOf(date?.toString().orEmpty(), date?.let { SolarDate.from(it).numeric() }.orEmpty())
                    val fields = if (projects) listOf(col(0), col(1)) + dates else listOf(
                        col(0),
                        col(1).let { projectNames[it] ?: it },
                        col(2).let { sectionNames[it] ?: it },
                        col(3),
                        col(4)
                    ) + dates + col(6)
                    out.write(fields.joinToString(",") { quote(it) } + "\r\n")
                }
            }
        }
    }
}
