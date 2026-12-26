package ir.projectmanager

import android.app.Application
import android.content.Context
import androidx.room.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import javax.inject.Singleton

@HiltAndroidApp
class ProjectManagerApp : Application() {
    @javax.inject.Inject lateinit var store: Store
    // A burst of resumes needs at most one more snapshot while the current
    // refresh is running. Alarm broadcasts and notification actions still
    // wait for their own refresh before finishing.
    private val foreground = ForegroundRefresh()
    internal fun requestAlertRefresh() { foreground.request() }

    override fun onCreate() {
        super.onCreate()
        UiLanguage.initialize(this)
        createAlertChannels()
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            foreground.collect { refreshAlerts() }
        }
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            PersianModel.sweepLegacyModels(this@ProjectManagerApp)
            Backup.pruneAutoBackups(this@ProjectManagerApp)
            DailyWorker.schedule(this@ProjectManagerApp)
        }
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            combine(store.notes().alarms(),store.records().alarms()) { notes,tasks -> notes to tasks }
                .distinctUntilChanged().collect { refreshAlerts() }
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        PersianModel.trimExtractedCache(this, level)
    }
}

@Module
@InstallIn(SingletonComponent::class)
object StorageModule {
    @Provides @Singleton
    fun store(@ApplicationContext context: Context): Store =
        Room.databaseBuilder(context, Store::class.java, "projectmanager.db")
            .addMigrations(migrateSections,migrateNotes)
            .addCallback(object : RoomDatabase.Callback() {
                override fun onOpen(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    runCatching {
                        db.query("PRAGMA journal_size_limit = 2097152").use { it.moveToFirst() }
                        db.query("PRAGMA wal_checkpoint(PASSIVE)").use { it.moveToFirst() }
                    }
                }
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    // Seed only on first creation; deleting or restoring never reintroduces these.
                    listOf("خانه", "شخصی", "خرید", "کاری").forEachIndexed { color, name ->
                        val now = System.currentTimeMillis()
                        db.execSQL("""INSERT INTO projects
                            (id,name,description,color,icon,is_default,is_archived,created_at,updated_at)
                            VALUES (?,?,'',?,'starter',0,0,?,?)""", arrayOf(newId(),name,color,now,now))
                    }
                }
            }).build()
}

fun newId(): String {
    val random = UUID.randomUUID()
    val high = (System.currentTimeMillis() shl 16) or 0x7000L or (random.mostSignificantBits and 0xfffL)
    return UUID(high, random.leastSignificantBits).toString()
}

@Entity(tableName = "projects")
data class Project(
    @PrimaryKey val id: String = newId(),
    val name: String = "",
    val description: String = "",
    val color: Int = 0,
    val icon: String = "folder",
    val is_default: Boolean = false,
    val is_archived: Boolean = false,
    val created_at: Long = System.currentTimeMillis(),
    val updated_at: Long = created_at,
    val deleted_at: Long? = null,
)

