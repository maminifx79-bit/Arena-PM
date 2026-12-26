package ir.projectmanager

/** Whole titles keep space-insensitive equality. Otherwise use Jaccard >= 0.8
 * over distinct normalized words, only among open tasks in the same scope. */
internal class DuplicateIndex(tasks: List<Task>) {
    private class Title(value: String) {
        val key = Persian.key(value)
        val words = Persian.normalize(value).split(' ').filter { word -> word.any(Char::isLetterOrDigit) }.toSet()
        fun matches(other: Title): Boolean {
            if (key == other.key) return true
            val a = words.size
            val b = other.words.size
            if (minOf(a,b)*5 < maxOf(a,b)*4) return false
            val common = words.count { it in other.words }
            return common > 0 && 5*common >= 4*(a+b-common)
        }
    }
    private val groups = HashMap<Pair<String?,String?>,MutableList<Title>>()
    init {
        for (task in tasks) if (!task.is_completed && task.deleted_at == null) {
            groups.getOrPut(task.project_id to task.due_date) { mutableListOf() }.add(Title(task.title))
        }
    }
    fun addIfDistinct(project: String?, day: String?, title: String): Boolean {
        val group = groups.getOrPut(project to day) { mutableListOf() }
        val value = Title(title)
        if (group.any { it.matches(value) }) return false
        return group.add(value)
    }
    fun contains(project: String?, day: String?, title: String): Boolean {
        val candidates = groups[project to day] ?: return false
        val value = Title(title)
        return candidates.any { it.matches(value) }
    }
    private fun matches(project: String?, day: String?, title: String, seen: MutableMap<Pair<String?,String?>,MutableList<Title>>): Boolean {
        val value = Title(title)
        val key = project to day
        val existing = groups[key]
        if (existing != null && existing.any { it.matches(value) }) return false
        val batch = seen.getOrPut(key) { mutableListOf() }
        if (batch.any { it.matches(value) }) return false
        batch.add(value)
        return true
    }
    internal fun newBatchChecker(): BatchChecker = BatchChecker(this)
    internal class BatchChecker(private val base: DuplicateIndex) {
        private val seen = HashMap<Pair<String?,String?>,MutableList<Title>>()
        fun addIfDistinct(project: String?, day: String?, title: String): Boolean = base.matches(project, day, title, seen)
    }
}
