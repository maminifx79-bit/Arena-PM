package ir.projectmanager

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "sections", foreignKeys = [ForeignKey(Project::class,["id"],["project_id"],onDelete = ForeignKey.CASCADE)], indices = [Index("project_id")])
data class Section(@PrimaryKey val id: String = newId(), val project_id: String, val name: String,
    val position: Int = 0, val archived: Boolean = false, val updated_at: Long = System.currentTimeMillis())

val migrateSections = object : Migration(1,2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE sections (id TEXT NOT NULL PRIMARY KEY, project_id TEXT NOT NULL,
            name TEXT NOT NULL, position INTEGER NOT NULL, archived INTEGER NOT NULL, updated_at INTEGER NOT NULL,
            FOREIGN KEY(project_id) REFERENCES projects(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX index_sections_project_id ON sections(project_id)")
        db.execSQL("ALTER TABLE tasks ADD COLUMN section_id TEXT REFERENCES sections(id) ON DELETE SET NULL")
        db.execSQL("CREATE INDEX index_tasks_section_id ON tasks(section_id)")
    }
}
