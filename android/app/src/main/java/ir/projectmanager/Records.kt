package ir.projectmanager

import androidx.room.*
import kotlinx.coroutines.flow.Flow

class StaleTask : IllegalStateException()
class StaleCaptureDraft : IllegalStateException()

@Dao
abstract class Records {
    @Query("SELECT value FROM app_settings WHERE `key`='capture.draft'")
    abstract fun draftText(): Flow<String?>
    @Query("SELECT * FROM app_settings WHERE `key`='capture.draft'")
    abstract fun draftSnapshot(): Flow<Setting?>
    @Query("SELECT * FROM app_settings WHERE `key`='capture.draft'")
    protected abstract suspend fun currentDraft(): Setting?

    @Transaction
    open suspend fun writeDraft(previous: Setting?, text: String): Setting {
        require(text.isNotBlank())
        if (currentDraft() != previous) throw StaleCaptureDraft()
        val next = Setting("capture.draft",text, maxOf(System.currentTimeMillis(), (previous?.updated_at ?: 0L) + 1L))
        storeSettings(listOf(next))
        return next
    }

    // Commit, discard and blank-input cleanup must not consume a newer revision.
    @Query("DELETE FROM app_settings WHERE `key`='capture.draft' AND value=:text AND updated_at=:revision")
    abstract suspend fun consumeDraft(text: String, revision: Long): Int
    // Only a full database replacement deliberately discards every local draft.
    @Query("DELETE FROM app_settings WHERE `key`='capture.draft'")
    abstract suspend fun forgetDraft()
    @Query("SELECT * FROM app_settings WHERE `key`!='capture.draft'")
    abstract fun preferences(): Flow<List<Setting>>
    @Query("SELECT * FROM project_aliases")
    abstract fun vocabulary(): Flow<List<Alias>>
    @Upsert abstract suspend fun storeSettings(values: List<Setting>)
    @Query("SELECT value FROM app_settings WHERE `key` = :name")
    abstract suspend fun setting(name: String): String?
    @Query("DELETE FROM tasks WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff")
    abstract suspend fun purgeExpiredTasks(cutoff: Long)
    @Query("DELETE FROM tasks WHERE id=:id AND deleted_at IS NOT NULL")
    abstract suspend fun purgeTask(id: String): Int
    @Query("DELETE FROM tasks WHERE deleted_at IS NOT NULL")
    abstract suspend fun purgeAllTrashedTasks(): Int
    @Query("DELETE FROM projects WHERE deleted_at IS NOT NULL AND NOT EXISTS (SELECT 1 FROM tasks WHERE project_id=projects.id)")
    abstract suspend fun purgeOrphanProjects()
    @Query("DELETE FROM task_history WHERE task_id NOT IN (SELECT id FROM tasks)")
    abstract suspend fun purgeOrphanHistory()
    @Query("DELETE FROM task_history WHERE created_at < :cutoff AND id NOT IN (SELECT id FROM task_history ORDER BY created_at DESC LIMIT 500)")
    abstract suspend fun trimOldHistory(cutoff: Long)
    @Transaction
    open suspend fun emptyTrash(): Int {
        val removed = purgeAllTrashedTasks()
        purgeOrphanProjects()
        purgeOrphanHistory()
        return removed
    }
    @Transaction
    open suspend fun deleteFromTrash(id: String): Int {
        val removed = purgeTask(id)
        purgeOrphanProjects()
        purgeOrphanHistory()
        return removed
    }
    @Query("SELECT COUNT(*) FROM tasks WHERE deleted_at IS NULL AND is_completed=0 AND status!='ARCHIVED' AND due_date < :day AND NOT EXISTS (SELECT 1 FROM sections s WHERE s.id=tasks.section_id AND s.archived=1)")
    abstract suspend fun overdue(day: String): Int
    @Query("UPDATE tasks SET timezone=:zone, updated_at=:now WHERE is_completed=0 AND (due_date IS NULL OR due_time IS NULL) AND timezone!=:zone")
    protected abstract suspend fun updateUntimedZone(zone: String, now: Long)
    @Query("SELECT * FROM tasks WHERE deleted_at IS NULL AND is_completed=0 AND due_date IS NOT NULL AND due_time IS NOT NULL")
    protected abstract suspend fun timedTasks(): List<Task>

