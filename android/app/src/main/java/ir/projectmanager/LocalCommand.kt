package ir.projectmanager

import androidx.room.withTransaction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Commands always bypass automatic creation. The user must choose a particular live row. */
internal data class LocalCommand(val intent: String, val target: String = "", val date: LocalDate? = null, val priority: String? = null, val time: LocalTime? = null) {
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
        fun parse(input: String,today: LocalDate,prefs: Map<String,String> = emptyMap()): LocalCommand? {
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
            if (update != null) {
                // Keep a date-only move distinct from an explicit new time.
                val tail = Regex("^(.+?) +((?:${DayParts.phrase} +)?(?:${SpokenClock.expression}|${DayParts.phrase}))$").matchEntire(day)
                val newDay = tail?.let { RelativeDates.resolve(it.groupValues[1],today) }
                if (tail != null && newDay?.day != null && newDay.through == null) {
                    val whenText = tail.groupValues[2]
                    val time = if (DayParts.span.matches(whenText)) DayParts.clock(prefs,DayParts.key(whenText)) else {
                        val parsed = QuickParser.parse("فردا $whenText پیگیری",today,emptyList(),schedulePrefs=prefs).singleOrNull()
                        parsed?.takeIf { !it.defaultedTime && it.ambiguousHour == null && !it.needsReview }?.time
                            ?: return LocalCommand("needs_clarification")
                    }
                    return LocalCommand("update_task",update.groupValues[1],newDay.day,time=time)
                }
            }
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
            val zone = ZoneId.of(current.timezone)
            val local = java.time.ZonedDateTime.now(zone)
            val settings = listOf("clock.default","automatic","alsoDue").associateWith { dao.setting(it).orEmpty() }.filterValues(String::isNotBlank)
            val time = command.time ?: current.due_time?.let(LocalTime::parse)
                ?: DayParts.fallback(day,local.toLocalDate(),local.toLocalTime(),DayParts.clock(settings,"default"))
            val utc = day.atTime(time).atZone(zone).toInstant().toEpochMilli()
            val offsets = if (current.due_time == null || command.time != null && dao.reminders(current.id).isEmpty())
                DayParts.offsets(settings,emptyList()) else null
            dao.save(current.copy(due_date = day.toString(),due_time = time.toString(),due_at_utc = utc,
                occurrence_date = current.series_id?.let { day.toString() }),dao.steps(current.id),dao.labels(current.id),offsets)
        }
        else -> error("Not an edit")
    }
}
