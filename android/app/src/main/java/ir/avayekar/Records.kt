package ir.avayekar

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
abstract class Records {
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
    @Query("UPDATE tasks SET project_id=:destination,updated_at=:now WHERE project_id=:id AND deleted_at IS NULL")
    protected abstract suspend fun move(id: String, destination: String, now: Long)
    @Query("UPDATE tasks SET deleted_at=:now,updated_at=:now WHERE project_id=:id AND deleted_at IS NULL")
    protected abstract suspend fun trashTasks(id: String, now: Long)
    @Upsert protected abstract suspend fun writeProject(project: Project)
    @Insert protected abstract suspend fun addAliases(items: List<Alias>)
    @Upsert protected abstract suspend fun writeTask(task: Task)
    @Upsert protected abstract suspend fun writeSteps(steps: List<Subtask>)
    @Insert protected abstract suspend fun addTag(tag: Tag)
    @Insert protected abstract suspend fun link(tag: TaskTag)
    @Insert protected abstract suspend fun log(history: History)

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
    open suspend fun save(item: Task, children: List<Subtask>, tags: List<String>) {
        require(item.title.isNotBlank() && children.all { it.task_id == item.id })
        require(item.project_id == null || project(item.project_id) != null)
        val now = System.currentTimeMillis()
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
        log(History(task_id = item.id, action = if (old == null) "create" else "edit", old_value = old?.status, new_value = state))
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
        writeTask(current.copy(project_id = projectId, deleted_at = if (deleted) now else null, updated_at = now))
        log(History(task_id = id, action = if (deleted) "trash" else "restore", old_value = null, new_value = null))
    }
}
