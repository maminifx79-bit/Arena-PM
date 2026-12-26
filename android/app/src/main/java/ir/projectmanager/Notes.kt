package ir.projectmanager

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName="notebooks")
data class Notebook(@PrimaryKey val id: String = newId(), val name: String, val updated_at: Long = System.currentTimeMillis())

@Entity(tableName="notes",foreignKeys=[ForeignKey(Notebook::class,["id"],["book"],onDelete=ForeignKey.SET_NULL)],indices=[Index("book")])
data class Note(@PrimaryKey val id: String = newId(), val book: String? = null, val title: String = "", val body: String = "",
    val pinned: Boolean = false, val remind: Long? = null, val updated_at: Long = System.currentTimeMillis()) {
    fun label() = title.ifBlank { body.trimStart().take(64).substringBefore('\n').ifBlank { tr("Untitled note", "یادداشت بدون عنوان") } }
}

data class NoteAlarm(val id: String, val remind: Long, val updated_at: Long = 0L)

class StaleNote : IllegalStateException()

@Dao
abstract class Notes {
    @Query("SELECT * FROM notebooks ORDER BY name") abstract fun books(): Flow<List<Notebook>>
    @Query("SELECT * FROM notes WHERE id=:id") abstract suspend fun get(id: String): Note?
    @Query("SELECT id,book,title,substr(body,1,64) AS body,pinned,remind,updated_at FROM notes WHERE remind IS NOT NULL ORDER BY remind")
    abstract fun withReminder(): Flow<List<Note>>
    @Query("SELECT id,remind,updated_at FROM notes WHERE remind IS NOT NULL ORDER BY id") abstract suspend fun activeReminders(): List<NoteAlarm>
    @Query("SELECT id,remind,updated_at FROM notes WHERE remind IS NOT NULL ORDER BY id") abstract fun alarms(): Flow<List<NoteAlarm>>
    @Query("SELECT id,book,title,substr(body,1,160) AS body,pinned,remind,updated_at FROM notes WHERE :query='' OR instr(replace(replace(replace(replace(lower(title),'ي','ی'),'ك','ک'),'‌',''),' ',''),:query)>0 OR instr(replace(replace(replace(replace(lower(body),'ي','ی'),'ك','ک'),'‌',''),' ',''),:query)>0 ORDER BY pinned DESC,updated_at DESC")
    protected abstract fun matching(query: String): Flow<List<Note>>
    fun list(query: String = ""): Flow<List<Note>> = matching(query.trim().lowercase(java.util.Locale.ROOT)
        .replace('ي','ی').replace('ك','ک').replace("‌","").replace(" ",""))
    @Upsert abstract suspend fun save(row: Note)
    // Do not overwrite a snooze/dismiss received while this editor was open.
    @Transaction
    open suspend fun saveDraft(previous: Note, edited: Note): Note {
        require(previous.id == edited.id && edited.body.length <= NoteText.LIMIT)
        val current = get(edited.id) ?: throw StaleNote()
        // A stale editor must never silently overwrite text restored or saved elsewhere.
        if (current.body != previous.body || current.title != previous.title) throw StaleNote()
        val merged = edited.copy(
            // Merge untouched metadata too: another editor may have pinned the note,
            // or deleting a notebook may have cleared its foreign key.
            pinned = if (previous.pinned == edited.pinned) current.pinned else edited.pinned,
            book = if (previous.book == edited.book) current.book else edited.book,
            remind = if (previous.remind == edited.remind) current.remind else edited.remind,
            updated_at = System.currentTimeMillis()
        )
        save(merged)
        return merged
    }

    @Transaction
    open suspend fun removeDraft(previous: Note) {
        if (get(previous.id) != previous) throw StaleNote()
        remove(previous.id)
    }

    @Transaction
    open suspend fun recoverCopy(row: Note): Note {
        require(row.body.length <= NoteText.LIMIT)
        // The original notebook may have been removed. Never duplicate its alarm.
        val copy = Note(title = row.title,body = row.body)
        save(copy)
        return copy
    }

    @Transaction
    open suspend fun continueDraft(previous: Note, edited: Note, text: String): Note {
        require(text.isNotBlank() && text.length <= NoteText.LIMIT)
        val saved = saveDraft(previous,edited)
        val next = Note(book = saved.book, title = tr("Continued: ${saved.label()}", "ادامهٔ ${saved.label()}").take(200),body = text)
        save(next)
        return next
    }

    @Upsert abstract suspend fun saveBook(row: Notebook)
    @Query("DELETE FROM notebooks WHERE id=:id") abstract suspend fun removeBook(id: String)
    @Query("DELETE FROM notes WHERE id=:id") abstract suspend fun remove(id: String)
    @Query("UPDATE notes SET remind=:next, updated_at=:now WHERE id=:id AND remind=:expected")
    abstract suspend fun postpone(id: String,expected: Long,next: Long?,now: Long): Int
}

val migrateNotes = object : Migration(2,3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE notebooks(id TEXT NOT NULL PRIMARY KEY,name TEXT NOT NULL,updated_at INTEGER NOT NULL)")
        db.execSQL("""CREATE TABLE notes(id TEXT NOT NULL PRIMARY KEY,book TEXT,title TEXT NOT NULL,body TEXT NOT NULL,
            pinned INTEGER NOT NULL,remind INTEGER,updated_at INTEGER NOT NULL,FOREIGN KEY(book) REFERENCES notebooks(id) ON DELETE SET NULL)""")
        db.execSQL("CREATE INDEX index_notes_book ON notes(book)")
    }
}
