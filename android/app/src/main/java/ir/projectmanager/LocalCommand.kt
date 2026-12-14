package ir.projectmanager

import androidx.room.withTransaction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Commands always bypass automatic creation. The user must choose a particular live row. */
internal data class LocalCommand(val intent: String, val target: String = "", val date: LocalDate? = null, val priority: String? = null) {
    fun matches(tasks: List<Task>): List<Task> {
        val open = tasks.filter { !it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }
        if (intent == "query_tasks") return open.filter { it.due_date == date?.toString() }
        if (target.isBlank()) return emptyList()
        val key = Persian.key(target)
        return open.filter { Persian.key(it.title).contains(key) }.sortedBy { Persian.key(it.title) != key }
    }

    companion object {
        private val done = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:انجام شده|تکمیل شده) (?:علامت )?(?:بزن|کن)")
        private val deletion = Regex("(?:کار |تسک )?(.+?) (?:رو |را )حذف کن")
        private val importance = Regex("(?:کار |تسک )?(.+?) (?:رو |را )(?:با اولویت )?(فوری|مهم|معمولی|کم اهمیت) کن")
        private val move = Regex("(?:مهلت|موعد|تاریخ) (.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن) (?:به |برای )?(.+)")
        private val query = Regex("(.+?) (?:چه کارهایی|چه کارایی|چه کارها|چی|چه کار) دارم")
        private val unnamed = Regex(".*پروژه (?:جدیدم|جدید|نامشخص|نامعلوم) (?:یه |یک )?(?:کار|تسک) (?:ثبت|اضافه) کن")
        fun parse(input: String,today: LocalDate): LocalCommand? {
            val text = Persian.normalize(input).trimEnd('.','!','?').trim().removePrefix("لطفا ")
            // Reported questions/imperatives belong to the call, not to the task database.
            val delete = deletion.matchEntire(text)
            val priorityEdit = importance.matchEntire(text)
            if (delete != null || priorityEdit != null ||
                ((query.matches(text) || done.matches(text)) && !text.startsWith("کار ") && !text.startsWith("تسک "))) {
                val speech = Communication(input)
                speech.protect(input)
                if (speech.hasContent) return null
            }
            if (delete != null) return LocalCommand("delete_task",delete.groupValues[1])
            if (priorityEdit != null) {
                val (target,level) = priorityEdit.destructured
                val priority = when(level) {
                    "فوری" -> "urgent"
                    "مهم" -> "high"
                    "کم اهمیت" -> "low"
                    else -> "normal"
                }
                return LocalCommand("update_priority",target,priority=priority)
            }
            if (unnamed.matches(text)) return LocalCommand("needs_clarification")
            done.matchEntire(text)?.let { return LocalCommand("complete_task",it.groupValues[1]) }
            val update = move.matchEntire(text)
            val day = update?.groupValues?.get(2) ?: query.matchEntire(text)?.groupValues?.get(1) ?: return null
            val hint = RelativeDates.resolve(day,today)
            if (hint.day == null || hint.through != null) return LocalCommand("needs_clarification")
            return if (update == null) LocalCommand("query_tasks",date = hint.day)
                else LocalCommand("update_task",update.groupValues[1],hint.day)
        }
    }
}

internal suspend fun Store.confirmCommand(command: LocalCommand,selected: Task) = withTransaction {
    val dao = records()
    val current = requireNotNull(dao.task(selected.id))
    require(current == selected && command.matches(listOf(current)).isNotEmpty())
    when (command.intent) {
        "delete_task" -> dao.trash(current.id,true)
        "update_priority" -> {
            val priority = requireNotNull(command.priority)
            require(priority in listOf("urgent","high","normal","low"))
            dao.save(current.copy(priority=priority),dao.steps(current.id),dao.labels(current.id))
        }
        "complete_task" -> dao.setCompleted(current.id,true)
        "update_task" -> {
            val day = requireNotNull(command.date)
            val utc = current.due_time?.let { day.atTime(LocalTime.parse(it)).atZone(ZoneId.of(current.timezone)).toInstant().toEpochMilli() }
            dao.save(current.copy(due_date = day.toString(),due_at_utc = utc,
                occurrence_date = current.series_id?.let { day.toString() }),dao.steps(current.id),dao.labels(current.id))
        }
        else -> error("Not an edit")
    }
}