    @Transaction
    open suspend fun configure(theme: String, zone: String, digest: Boolean, displayName: String) {
        val newZone = java.time.ZoneId.of(zone)
        if ((setting("timezone") ?: "Asia/Tehran") != zone) {
            // A time added later must not inherit the previous preference.
            updateUntimedZone(zone,System.currentTimeMillis())
            for (task in timedTasks()) {
                val utc = java.time.LocalDate.parse(task.due_date).atTime(java.time.LocalTime.parse(task.due_time))
                    .atZone(newZone).toInstant().toEpochMilli()
                val updated = task.copy(timezone = zone, due_at_utc = utc, updated_at = System.currentTimeMillis())
                writeTask(updated)
                // A snooze is an absolute instant. Only floating lead times follow the wall clock.
                val current = reminders(task.id)
                clearReminders(task.id)
                addReminders(current.map { row ->
                    val minutes = row.offset_minutes
                    if (minutes == null || row.reminder_type == "snoozed" ||
                        task.due_at_utc?.plus(minutes * 60000L) != row.reminder_at_utc) row
                    else row.copy(id = newId(),reminder_at_utc = utc + minutes * 60000L)
                })
            }
        }
        storeSettings(listOf(Setting("theme",theme), Setting("timezone",zone), Setting("digest",digest.toString()),Setting("name",displayName)))
    }

    @Query("SELECT * FROM projects WHERE deleted_at IS NULL ORDER BY is_archived, name")
    abstract fun projects(): Flow<List<Project>>
    @Query("SELECT * FROM tasks ORDER BY is_completed, due_date IS NULL, due_date, due_time, created_at DESC")
    abstract fun tasksIncludingTrash(): Flow<List<Task>>
    @Query("SELECT * FROM tasks WHERE id=:id")
    abstract suspend fun task(id: String): Task?
    @Query("SELECT * FROM projects WHERE id=:id AND deleted_at IS NULL")
    abstract suspend fun project(id: String): Project?
    @Query("SELECT * FROM project_aliases WHERE project_id=:id")
    abstract suspend fun aliases(id: String): List<Alias>
    @Query("SELECT * FROM subtasks WHERE task_id=:id AND deleted_at IS NULL ORDER BY position")
    abstract suspend fun steps(id: String): List<Subtask>
    @Query("SELECT tags.name FROM tags JOIN task_tags ON tag_id=tags.id WHERE task_id=:id")
    abstract suspend fun labels(id: String): List<String>
    @Query("SELECT id FROM tags WHERE name=:name")
    abstract suspend fun tagId(name: String): String?
    @Query("DELETE FROM task_tags WHERE task_id=:id")
    protected abstract suspend fun unlinkTags(id: String)
    @Query("DELETE FROM project_aliases WHERE project_id=:id")
    protected abstract suspend fun clearAliases(id: String)
    @Query("UPDATE projects SET is_default=0,updated_at=:now WHERE is_default=1")
    protected abstract suspend fun resetDefault(now: Long)
    @Query("UPDATE tasks SET project_id=:destination,section_id=NULL,updated_at=:now WHERE project_id=:id AND deleted_at IS NULL")
    protected abstract suspend fun move(id: String, destination: String, now: Long)
    @Query("UPDATE tasks SET project_id=NULL,section_id=NULL,updated_at=:now WHERE project_id=:id AND deleted_at IS NULL")
    protected abstract suspend fun moveTasksToInbox(id: String, now: Long)
    @Query("UPDATE tasks SET deleted_at=:now,updated_at=:now WHERE project_id=:id AND deleted_at IS NULL")
    protected abstract suspend fun trashTasks(id: String, now: Long)
    @Upsert protected abstract suspend fun writeProject(project: Project)
    @Insert protected abstract suspend fun addAliases(items: List<Alias>)
    @Upsert protected abstract suspend fun writeTask(task: Task)
    @Upsert protected abstract suspend fun writeSteps(steps: List<Subtask>)
    @Insert protected abstract suspend fun addTag(tag: Tag)
    @Insert protected abstract suspend fun link(tag: TaskTag)
    @Insert protected abstract suspend fun log(history: History)

