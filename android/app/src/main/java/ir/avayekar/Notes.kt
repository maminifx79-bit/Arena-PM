package ir.avayekar

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName="notebooks")
data class Notebook(@PrimaryKey val id: String = newId(), val name: String, val updated_at: Long = System.currentTimeMillis())

@Entity(tableName="notes",foreignKeys=[ForeignKey(Notebook::class,["id"],["book"],onDelete=ForeignKey.SET_NULL)],indices=[Index("book")])
data class Note(@PrimaryKey val id: String = newId(), val book: String? = null, val title: String = "", val body: String = "",
    val pinned: Boolean = false, val remind: Long? = null, val updated_at: Long = System.currentTimeMillis()) {
    fun label() = title.ifBlank { body.trimStart().take(64).substringBefore('\n').ifBlank { "یادداشت بدون عنوان" } }
}

data class NoteAlarm(val id: String,val remind: Long)

@Dao
abstract class Notes {
    @Query("SELECT * FROM notebooks ORDER BY name") abstract fun books(): Flow<List<Notebook>>
    @Query("SELECT * FROM notes WHERE id=:id") abstract suspend fun get(id: String): Note?
    @Query("SELECT id,remind FROM notes WHERE remind IS NOT NULL ORDER BY id") abstract fun alarms(): Flow<List<NoteAlarm>>
    @Query("SELECT id,book,title,substr(body,1,160) AS body,pinned,remind,updated_at FROM notes WHERE :query='' OR instr(lower(title),lower(:query))>0 OR instr(lower(body),lower(:query))>0 ORDER BY pinned DESC,updated_at DESC")
    abstract fun list(query: String = ""): Flow<List<Note>>
    @Upsert abstract suspend fun save(row: Note)
    // Do not overwrite a snooze/dismiss received while this editor was open.
    @Transaction
    open suspend fun saveDraft(previous: Note, edited: Note): Note {
        require(previous.id == edited.id && edited.body.length <= NoteText.LIMIT)
        val current = requireNotNull(get(edited.id))
        // A stale editor must never silently overwrite text restored or saved elsewhere.
        require(current.body == previous.body && current.title == previous.title)
        val merged = edited.copy(
            remind = if (previous.remind == edited.remind) current.remind else edited.remind,
            updated_at = System.currentTimeMillis()
        )
        save(merged)
        return merged
    }

    @Transaction
    open suspend fun continueDraft(previous: Note, edited: Note, text: String): Note {
        require(text.isNotBlank() && text.length <= NoteText.LIMIT)
        val saved = saveDraft(previous,edited)
        val next = Note(book = saved.book, title = "ادامهٔ ${saved.label()}".take(200),body = text)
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
