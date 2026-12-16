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
        val loose = Persian.looseKey(target)
        val exact = open.filter { Persian.key(it.title) == key }
        if (exact.isNotEmpty()) return exact
        val sub = open.filter { Persian.key(it.title).contains(key) || Persian.looseKey(it.title).contains(loose) }
        if (sub.isNotEmpty()) return sub.sortedBy { Persian.looseKey(it.title) != loose }
        val tokens = target.split(' ').map(Persian::looseKey).filter { it.length >= 2 }
        if (tokens.size >= 2) {
            return open.filter { task ->
                val titleWords = task.title.split(' ').map(Persian::looseKey)
                val titleLoose = Persian.looseKey(task.title)
                tokens.all { tok -> titleWords.any { it == tok } || (tok.length >= 3 && titleLoose.contains(tok)) }
            }
        }
        return emptyList()
    }

    companion object {
        private val done = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:انجام شده|تکمیل شده) (?:علامت )?(?:بزن|کن)|(?:کار |تسک )(.+?) (?:رو |را )?(?:انجام دادم|تکمیل کردم|ببند)|(?:کار |تسک )(.+?) (?:انجام|تکمیل|تموم|تمام) شد|تیک (?:کار |تسک )?(.+?) (?:رو |را )?بزن|(?:کار |تسک )(.+?) (?:رو |را )?خط بزن")
        private val deletion = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف|پاک) کن|(?:کار |تسک )?(.+?) (?:رو |را )?بنداز (?:توی |تو )?سطل|(?:کار |تسک )(.+?) (?:رو |را )?(?:لغو|کنسل) کن")
        private val importance = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:با اولویت |بذار روی اولویت |ببر روی اولویت |اولویت )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم) (?:کن|بذار|قرار بده)|اولویت (?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار روی |ببر روی |تغییر بده به |بکن )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم)")
        private val move = Regex("(?:مهلت|موعد|تاریخ|زمان|ساعت) (?:کار |تسک )?(.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن|تغییر بده|عوض کن|ببر) (?:به |برای |روی )?(.+)|(?:کار |تسک )(.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن|ببر) (?:به |برای |روی )?(.+)")
        private val query = Regex("(.+?) (?:چه کارهایی|چه کارایی|چه کارها|چه کاری|چی|چه کار) دارم|(?:کارهای|کارای|برنامهٔ|برنامه‌ی|برنامه|فهرست کارهای|لیست کارهای) (.+?)(?: رو نشون بده| چیه| چیاست)?")
        private val unnamed = Regex(".*پروژه (?:جدیدم|جدید|نامشخص|نامعلوم) (?:یه |یک )?(?:کار|تسک) (?:ثبت|اضافه) کن")
        private fun firstNonEmpty(vararg values: String) = values.firstOrNull { it.isNotBlank() }.orEmpty()
        fun parse(input: String,today: LocalDate,prefs: Map<String,String> = emptyMap()): LocalCommand? {
            val text = Persian.normalize(input).trimEnd('.','!','?','؟').trim().removePrefix("لطفا ")
            // Reported questions/imperatives belong to the call, not to the task database.
            val delete = deletion.matchEntire(text)
            val priorityEdit = importance.matchEntire(text)
            if (delete != null || priorityEdit != null ||
                ((query.matches(text) || done.matches(text)) && !text.startsWith("کار ") && !text.startsWith("تسک "))) {
                val speech = Communication(input)
                speech.protect(input)
                if (speech.hasContent) return null
            }
            if (delete != null) return LocalCommand("delete_task",firstNonEmpty(delete.groupValues[1],delete.groupValues[2],delete.groupValues[3]))
            if (priorityEdit != null) {
                val target = firstNonEmpty(priorityEdit.groupValues[1],priorityEdit.groupValues[3])
                val level = firstNonEmpty(priorityEdit.groupValues[2],priorityEdit.groupValues[4])
                val priority = when(level) {
                    "فوری" -> "urgent"
                    "مهم","بالا" -> "high"
                    "کم اهمیت","پایین","کم" -> "low"
                    else -> "normal"
                }
                return LocalCommand("update_priority",target,priority=priority)
            }
            if (unnamed.matches(text)) return LocalCommand("needs_clarification")
            done.matchEntire(text)?.let {
                return LocalCommand("complete_task",firstNonEmpty(it.groupValues[1],it.groupValues[2],it.groupValues[3],it.groupValues[4],it.groupValues[5]))
            }
            val update = move.matchEntire(text)
            val qMatch = query.matchEntire(text)
            val moveTarget = update?.let { firstNonEmpty(it.groupValues[1], it.groupValues[3]) }
            val day = update?.let { firstNonEmpty(it.groupValues[2], it.groupValues[4]) } ?: qMatch?.let { firstNonEmpty(it.groupValues[1],it.groupValues[2]) } ?: return null
            if (update != null && moveTarget != null) {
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
                    return LocalCommand("update_task",moveTarget,newDay.day,time=time)
                }
            }
            val hint = RelativeDates.resolve(day,today)
            if (hint.day == null || hint.through != null) return LocalCommand("needs_clarification")
            return if (update == null || moveTarget == null) LocalCommand("query_tasks",date = hint.day)
                else LocalCommand("update_task",moveTarget,hint.day)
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
            val settings = listOf("clock.default","automatic","alsoDue","undated").associateWith { dao.setting(it).orEmpty() }.filterValues(String::isNotBlank)
            val time = command.time ?: current.due_time?.let(LocalTime::parse)
                ?: if (settings["undated"] == "on") DayParts.fallback(day,local.toLocalDate(),local.toLocalTime(),DayParts.clock(settings,"default")) else null
            val utc = time?.let { day.atTime(it).atZone(zone).toInstant().toEpochMilli() }
            val offsets = if (time != null && (current.due_time == null || command.time != null && dao.reminders(current.id).isEmpty()))
                DayParts.offsets(settings,emptyList()) else null
            dao.save(current.copy(due_date = day.toString(),due_time = time?.toString(),due_at_utc = utc,
                occurrence_date = current.series_id?.let { day.toString() }),dao.steps(current.id),dao.labels(current.id),offsets)
        }
        else -> error("Not an edit")
    }
}