    @Query("UPDATE reminders SET reminder_at_utc=:next, reminder_type='snoozed', created_at=:now WHERE id=:id AND reminder_at_utc=:previous AND is_enabled=1")
    abstract suspend fun snooze(id: String, previous: Long, next: Long, now: Long = System.currentTimeMillis()): Int
    @Query("SELECT * FROM reminders WHERE task_id=:id")
    abstract suspend fun reminders(id: String): List<Reminder>
    @Query("DELETE FROM reminders WHERE task_id=:id")
    protected abstract suspend fun clearReminders(id: String)
    @Insert protected abstract suspend fun addReminders(rows: List<Reminder>)
    @Query("SELECT r.* FROM reminders r INNER JOIN tasks t ON t.id=r.task_id WHERE r.is_enabled=1 AND t.is_completed=0 AND t.deleted_at IS NULL AND t.status!='ARCHIVED' AND NOT EXISTS (SELECT 1 FROM sections s WHERE s.id=t.section_id AND s.archived=1)")
    abstract suspend fun activeReminders(): List<Reminder>
    @Query("SELECT r.* FROM reminders r INNER JOIN tasks t ON t.id=r.task_id WHERE r.is_enabled=1 AND t.is_completed=0 AND t.deleted_at IS NULL AND t.status!='ARCHIVED' AND NOT EXISTS (SELECT 1 FROM sections s WHERE s.id=t.section_id AND s.archived=1)")
    abstract fun alarms(): Flow<List<Reminder>>
    @Query("SELECT * FROM tasks WHERE series_id=:series AND occurrence_date=:date LIMIT 1")
    protected abstract suspend fun occurrence(series: String, date: String): Task?

    @Transaction
    open suspend fun replaceReminders(task: Task, offsets: List<Int>, retained: List<Reminder> = emptyList()) {
        val existing = retained.associateBy { it.offset_minutes }
        clearReminders(task.id)
        val due = task.due_at_utc ?: return
        addReminders(offsets.distinct().map { offset ->
            val targetAt = due + offset * 60_000L
            existing[offset] ?: Reminder(
                task_id = task.id,
                reminder_at_utc = targetAt,
                reminder_type = if (offset == 0) "at_time" else "before",
                offset_minutes = offset,
            )
        })
    }

    @Transaction
    open suspend fun saveProject(p: Project, aliases: List<Alias>) {
        require(p.name.isNotBlank() && aliases.all { it.project_id == p.id })
        val now = System.currentTimeMillis()
        val default = p.is_default && !p.is_archived
        if (default) resetDefault(now)
        writeProject(p.copy(name = p.name.trim(), is_default = default, updated_at = now))
        clearAliases(p.id)
        addAliases(aliases.filter { it.normalized_key.isNotEmpty() }.distinctBy { it.normalized_key })
    }

    @Transaction
    open suspend fun removeProject(id: String, destination: String?) {
        val source = requireNotNull(project(id))
        val now = System.currentTimeMillis()
        if (destination == null) trashTasks(id, now) else {
            require(destination != id && project(destination)?.is_archived == false)
            move(id, destination, now)
        }
        writeProject(source.copy(is_default = false, deleted_at = now, updated_at = now))
    }

    @Transaction
    open suspend fun deleteProjectKeepingTasks(id: String) {
        val source = requireNotNull(project(id))
        val now = System.currentTimeMillis()
        moveTasksToInbox(id, now)
        writeProject(source.copy(is_default = false, deleted_at = now, updated_at = now))
    }

    @Transaction
    open suspend fun save(item: Task, children: List<Subtask>, tags: List<String>, offsets: List<Int>? = null) {
        require(item.title.isNotBlank() && children.all { it.task_id == item.id })
        require(item.project_id == null || project(item.project_id) != null)
        val now = System.currentTimeMillis()
        if (item.section_id != null) require(section(item.section_id)?.project_id == item.project_id && item.project_id != null)
        val old = task(item.id)
        val state = when {
            item.is_completed -> "COMPLETED"
            item.status in listOf("IN_PROGRESS", "WAITING", "ARCHIVED") -> item.status
            item.project_id == null && item.due_date == null -> "INBOX"
            else -> "NEXT"
        }
        writeTask(item.copy(title = item.title.trim(), status = state, updated_at = now,
            completed_at = if (item.is_completed) item.completed_at ?: now else null))
        val keep = children.filter { it.title.isNotBlank() }
        val removed = steps(item.id).filter { previous -> keep.none { it.id == previous.id } }
        writeSteps(removed.map { it.copy(deleted_at = now, updated_at = now) } +
            keep.mapIndexed { index, step -> step.copy(position = index, updated_at = now) })
        unlinkTags(item.id)
        for (name in tags.map(Persian::normalize).filter(String::isNotBlank).distinct()) {
            val tag = tagId(name) ?: Tag(name = name).also { addTag(it) }.id
            link(TaskTag(item.id, tag))
        }
        // A snooze changes the firing time, not the user's configured offsets.
        val existing = reminders(item.id)
        val existingMinutes = existing.mapNotNull { it.offset_minutes }
        val minutes = offsets ?: existingMinutes
        if (old?.due_at_utc != item.due_at_utc || minutes.toSet() != existingMinutes.toSet()) {
            replaceReminders(item, minutes, if (old?.due_at_utc == item.due_at_utc) existing else emptyList())
        }
        if (item.is_completed && old?.is_completed != true && item.recurrence_rule != null && item.due_date != null && item.series_id != null) {
            val following = Recurrence.next(java.time.LocalDate.parse(item.due_date),item.recurrence_rule)
            if (following != null && occurrence(item.series_id, following.first.toString()) == null) {
                val date = following.first
                val utc = item.due_time?.let { date.atTime(java.time.LocalTime.parse(it)).atZone(java.time.ZoneId.of(item.timezone)).toInstant().toEpochMilli() }
                val next = item.copy(id = newId(), is_completed = false, completed_at = null, status = "NEXT", due_date = date.toString(),
                    recurrence_rule = following.second, occurrence_date = date.toString(), due_at_utc = utc, created_at = now,
                    updated_at = now, dedupe_key = null)
                save(next, keep.map { it.copy(id = newId(), task_id = next.id, is_completed = false) },tags,minutes)
            }
        }
        log(History(task_id = item.id, action = if (old == null) "create" else "edit", old_value = old?.status, new_value = state))
    }

