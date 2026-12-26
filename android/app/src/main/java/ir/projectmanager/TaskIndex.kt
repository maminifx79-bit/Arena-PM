package ir.projectmanager

/** Built once per task snapshot, not per row or keystroke. */
internal class TaskIndex(all: List<Task>, sections: List<Section>, showArchived: Boolean) {
    private val archived = HashSet<String>(sections.size.coerceAtLeast(4)).apply {
        for (s in sections) if (s.archived) add(s.id)
    }
    val active: List<Task>
    val open: List<Task>
    val counts: Map<String?, Int>
    val days: Set<String?>
    val unscheduled: Int

    init {
        val activeList = ArrayList<Task>(all.size)
        val openList = ArrayList<Task>(all.size)
        val countMap = HashMap<String?, Int>()
        val daySet = HashSet<String?>()
        var undatedCount = 0
        for (t in all) {
            if (t.deleted_at != null) continue
            val isArchSec = t.section_id != null && t.section_id in archived
            if (!showArchived && isArchSec) continue
            activeList.add(t)
            if (!t.is_completed && t.status != "ARCHIVED" && !isArchSec) {
                openList.add(t)
                countMap[t.project_id] = (countMap[t.project_id] ?: 0) + 1
                daySet.add(t.due_date)
                if (t.due_date == null) undatedCount++
            }
        }
        active = activeList
        open = openList
        counts = countMap
        days = daySet
        unscheduled = undatedCount
    }

    fun searchKeys(projects: Map<String,Project>, sections: Map<String,Section>): List<String> {
        val result = ArrayList<String>(active.size)
        val sb = StringBuilder(96)
        for (t in active) {
            sb.setLength(0)
            sb.append(t.title)
            if (t.description.isNotEmpty()) sb.append(' ').append(t.description)
            val p = t.project_id?.let { projects[it] }
            if (p != null) {
                sb.append(' ').append(p.name)
                if (p.displayName != p.name) sb.append(' ').append(p.displayName)
            }
            val s = t.section_id?.let { sections[it] }
            if (s != null) sb.append(' ').append(s.name)
            result.add(Persian.key(sb.toString()))
        }
        return result
    }

    fun search(keys: List<String>, text: String): List<Task> {
        val key = Persian.key(text)
        if (key.isEmpty()) return active
        val result = ArrayList<Task>()
        val limit = minOf(active.size, keys.size)
        for (i in 0 until limit) {
            if (keys[i].contains(key)) result.add(active[i])
        }
        return result
    }
}