@Entity(tableName = "project_aliases", foreignKeys = [ForeignKey(Project::class, ["id"], ["project_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["project_id", "normalized_key"], unique = true)])
data class Alias(
    @PrimaryKey val id: String = newId(), val project_id: String,
    val alias: String, val normalized_key: String, val kind: String,
)

@Entity(tableName = "tasks", foreignKeys = [ForeignKey(Project::class, ["id"], ["project_id"]), ForeignKey(Section::class,["id"],["section_id"],onDelete = ForeignKey.SET_NULL)],
    indices = [Index("section_id"), Index("project_id", "status", "due_date"), Index("deleted_at"), Index("due_at_utc"),
        Index(value = ["dedupe_key"], unique = true), Index(value = ["series_id", "occurrence_date"], unique = true)])
data class Task(
    @PrimaryKey val id: String = newId(),
    val project_id: String? = null,
    val section_id: String? = null,
    val parent_task_id: String? = null,
    val title: String = "",
    val description: String = "",
    val status: String = "INBOX",
    val priority: String = "none",
    val start_date: String? = null,
    val due_date: String? = null,
    val due_time: String? = null,
    val due_at_utc: Long? = null,
    val timezone: String = "Asia/Tehran",
    val time_hint: String? = null,
    val recurrence_rule: String? = null,
    val series_id: String? = null,
    val occurrence_date: String? = null,
    val source_type: String = "manual",
    val source_request_id: String? = null,
    val dedupe_key: String? = null,
    val confidence: Double? = null,
    val is_completed: Boolean = false,
    val completed_at: Long? = null,
    val created_at: Long = System.currentTimeMillis(),
    val updated_at: Long = created_at,
    val deleted_at: Long? = null,
)

@Entity(tableName = "subtasks", foreignKeys = [ForeignKey(Task::class, ["id"], ["task_id"], onDelete = ForeignKey.CASCADE)], indices = [Index("task_id")])
data class Subtask(
    @PrimaryKey val id: String = newId(), val task_id: String, val title: String,
    val position: Int, val is_completed: Boolean = false,
    val created_at: Long = System.currentTimeMillis(), val updated_at: Long = created_at, val deleted_at: Long? = null,
)

@Entity(tableName = "reminders", foreignKeys = [ForeignKey(Task::class, ["id"], ["task_id"], onDelete = ForeignKey.CASCADE)], indices = [Index("task_id")])
data class Reminder(
    @PrimaryKey val id: String = newId(), val task_id: String, val reminder_at_utc: Long,
    val reminder_type: String, val offset_minutes: Int?, val is_enabled: Boolean = true,
    val created_at: Long = System.currentTimeMillis(),
)

@Entity(tableName = "tags", indices = [Index(value = ["name"], unique = true)])
data class Tag(@PrimaryKey val id: String = newId(), val name: String, val color: String? = null)

@Entity(tableName = "task_tags", primaryKeys = ["task_id", "tag_id"], indices = [Index("tag_id")],
    foreignKeys = [ForeignKey(Task::class, ["id"], ["task_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Tag::class, ["id"], ["tag_id"], onDelete = ForeignKey.CASCADE)])
data class TaskTag(val task_id: String, val tag_id: String)

@Entity(tableName = "voice_requests")
data class VoiceRequest(
    @PrimaryKey val id: String = newId(), val local_audio_dir: String? = null, val transcript: String? = null,
    val processing_status: String, val provider: String? = null, val error_code: String? = null,
    val error_message: String? = null, val attempt_count: Int = 0, val created_at: Long = System.currentTimeMillis(),
    val processed_at: Long? = null, val retain_audio: Boolean = false,
)

@Entity(tableName = "voice_segments", indices = [Index(value = ["request_id", "segment_index"], unique = true)],
    foreignKeys = [ForeignKey(VoiceRequest::class, ["id"], ["request_id"], onDelete = ForeignKey.CASCADE)])
data class Segment(
    @PrimaryKey val id: String = newId(), val request_id: String, val segment_index: Int,
    val file_path: String, val sha256: String, val duration_ms: Long, val transcript: String? = null, val status: String,
)

@Entity(tableName = "extraction_results", indices = [Index("request_id")],
    foreignKeys = [ForeignKey(VoiceRequest::class, ["id"], ["request_id"], onDelete = ForeignKey.CASCADE)])
data class Extraction(
    @PrimaryKey val id: String = newId(), val request_id: String, val validated_json: String,
    val status: String, val created_at: Long = System.currentTimeMillis(), val committed_at: Long? = null,
)

@Entity(tableName = "task_history", indices = [Index("task_id")])
data class History(
    @PrimaryKey val id: String = newId(), val task_id: String, val action: String,
    val old_value: String?, val new_value: String?, val created_at: Long = System.currentTimeMillis(),
)

@Entity(tableName = "app_settings")
data class Setting(@PrimaryKey val key: String, val value: String, val updated_at: Long = System.currentTimeMillis())

@Database(entities = [Project::class, Alias::class, Section::class, Task::class, Subtask::class, Reminder::class, Tag::class,
    TaskTag::class, VoiceRequest::class, Segment::class, Extraction::class, History::class, Setting::class, Notebook::class, Note::class],
    version = 3, exportSchema = true)
abstract class Store : RoomDatabase() {
    abstract fun records(): Records
    abstract fun notes(): Notes
    abstract fun voice(): VoiceDao
}

fun Context.db(): Store = (applicationContext as ProjectManagerApp).store

data class StorageStats(
    val dbBytes: Long,
    val walBytes: Long,
    val backupBytes: Long,
    val speechCacheBytes: Long,
    val legacySpeechBytes: Long,
) {
    val reclaimableSpeechBytes: Long get() = speechCacheBytes + legacySpeechBytes
    val totalManagedBytes: Long get() = dbBytes + walBytes + backupBytes + reclaimableSpeechBytes
}

object AppStorage {
    internal fun dbTotalBytes(context: Context): Long {
        val db = context.getDatabasePath("projectmanager.db")
        return fileLen(db) + fileLen(File("${db.path}-wal")) + fileLen(File("${db.path}-shm"))
    }

    private fun fileLen(file: File): Long = if (file.isFile) file.length() else 0L

    private fun dirLen(dir: File): Long =
        if (!dir.isDirectory) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    suspend fun measure(context: Context): StorageStats = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val db = app.getDatabasePath("projectmanager.db")
        val wal = File("${db.path}-wal")
        val shm = File("${db.path}-shm")
        val backups = File(app.filesDir, "backups")
        StorageStats(
            dbBytes = fileLen(db),
            walBytes = fileLen(wal) + fileLen(shm),
            backupBytes = dirLen(backups),
            speechCacheBytes = PersianModel.cachedModelBytes(app),
            legacySpeechBytes = PersianModel.legacyModelBytes(app),
        )
    }

    suspend fun cleanAndCompact(context: Context, store: Store): Long = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val speechFreed = PersianModel.clearExtractedCache(app, includeVosk = true)
        val backupsFreed = Backup.pruneAutoBackups(app, keepLatest = 1)
        val dbFreed = store.compactStorage(forceVacuum = true)
        speechFreed + backupsFreed + dbFreed
    }
}

suspend fun Store.compactStorage(forceVacuum: Boolean = false): Long = withContext(Dispatchers.IO) {
    if (inTransaction()) return@withContext 0L
    val db = openHelper.writableDatabase
    val dbFile = db.path?.takeIf { it.isNotBlank() && it != ":memory:" }?.let(::File)
    fun measureDb(): Long = if (dbFile == null) 0L else {
        (if (dbFile.isFile) dbFile.length() else 0L) +
            (if (File("${dbFile.path}-wal").isFile) File("${dbFile.path}-wal").length() else 0L)
    }
    val before = measureDb()
    runCatching {
        db.query("PRAGMA journal_size_limit = 2097152").use { it.moveToFirst() }
        db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        val pageCount = db.query("PRAGMA page_count").use { if (it.moveToFirst()) it.getLong(0) else 0L }
        val freeCount = db.query("PRAGMA freelist_count").use { if (it.moveToFirst()) it.getLong(0) else 0L }
        if ((forceVacuum && freeCount > 0L) || freeCount > 64L || (pageCount > 0L && freeCount * 4L >= pageCount)) {
            db.execSQL("VACUUM")
            db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
        }
    }
    val after = measureDb()
    (before - after).coerceAtLeast(0L)
}
