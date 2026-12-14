package ir.projectmanager

/** Built once per task snapshot, not per row or keystroke. */
internal class TaskIndex(all: List<Task>, sections: List<Section>, showArchived: Boolean) {
    private val archived = sections.filter { it.archived }.mapTo(hashSetOf()) { it.id }
    val active = all.filter { it.deleted_at == null && (showArchived || it.section_id !in archived) }
    val open = active.filter { !it.is_completed && it.status != "ARCHIVED" && it.section_id !in archived }
    val counts = open.groupingBy { it.project_id }.eachCount()
    val days = open.mapTo(hashSetOf()) { it.due_date }
    val unscheduled = open.count { it.due_date == null }
    fun searchKeys(projects: Map<String,Project>, sections: Map<String,Section>) = active.map {
        Persian.key(listOfNotNull(it.title,it.description,projects[it.project_id]?.name,projects[it.project_id]?.displayName,sections[it.section_id]?.name).joinToString(" "))
    }
    fun search(keys: List<String>, text: String): List<Task> {
        val key = Persian.key(text)
        return if (key.isEmpty()) active else active.filterIndexed { i,_ -> keys[i].contains(key) }
    }
}