    // A notification, restore or second editor may have changed the row under this dialog.
    @Transaction
    open suspend fun commitEditor(original: Task, edited: Task?, children: List<Subtask>, tags: List<String>, offsets: List<Int>) {
        if (original.deleted_at != null || task(original.id) != original) throw StaleTask()
        if (edited == null) trash(original.id,true) else {
            require(edited.id == original.id)
            save(edited,children,tags,offsets)
        }
    }

    @Transaction
    open suspend fun setCompleted(id: String, done: Boolean) {
        val current = task(id) ?: return
        if (current.is_completed == done || current.deleted_at != null) return
        save(current.copy(is_completed = done), steps(id), labels(id))
    }

    @Transaction
    open suspend fun trash(id: String, deleted: Boolean) {
        val current = task(id) ?: return
        val now = System.currentTimeMillis()
        val projectId = current.project_id?.takeIf { project(it) != null }
        writeTask(current.copy(project_id = projectId,section_id = current.section_id.takeIf { projectId != null }, deleted_at = if (deleted) now else null, updated_at = now))
        log(History(task_id = id, action = if (deleted) "trash" else "restore", old_value = null, new_value = null))
    }
    @Query("SELECT * FROM sections ORDER BY position,name")
    abstract fun sections(): Flow<List<Section>>
    @Query("SELECT * FROM sections WHERE project_id=:owner ORDER BY position,name")
    abstract suspend fun sectionsOf(owner: String): List<Section>
    @Query("SELECT * FROM sections WHERE id=:id")
    abstract suspend fun section(id: String): Section?
    @Query("SELECT * FROM tasks WHERE section_id=:id")
    abstract suspend fun members(id: String): List<Task>
    @Upsert protected abstract suspend fun writeSection(row: Section)
    @Query("DELETE FROM sections WHERE id=:id")
    abstract suspend fun removeSection(id: String)

    @Transaction
    open suspend fun saveSection(row: Section, duplicate: Boolean = false): Section {
        require(project(row.project_id)?.is_archived == false && Persian.key(row.name).isNotBlank())
        val others = sectionsOf(row.project_id)
        require(others.none { (duplicate || it.id != row.id) && Persian.key(it.name) == Persian.key(row.name) })
        val old = section(row.id)
        val append = duplicate || old?.project_id != row.project_id
        val result = row.copy(id = if (duplicate) newId() else row.id,name = row.name.trim(),
            position = if (append) (others.maxOfOrNull { it.position } ?: -1) + 1 else row.position,updated_at = System.currentTimeMillis())
        writeSection(result)
        if (old != null && append) for (task in members(old.id)) {
            if (!duplicate) writeTask(task.copy(project_id = result.project_id,updated_at = result.updated_at))
            else if (task.deleted_at == null) {
                val copy = task.copy(id = newId(),section_id = result.id,project_id = result.project_id,
                    series_id = task.series_id?.let { newId() },dedupe_key = null,parent_task_id = null,
                    created_at = result.updated_at,source_request_id = null,source_type = "manual")
                save(copy,steps(task.id).map { it.copy(id = newId(),task_id = copy.id) },labels(task.id),reminders(task.id).mapNotNull { it.offset_minutes })
            }
        }
        return result
    }

    @Transaction
    open suspend fun reorderSection(row: Section, delta: Int) {
        val list = sectionsOf(row.project_id).toMutableList()
        val from = list.indexOfFirst { it.id == row.id }
        if (from < 0 || from + delta !in list.indices) return
        list.add(from + delta,list.removeAt(from))
        list.forEachIndexed { i,s -> writeSection(s.copy(position = i,updated_at = System.currentTimeMillis())) }
    }
}
