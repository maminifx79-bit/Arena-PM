package ir.projectmanager

import androidx.room.withTransaction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first

/** Commands always bypass automatic creation. The user must choose a particular live row. */
internal data class LocalCommand(
    val intent: String,
    val target: String = "",
    val date: LocalDate? = null,
    val priority: String? = null,
    val time: LocalTime? = null,
    val newTitle: String? = null,
    val newDescription: String? = null,
    val destinationProject: String? = null,
    val destinationSection: String? = null,
    val clearProject: Boolean = false,
    val clearDate: Boolean = false,
    val clearTime: Boolean = false,
    val projectTarget: String? = null,
    val newProjectName: String? = null,
    val keepTasksOnDelete: Boolean = true,
    val destinationProjectId: String? = null,
    val destinationSectionId: String? = null,
) {
    val isProjectCommand: Boolean
        get() = intent in setOf(
            "create_project", "rename_project", "archive_project",
            "unarchive_project", "delete_project"
        )

    fun matches(tasks: List<Task>): List<Task> {
        if (isProjectCommand) return emptyList()
        val pool = if (intent == "reopen_task") {
            tasks.filter { it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }
        } else {
            tasks.filter { !it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }
        }
        if (intent == "query_tasks") return pool.filter { it.due_date == date?.toString() }
        if (target.isBlank()) return emptyList()
        val key = Persian.key(target)
        val loose = Persian.looseKey(target)
        val exact = pool.filter { Persian.key(it.title) == key }
        if (exact.isNotEmpty()) return exact
        val sub = pool.filter { Persian.key(it.title).contains(key) || Persian.looseKey(it.title).contains(loose) }
        if (sub.isNotEmpty()) return sub.sortedBy { Persian.looseKey(it.title) != loose }
        val tokens = target.split(' ').map(Persian::looseKey).filter { it.length >= 2 }
        if (tokens.size >= 2) {
            val allTokens = pool.filter { task ->
                val titleWords = task.title.split(' ').map(Persian::looseKey)
                val titleLoose = Persian.looseKey(task.title)
                tokens.all { tok -> titleWords.any { it == tok } || (tok.length >= 3 && titleLoose.contains(tok)) }
            }
            if (allTokens.isNotEmpty()) return allTokens
        }
        // Fuzzy fallback for slight voice/ASR misspellings
        val queryWords = target.split(' ').map { it.trim() }.filter { it.length >= 2 }
        if (queryWords.isEmpty()) return emptyList()
        return pool.mapNotNull { task ->
            val titleWords = task.title.split(' ').map { it.trim() }.filter { it.length >= 2 }
            if (titleWords.isEmpty()) return@mapNotNull null
            val matchedScore = queryWords.sumOf { qw ->
                titleWords.maxOf { tw ->
                    val sim = AdaptiveMemory.similarity(qw, tw)
                    if (sim >= 0.72) sim else 0.0
                }
            } / queryWords.size.toDouble()
            if (matchedScore >= 0.62) task to matchedScore else null
        }.sortedByDescending { it.second }.take(5).map { it.first }
    }

    fun matchesProjects(projects: List<Project>, aliases: List<Alias> = emptyList()): List<Project> {
        if (!isProjectCommand || intent == "create_project") return emptyList()
        val needle = (projectTarget ?: target).trim()
        if (needle.isBlank()) return emptyList()
        val pool = when (intent) {
            "unarchive_project" -> projects.filter { it.deleted_at == null && it.is_archived }
            "archive_project" -> projects.filter { it.deleted_at == null && !it.is_archived }
            else -> projects.filter { it.deleted_at == null }
        }
        val byProject = aliases.filter { it.kind == "alias" }.groupBy { it.project_id }
        val key = Persian.key(needle)
        val loose = Persian.looseKey(needle)
        val exact = pool.filter { p ->
            Persian.key(p.name) == key || byProject[p.id].orEmpty().any { Persian.key(it.alias) == key }
        }
        if (exact.isNotEmpty()) return exact
        val sub = pool.filter { p ->
            val names = listOf(p.name) + byProject[p.id].orEmpty().map { it.alias }
            names.any { Persian.key(it).contains(key) || Persian.looseKey(it).contains(loose) }
        }
        if (sub.isNotEmpty()) return sub
        return pool.mapNotNull { p ->
            val names = listOf(p.name) + byProject[p.id].orEmpty().map { it.alias }
            val best = names.maxOf { AdaptiveMemory.similarity(needle, it) }
            if (best >= 0.68) p to best else null
        }.sortedByDescending { it.second }.take(5).map { it.first }
    }

    fun resolveDestination(projects: List<Project>, aliases: List<Alias>, sections: List<Section>): LocalCommand {
        if (clearProject) return copy(destinationProjectId = null, destinationSectionId = null)
        val activeProjects = projects.filter { it.deleted_at == null && !it.is_archived }
        val byProject = aliases.filter { it.kind == "alias" }.groupBy { it.project_id }
        val resolvedProjId = destinationProjectId?.takeIf { id -> activeProjects.any { it.id == id } }
            ?: destinationProject?.trim()?.takeIf { it.isNotBlank() }?.let { dest ->
                val k = Persian.key(dest)
                val l = Persian.looseKey(dest)
                activeProjects.firstOrNull { p ->
                    Persian.key(p.name) == k || byProject[p.id].orEmpty().any { Persian.key(it.alias) == k }
                }?.id ?: activeProjects.firstOrNull { p ->
                    val names = listOf(p.name) + byProject[p.id].orEmpty().map { it.alias }
                    names.any { Persian.looseKey(it) == l || Persian.looseKey(it).contains(l) }
                }?.id ?: activeProjects.mapNotNull { p ->
                    val best = (listOf(p.name) + byProject[p.id].orEmpty().map { it.alias }).maxOf { AdaptiveMemory.similarity(dest, it) }
                    if (best >= 0.72) p.id to best else null
                }.maxByOrNull { it.second }?.first
            }
        val activeSections = sections.filter { !it.archived }
        val resolvedSec = destinationSectionId?.takeIf { sid -> activeSections.any { it.id == sid } }
            ?: destinationSection?.trim()?.takeIf { it.isNotBlank() }?.let { secName ->
                val candidates = if (resolvedProjId != null) activeSections.filter { it.project_id == resolvedProjId } else activeSections
                val k = Persian.key(secName)
                val l = Persian.looseKey(secName)
                candidates.firstOrNull { Persian.key(it.name) == k || Persian.looseKey(it.name) == l }?.id
                    ?: candidates.mapNotNull { s ->
                        val sim = AdaptiveMemory.similarity(secName, s.name)
                        if (sim >= 0.72) s.id to sim else null
                    }.maxByOrNull { it.second }?.first
            }
        val inferredProjId = resolvedProjId ?: resolvedSec?.let { sid -> activeSections.find { it.id == sid }?.project_id }
        return copy(destinationProjectId = inferredProjId, destinationSectionId = resolvedSec)
    }

    companion object {
        private val done = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:انجام شده|تکمیل شده) (?:علامت )?(?:بزن|کن)|(?:کار |تسک )(.+?) (?:رو |را )?(?:انجام دادم|تکمیل کردم|ببند|تکمیل کن)|(?:کار |تسک )(.+?) (?:انجام|تکمیل|تموم|تمام) شد|تیک (?:کار |تسک )?(.+?) (?:رو |را )?بزن|(?:کار |تسک )(.+?) (?:رو |را )?خط بزن")
        private val reopenCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:دوباره )?(?:باز کن|برگردون به انجام نشده|برگردان به انجام نشده)|تیک (?:کار |تسک )?(.+?) (?:رو |را )?(?:بردار|حذف کن|پاک کن)")
        private val deletion = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف|پاک) کن|(?:کار |تسک )?(.+?) (?:رو |را )?بنداز (?:توی |تو )?سطل|(?:کار |تسک )?(.+?) (?:رو |را )?بذار (?:توی |تو )?سطل|(?:کار |تسک )(.+?) (?:رو |را )?(?:لغو|کنسل|از بین ببر) کن|(?:کار |تسک )(.+?) (?:رو |را )?از بین ببر")
        private val importance = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:با اولویت |بذار روی اولویت |ببر روی اولویت |اولویت )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم) (?:کن|بذار|قرار بده)|اولویت (?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار روی |ببر روی |تغییر بده به |عوض کن به |بکن )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم)(?: کن| بذار)?")
        private val move = Regex("(?:مهلت|موعد|تاریخ|زمان|ساعت) (?:کار |تسک )?(.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن|تغییر بده|عوض کن|ببر) (?:به |برای |روی )?(.+)|(?:کار |تسک )(.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن|ببر) (?:به |برای |روی )?(.+)")
        private val query = Regex("(.+?) (?:چه کارهایی|چه کارایی|چه کارها|چه کاری|چی|چه کار) دارم|(?:کارهای|کارای|برنامهٔ|برنامه‌ی|برنامه|فهرست کارهای|لیست کارهای) (.+?)(?: رو نشون بده| چیه| چیاست)?")
        private val unnamed = Regex(".*پروژه (?:جدیدم|جدید|نامشخص|نامعلوم) (?:یه |یک )?(?:کار|تسک) (?:ثبت|اضافه) کن")

        // Project lifecycle patterns (must not swallow combined project+task utterances)
        private val createProject = Regex(
            "(?:(?:یه |یک )?پروژه(?: ی|ٔ)? (?:جدید )?(?:به اسم|به نام) (.+?) (?:بساز|ایجاد کن|درست کن|اضافه کن)" +
                "|(?:یه |یک )?پروژه(?: ی|ٔ)? (?:جدید )?(.+?) (?:رو |را )(?:بساز|ایجاد کن|درست کن)" +
                "|(?:ساخت|ایجاد) پروژه(?: ی|ٔ)? (?:جدید )?(?:به اسم |به نام )?(.+))"
        )
        private val renameProject = Regex(
            "(?:اسم |نام )پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)" +
                "|پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:تغییر نام|تغییر اسم) بده (?:به )?(.+)"
        )
        private val archiveProject = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:بایگانی|آرشیو) کن")
        private val unarchiveProject = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:از (?:بایگانی|آرشیو) (?:دربیار|خارج کن)|فعال کن)")
        private val deleteProject = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:(با کارهاش |با تسک‌هاش |با همه کارهاش )?(?:حذف|پاک) کن|(?:حذف|پاک) کن)")

        // Copy / duplicate task patterns
        private val copyTask = Regex(
            "(?:یه |یک )?کپی از (?:کار |تسک )?(.+?) (?:بگیر|بذار|بگذار|بفرست|ثبت کن|ایجاد کن)(?: (.+))?" +
                "|از (?:کار |تسک )?(.+?) (?:یه |یک )?کپی (?:بگیر|بذار|بگذار|ایجاد کن)(?: (.+))?" +
                "|(?:کار |تسک )?(.+?) (?:رو |را )?(?:کپی|تکثیر|دوبل) کن(?: (.+))?"
        )

        // Rename / description / clear-schedule / move-destination / compound task edits
        private val renameTask = Regex(
            "(?:اسم |عنوان |نام )(?:کار |تسک )?(.+?) (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)" +
                "|(?:کار |تسک )(.+?) (?:رو |را )?(?:تغییر نام|تغییر عنوان|ویرایش) (?:بده|کن) (?:به )?(.+)"
        )
        private val descTask = Regex("(?:توضیحات|توضیح|یادداشت) (?:کار |تسک )?(.+?) (?:رو |را )?(?:عوض کن به |تغییر بده به |بذار |بگذار |بنویس |اضافه کن )(.+)")
        private val clearSchedule = Regex("(ساعت|زمان|تاریخ|مهلت|موعد) (?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف کن|پاک کن|بردار)")
        private val timeOnlyEdit = Regex("(?:ساعت|زمان) (?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار|بگذار|بکن|عوض کن به|تغییر بده به) (?:ساعت |روی |به )?(.+)")
        private val moveDest = Regex(
            "(?:کار |تسک )?(.+?) (?:رو |را )?(?:منتقل کن|انتقال بده|ببر|جابجا کن|جابه‌جا کن|بنداز|بذار) (?:به |توی |تو |در |داخل )?((?:پروژه|سکشن|بخش|ورودی).*)"
        )
        private val compoundHead = Regex("^(?:کار |تسک )(.+?) (?:رو |را )(.+)$")

        private fun firstNonEmpty(vararg values: String) = values.firstOrNull { it.isNotBlank() }.orEmpty().trim()

        private fun parsePriority(word: String): String? = when (word.trim()) {
            "فوری", "اضطراری", "خیلی فوری" -> "urgent"
            "مهم", "بالا", "خیلی مهم", "اولویت بالا" -> "high"
            "کم اهمیت", "پایین", "کم", "اولویت پایین" -> "low"
            "معمولی", "متوسط", "عادی" -> "normal"
            else -> null
        }

        private fun cleanEntityName(raw: String): String =
            raw.trim().removePrefix("«").removeSuffix("»").removePrefix("\"").removeSuffix("\"").trim()

        private fun parseDestinationTail(raw: String): Triple<String?, String?, Boolean> {
            val text = Persian.normalize(raw).trim()
            if (text == "ورودی" || text.endsWith(" ورودی") || text == "بدون پروژه" || text.startsWith("ورودی ")) {
                return Triple(null, null, true)
            }
            var proj: String? = null
            var sec: String? = null
            val projMatch = Regex("(?:پروژه(?: ی|ٔ)? )(.+?)(?= +(?:سکشن|بخش|برای|و )|$)").find(text)
            if (projMatch != null) {
                proj = cleanEntityName(projMatch.groupValues[1])
            }
            val secMatch = Regex("(?:سکشن|بخش|section) (.+?)(?= +(?:پروژه|برای|و )|$)", RegexOption.IGNORE_CASE).find(text)
            if (secMatch != null) {
                sec = cleanEntityName(secMatch.groupValues[1])
            }
            if (proj == null && sec == null && text.isNotBlank()) {
                proj = cleanEntityName(text.removePrefix("پروژه ").trim())
            }
            return Triple(proj?.takeIf { it.isNotBlank() }, sec?.takeIf { it.isNotBlank() }, false)
        }

        private fun parseDateAndOrTime(expr: String, today: LocalDate, prefs: Map<String, String>): Pair<LocalDate?, LocalTime?>? {
            val cleaned = Persian.normalize(expr).trim().removePrefix("به ").removePrefix("برای ").removePrefix("روی ").trim()
            if (cleaned.isBlank()) return null
            // Check date + time
            val tail = Regex("^(.+?) +((?:${DayParts.phrase} +)?(?:${SpokenClock.expression}|${DayParts.phrase}))$").matchEntire(cleaned)
            if (tail != null) {
                val newDay = RelativeDates.resolve(tail.groupValues[1], today).takeIf { it.day != null && it.through == null }
                    ?: QuickParser.resolveDateTime(tail.groupValues[1], today, prefs)?.first?.let { DateHint(it) }
                if (newDay?.day != null && newDay.through == null) {
                    val whenText = tail.groupValues[2]
                    val time = if (DayParts.span.matches(whenText)) DayParts.clock(prefs, DayParts.key(whenText))
                    else {
                        val parsed = QuickParser.parse("فردا $whenText پیگیری", today, emptyList(), schedulePrefs = prefs).singleOrNull()
                        parsed?.takeIf { !it.defaultedTime && it.ambiguousHour == null && !it.needsReview }?.time
                    }
                    if (time != null) return newDay.day to time
                }
            }
            // Date only (supports relative dates, solar month names, ordinals, etc.)
            val hint = RelativeDates.resolve(cleaned, today)
            if (hint.day != null && hint.through == null) return hint.day to null
            QuickParser.resolveDateTime(cleaned, today, prefs)?.let { (d, t) ->
                if (d != null || t != null) return d to t
            }
            // Time only
            val timeCandidate = if (cleaned.startsWith("ساعت ") || cleaned.contains(":")) cleaned else "ساعت $cleaned"
            val parsedTime = QuickParser.parse("فردا $timeCandidate پیگیری", today, emptyList(), schedulePrefs = prefs).singleOrNull()
            if (parsedTime != null && !parsedTime.defaultedTime && parsedTime.ambiguousHour == null && !parsedTime.needsReview && parsedTime.time != null) {
                return null to parsedTime.time
            }
            return null
        }

        private fun parseProjectCommand(text: String): LocalCommand? {
            fun hasTaskMarker(s: String) = s.startsWith("کار ") || s.startsWith("تسک ") || " کار " in s || " تسک " in s
            unarchiveProject.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                if (name.isNotBlank() && !hasTaskMarker(name)) return LocalCommand("unarchive_project", target = name, projectTarget = name)
            }
            archiveProject.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                if (name.isNotBlank() && !hasTaskMarker(name)) return LocalCommand("archive_project", target = name, projectTarget = name)
            }
            renameProject.matchEntire(text)?.let { m ->
                val oldName = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3]))
                val newName = cleanEntityName(firstNonEmpty(m.groupValues[2], m.groupValues[4]))
                if (oldName.isNotBlank() && newName.isNotBlank() && !hasTaskMarker(oldName)) {
                    return LocalCommand("rename_project", target = oldName, projectTarget = oldName, newProjectName = newName)
                }
            }
            deleteProject.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                val withTasks = m.groupValues[2].isNotBlank() || text.contains("با کارهاش") || text.contains("با تسک‌هاش")
                if (name.isNotBlank() && !hasTaskMarker(name)) return LocalCommand("delete_project", target = name, projectTarget = name, keepTasksOnDelete = !withTasks)
            }
            createProject.matchEntire(text)?.let { m ->
                val name = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[2], m.groupValues[3]))
                val words = name.split(' ').filter { it.isNotBlank() }
                if (name.isNotBlank() && !hasTaskMarker(name) && words.size in 1..6 && name !in listOf("جدید", "جدیدم", "نامشخص", "نامعلوم") && !text.contains(" و برای ") && !text.contains(" و یه کار")) {
                    return LocalCommand("create_project", newProjectName = name)
                }
            }
            return null
        }

        private fun parseCompoundEdit(text: String, today: LocalDate, prefs: Map<String, String>): LocalCommand? {
            val m = compoundHead.matchEntire(text) ?: return null
            val target = cleanEntityName(m.groupValues[1])
            val rhs = m.groupValues[2].trim()
            if (target.isBlank() || rhs.isBlank()) return null
            // Split on " و " only before modifier/action clause cues
            val boundary = Regex(" +و +(?=(?:تاریخش|موعدش|مهلتش|ساعتش|زمانش|اولویتش|پروژه(?:‌اش|اش)?|بخشش|اسمش|عنوانش|توضیحاتش|توضیحش|یادداشتش|ببرش|ببر|منتقل|انتقال|جابجا|جابه‌جا|عوض|تغییر|بذار|بگذار|بکن|کپی|برای|به|توی|تو|در|فوری|مهم|ساعت|تاریخ|مهلت)(?![\\p{L}\\p{N}‌]))")
            val clauses = rhs.split(boundary).map { it.trim() }.filter { it.isNotBlank() }
            if (clauses.size < 2) return null

            var isCopy = false
            var newTitle: String? = null
            var newDesc: String? = null
            var destProj: String? = null
            var destSec: String? = null
            var clearProj = false
            var date: LocalDate? = null
            var time: LocalTime? = null
            var prio: String? = null
            var clearD = false
            var clearT = false
            var recognizedClauses = 0

            for (clause in clauses) {
                val c = clause.removePrefix("و ").trim()
                when {
                    c.contains("کپی") -> {
                        isCopy = true
                        recognizedClauses++
                        val after = c.substringAfter("کپی", "").replace(Regex("^(?:کن|بگیر|بذار|بگذار)\\s*"), "").trim()
                        if (after.isNotBlank()) {
                            val destMatch = Regex("(?:به |توی |تو |در |داخل )?((?:پروژه|سکشن|بخش|ورودی).+)").find(after)
                            if (destMatch != null) {
                                val (p, s, clr) = parseDestinationTail(destMatch.groupValues[1])
                                destProj = p ?: destProj
                                destSec = s ?: destSec
                                clearProj = clearProj || clr
                            } else {
                                parseDateAndOrTime(after, today, prefs)?.let { (d, t) ->
                                    if (d != null) date = d
                                    if (t != null) time = t
                                }
                            }
                        }
                    }
                    Regex("^(?:ببرش|ببر|منتقل کن|انتقال بده|جابجا کن|جابه‌جا کن|بنداز|بذار|بگذار)(?![\\p{L}\\p{N}‌])").containsMatchIn(c) &&
                        (c.contains("پروژه") || c.contains("سکشن") || c.contains("بخش") || c.contains("ورودی")) -> {
                        val tail = c.replace(Regex("^(?:ببرش|ببر|منتقل کن|انتقال بده|جابجا کن|جابه‌جا کن|بنداز|بذار|بگذار)\\s*(?:به |توی |تو |در |داخل )?"), "")
                        val (p, s, clr) = parseDestinationTail(tail)
                        destProj = p ?: destProj
                        destSec = s ?: destSec
                        clearProj = clearProj || clr
                        recognizedClauses++
                    }
                    Regex("^(?:اسمش|عنوانش|نامش) (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)$").matchEntire(c) != null -> {
                        val rm = Regex("^(?:اسمش|عنوانش|نامش) (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)$").matchEntire(c)!!
                        newTitle = cleanEntityName(rm.groupValues[1])
                        recognizedClauses++
                    }
                    Regex("^(?:تغییر نام|تغییر عنوان) (?:بده|کن) (?:به )?(.+)$").matchEntire(c) != null -> {
                        val rm = Regex("^(?:تغییر نام|تغییر عنوان) (?:بده|کن) (?:به )?(.+)$").matchEntire(c)!!
                        newTitle = cleanEntityName(rm.groupValues[1])
                        recognizedClauses++
                    }
                    Regex("^(?:توضیحاتش|توضیحش|یادداشتش) (?:رو |را )?(?:عوض کن به |تغییر بده به |بذار |بگذار |بنویس |اضافه کن )(.+)$").matchEntire(c) != null -> {
                        val dm = Regex("^(?:توضیحاتش|توضیحش|یادداشتش) (?:رو |را )?(?:عوض کن به |تغییر بده به |بذار |بگذار |بنویس |اضافه کن )(.+)$").matchEntire(c)!!
                        newDesc = cleanEntityName(dm.groupValues[1])
                        recognizedClauses++
                    }
                    Regex("^(?:اولویتش|اولویت) (?:رو |را )?(?:بذار روی |ببر روی |عوض کن به |تغییر بده به |بکن )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم)(?: کن| بذار)?$").matchEntire(c) != null -> {
                        val pm = Regex("^(?:اولویتش|اولویت) (?:رو |را )?(?:بذار روی |ببر روی |عوض کن به |تغییر بده به |بکن )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم)(?: کن| بذار)?$").matchEntire(c)!!
                        prio = parsePriority(pm.groupValues[1])
                        if (prio != null) recognizedClauses++
                    }
                    c in listOf("فوری کن", "مهم کن", "فوری بذار", "مهم بذار") -> {
                        prio = parsePriority(c.substringBefore(' '))
                        if (prio != null) recognizedClauses++
                    }
                    Regex("^(?:ساعتش|زمانش) (?:رو |را )?(?:حذف کن|پاک کن|بردار)$").matches(c) -> {
                        clearT = true
                        recognizedClauses++
                    }
                    Regex("^(?:تاریخش|مهلتش|موعدش) (?:رو |را )?(?:حذف کن|پاک کن|بردار)$").matches(c) -> {
                        clearD = true
                        recognizedClauses++
                    }
                    else -> {
                        val cleanedWhen = c.replace(Regex("^(?:تاریخش|موعدش|مهلتش|ساعتش|زمانش|تاریخ|ساعت) (?:رو |را )?(?:بنداز|بذار|بگذار|عوض کن|تغییر بده|بکن)?\\s*(?:به |برای |روی )?"), "")
                            .replace(Regex(" (?:بذار|بگذار|کن|بنداز)$"), "")
                        val dt = parseDateAndOrTime(cleanedWhen, today, prefs)
                        if (dt != null) {
                            if (dt.first != null) date = dt.first
                            if (dt.second != null) time = dt.second
                            recognizedClauses++
                        }
                    }
                }
            }
            if (recognizedClauses == 0) return null
            return LocalCommand(
                intent = if (isCopy) "copy_task" else "update_task",
                target = target,
                date = date,
                priority = prio,
                time = time,
                newTitle = newTitle,
                newDescription = newDesc,
                destinationProject = destProj,
                destinationSection = destSec,
                clearProject = clearProj,
                clearDate = clearD,
                clearTime = clearT,
            )
        }

        fun parse(input: String, today: LocalDate, prefs: Map<String, String> = emptyMap()): LocalCommand? {
            val zwnjText = input.replace('ي', 'ی').replace('ك', 'ک').replace(Regex("[ \\t]+"), " ").trimEnd('.', '!', '?', '؟').trim().removePrefix("لطفا ")
            val text = Persian.normalize(input).trimEnd('.', '!', '?', '؟').trim().removePrefix("لطفا ")
            // Reported questions/imperatives belong to the call, not to the task database.
            val speechCheckNeeded = !text.startsWith("کار ") && !text.startsWith("تسک ") && !text.startsWith("پروژه ") &&
                !text.startsWith("اسم پروژه ") && !text.startsWith("نام پروژه ") && !text.startsWith("یه پروژه ") && !text.startsWith("یک پروژه ")
            if (speechCheckNeeded && Communication.isContact(input)) {
                val speech = Communication(input)
                speech.protect(input)
                if (speech.hasContent) return null
            }

            // Project lifecycle commands first so "پروژه مالی رو حذف کن" is never swallowed by delete_task
            parseProjectCommand(zwnjText)?.let { return it }

            // Compound multi-attribute task commands before single-clause regexes (which use greedy .+?)
            parseCompoundEdit(zwnjText, today, prefs)?.let { return it }

            // Clear date / time before deletion so "ساعت کار X رو حذف کن" clears time instead of deleting the task
            clearSchedule.matchEntire(text)?.let { m ->
                val field = m.groupValues[1]
                val target = cleanEntityName(m.groupValues[2])
                if (target.isNotBlank()) {
                    return LocalCommand(
                        intent = "update_task",
                        target = target,
                        clearTime = field in listOf("ساعت", "زمان"),
                        clearDate = field in listOf("تاریخ", "مهلت", "موعد"),
                    )
                }
            }

            val delete = deletion.matchEntire(text)
            val priorityEdit = importance.matchEntire(text)
            if (delete != null || priorityEdit != null ||
                ((query.matches(text) || done.matches(text)) && !text.startsWith("کار ") && !text.startsWith("تسک "))) {
                val speech = Communication(input)
                speech.protect(input)
                if (speech.hasContent) return null
            }
            if (delete != null) {
                return LocalCommand("delete_task", firstNonEmpty(delete.groupValues[1], delete.groupValues[2], delete.groupValues[3], delete.groupValues[4], delete.groupValues[5]))
            }
            if (priorityEdit != null) {
                val target = firstNonEmpty(priorityEdit.groupValues[1], priorityEdit.groupValues[3])
                val level = firstNonEmpty(priorityEdit.groupValues[2], priorityEdit.groupValues[4])
                val priority = parsePriority(level) ?: "normal"
                return LocalCommand("update_priority", target, priority = priority)
            }
            if (unnamed.matches(text)) return LocalCommand("needs_clarification")
            done.matchEntire(text)?.let {
                return LocalCommand("complete_task", firstNonEmpty(it.groupValues[1], it.groupValues[2], it.groupValues[3], it.groupValues[4], it.groupValues[5]))
            }
            reopenCmd.matchEntire(text)?.let {
                val target = firstNonEmpty(it.groupValues[1], it.groupValues[2])
                if (target.isNotBlank()) return LocalCommand("reopen_task", target)
            }

            // Copy / duplicate task
            copyTask.matchEntire(zwnjText)?.let { m ->
                val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3], m.groupValues[5]))
                val tail = firstNonEmpty(m.groupValues[2], m.groupValues[4], m.groupValues[6])
                if (target.isNotBlank()) {
                    var destProj: String? = null
                    var destSec: String? = null
                    var clrProj = false
                    var dt: Pair<LocalDate?, LocalTime?>? = null
                    if (tail.isNotBlank()) {
                        val cleanedTail = tail.removePrefix("به ").removePrefix("توی ").removePrefix("تو ").removePrefix("در ").removePrefix("داخل ").trim()
                        if (cleanedTail.contains("پروژه") || cleanedTail.contains("سکشن") || cleanedTail.contains("بخش") || cleanedTail.contains("ورودی")) {
                            val destPart = cleanedTail.substringBefore(" برای ")
                            val (p, s, clr) = parseDestinationTail(destPart)
                            destProj = p; destSec = s; clrProj = clr
                            val timePart = cleanedTail.substringAfter(" برای ", "")
                            if (timePart.isNotBlank()) dt = parseDateAndOrTime(timePart, today, prefs)
                        } else {
                            dt = parseDateAndOrTime(cleanedTail, today, prefs)
                            if (dt == null) destProj = cleanEntityName(cleanedTail)
                        }
                    }
                    return LocalCommand(
                        intent = "copy_task",
                        target = target,
                        date = dt?.first,
                        time = dt?.second,
                        destinationProject = destProj,
                        destinationSection = destSec,
                        clearProject = clrProj,
                    )
                }
            }

            // Rename task
            renameTask.matchEntire(zwnjText)?.let { m ->
                val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3]))
                val newTitle = cleanEntityName(firstNonEmpty(m.groupValues[2], m.groupValues[4]))
                if (target.isNotBlank() && newTitle.isNotBlank()) {
                    return LocalCommand("update_task", target = target, newTitle = newTitle)
                }
            }

            // Description edit
            descTask.matchEntire(zwnjText)?.let { m ->
                val target = cleanEntityName(m.groupValues[1])
                val desc = cleanEntityName(m.groupValues[2])
                if (target.isNotBlank() && desc.isNotBlank()) {
                    return LocalCommand("update_task", target = target, newDescription = desc)
                }
            }

            // Move task to another project / section / Inbox
            moveDest.matchEntire(text)?.let { m ->
                val target = cleanEntityName(m.groupValues[1])
                val destRaw = m.groupValues[2]
                val (p, s, clr) = parseDestinationTail(destRaw)
                if (target.isNotBlank() && (p != null || s != null || clr)) {
                    return LocalCommand(
                        intent = "update_task",
                        target = target,
                        destinationProject = p,
                        destinationSection = s,
                        clearProject = clr,
                    )
                }
            }

            // Time-only update on an existing task
            timeOnlyEdit.matchEntire(text)?.let { m ->
                val target = cleanEntityName(m.groupValues[1])
                val expr = m.groupValues[2]
                val dt = parseDateAndOrTime(expr, today, prefs)
                if (target.isNotBlank() && dt?.second != null) {
                    return LocalCommand("update_task", target = target, date = dt.first, time = dt.second)
                }
                return LocalCommand("needs_clarification")
            }

            val update = move.matchEntire(text)
            val qMatch = query.matchEntire(text)
            val moveTarget = update?.let { firstNonEmpty(it.groupValues[1], it.groupValues[3]) }
            val day = update?.let { firstNonEmpty(it.groupValues[2], it.groupValues[4]) } ?: qMatch?.let { firstNonEmpty(it.groupValues[1], it.groupValues[2]) } ?: return null
            if (update != null && moveTarget != null) {
                // Keep a date-only move distinct from an explicit new time.
                val tail = Regex("^(.+?) +((?:${DayParts.phrase} +)?(?:${SpokenClock.expression}|${DayParts.phrase}))$").matchEntire(day)
                val newDay = tail?.let {
                    RelativeDates.resolve(it.groupValues[1], today).takeIf { h -> h.day != null && h.through == null }
                        ?: QuickParser.resolveDateTime(it.groupValues[1], today, prefs)?.first?.let { d -> DateHint(d) }
                }
                if (tail != null && newDay?.day != null && newDay.through == null) {
                    val whenText = tail.groupValues[2]
                    val time = if (DayParts.span.matches(whenText)) DayParts.clock(prefs, DayParts.key(whenText)) else {
                        val parsed = QuickParser.parse("فردا $whenText پیگیری", today, emptyList(), schedulePrefs = prefs).singleOrNull()
                        parsed?.takeIf { !it.defaultedTime && it.ambiguousHour == null && !it.needsReview }?.time
                            ?: return LocalCommand("needs_clarification")
                    }
                    return LocalCommand("update_task", moveTarget, newDay.day, time = time)
                }
            }
            val hint = RelativeDates.resolve(day, today)
            if (hint.through != null) return LocalCommand("needs_clarification")
            val resolvedDay = hint.day ?: QuickParser.resolveDateTime(day, today, prefs)?.first
            if (resolvedDay == null) return LocalCommand("needs_clarification")
            return if (update == null || moveTarget == null) LocalCommand("query_tasks", date = resolvedDay)
            else LocalCommand("update_task", moveTarget, resolvedDay)
        }
    }
}

internal suspend fun Store.confirmCommand(command: LocalCommand, selected: Task) = withTransaction {
    val dao = records()
    val current = requireNotNull(dao.task(selected.id))
    require(current == selected && command.matches(listOf(current)).isNotEmpty())
    val projects = dao.projects().first()
    val aliases = dao.vocabulary().first()
    val sections = dao.sections().first()
    val resolved = command.resolveDestination(projects, aliases, sections)
    when (resolved.intent) {
        "delete_task" -> dao.trash(current.id, true)
        "update_priority" -> {
            val priority = requireNotNull(resolved.priority)
            require(priority in listOf("none", "urgent", "high", "normal", "low"))
            dao.save(current.copy(priority = priority), dao.steps(current.id), dao.labels(current.id))
        }
        "complete_task" -> dao.setCompleted(current.id, true)
        "reopen_task" -> dao.setCompleted(current.id, false)
        "copy_task" -> {
            val zone = ZoneId.of(current.timezone)
            val newProjId = when {
                resolved.clearProject -> null
                resolved.destinationProjectId != null -> resolved.destinationProjectId
                else -> current.project_id
            }
            val newSecId = when {
                resolved.clearProject -> null
                resolved.destinationSectionId != null -> resolved.destinationSectionId
                resolved.destinationProjectId != null && resolved.destinationProjectId != current.project_id -> null
                else -> current.section_id
            }
            val nextDate = resolved.date ?: current.due_date?.let(LocalDate::parse)
            val nextTime = resolved.time ?: current.due_time?.let(LocalTime::parse)
            val utc = if (nextDate != null && nextTime != null) nextDate.atTime(nextTime).atZone(zone).toInstant().toEpochMilli() else null
            val copyId = newId()
            val copyTask = current.copy(
                id = copyId,
                title = resolved.newTitle?.takeIf { it.isNotBlank() } ?: current.title,
                description = resolved.newDescription ?: current.description,
                project_id = newProjId,
                section_id = newSecId,
                priority = resolved.priority ?: current.priority,
                due_date = nextDate?.toString(),
                due_time = nextTime?.toString(),
                due_at_utc = utc,
                is_completed = false,
                completed_at = null,
                status = if (newProjId == null && nextDate == null) "INBOX" else "NEXT",
                series_id = current.series_id?.let { newId() },
                occurrence_date = current.series_id?.let { nextDate?.toString() },
                dedupe_key = null,
                parent_task_id = null,
                created_at = System.currentTimeMillis(),
            )
            val copiedSteps = dao.steps(current.id).map { it.copy(id = newId(), task_id = copyId) }
            val copiedReminders = dao.reminders(current.id).mapNotNull { it.offset_minutes }
            dao.save(copyTask, copiedSteps, dao.labels(current.id), copiedReminders.takeIf { it.isNotEmpty() && utc != null })
        }
        "update_task" -> {
            val zone = ZoneId.of(current.timezone)
            val local = java.time.ZonedDateTime.now(zone)
            val settings = listOf("clock.default", "automatic", "alsoDue", "undated")
                .associateWith { dao.setting(it).orEmpty() }.filterValues(String::isNotBlank)

            val day = when {
                resolved.clearDate -> null
                resolved.date != null -> resolved.date
                else -> current.due_date?.let(LocalDate::parse)
            }
            val time = when {
                resolved.clearDate || resolved.clearTime -> null
                resolved.time != null -> resolved.time
                resolved.date != null -> current.due_time?.let(LocalTime::parse)
                    ?: if (settings["undated"] == "on") DayParts.fallback(day!!, local.toLocalDate(), local.toLocalTime(), DayParts.clock(settings, "default")) else null
                else -> current.due_time?.let(LocalTime::parse)
            }
            val utc = if (day != null && time != null) day.atTime(time).atZone(zone).toInstant().toEpochMilli() else null
            val scheduleChanged = resolved.date != null || resolved.time != null || resolved.clearDate || resolved.clearTime
            val offsets = when {
                resolved.clearDate || resolved.clearTime -> emptyList()
                scheduleChanged && time != null && (current.due_time == null || resolved.time != null && dao.reminders(current.id).isEmpty()) ->
                    DayParts.offsets(settings, emptyList())
                else -> null
            }
            val nextProjId = when {
                resolved.clearProject -> null
                resolved.destinationProjectId != null -> resolved.destinationProjectId
                else -> current.project_id
            }
            val nextSecId = when {
                resolved.clearProject -> null
                resolved.destinationSectionId != null -> resolved.destinationSectionId
                resolved.destinationProjectId != null && resolved.destinationProjectId != current.project_id -> null
                else -> current.section_id
            }
            val nextTitle = resolved.newTitle?.takeIf { it.isNotBlank() } ?: current.title
            val nextDesc = resolved.newDescription ?: current.description
            val nextPriority = resolved.priority ?: current.priority
            val hasAnyChange = nextTitle != current.title || nextDesc != current.description ||
                nextPriority != current.priority || nextProjId != current.project_id ||
                nextSecId != current.section_id || day?.toString() != current.due_date ||
                time?.toString() != current.due_time || resolved.date != null
            require(hasAnyChange)
            dao.save(
                current.copy(
                    title = nextTitle,
                    description = nextDesc,
                    priority = nextPriority,
                    project_id = nextProjId,
                    section_id = nextSecId,
                    due_date = day?.toString(),
                    due_time = time?.toString(),
                    due_at_utc = utc,
                    occurrence_date = current.series_id?.let { day?.toString() },
                ),
                dao.steps(current.id),
                dao.labels(current.id),
                offsets,
            )
        }
        else -> error("Not an edit")
    }
}

internal suspend fun Store.confirmProjectCommand(
    command: LocalCommand,
    selected: Project? = null,
    keepTasksOnDelete: Boolean = command.keepTasksOnDelete,
) = withTransaction {
    val dao = records()
    val allProjects = dao.projects().first()
    when (command.intent) {
        "create_project" -> {
            val name = requireNotNull(command.newProjectName).trim()
            require(name.isNotBlank() && name.length <= 80)
            require(allProjects.none { it.deleted_at == null && Persian.looseKey(it.name) == Persian.looseKey(name) })
            dao.saveProject(Project(name = name, color = allProjects.size % 5), emptyList())
        }
        "rename_project" -> {
            val target = requireNotNull(selected)
            val current = requireNotNull(dao.project(target.id))
            require(current == target)
            val newName = requireNotNull(command.newProjectName).trim()
            require(newName.isNotBlank() && newName.length <= 80)
            require(allProjects.none { it.id != current.id && it.deleted_at == null && Persian.looseKey(it.name) == Persian.looseKey(newName) })
            dao.saveProject(current.copy(name = newName), dao.aliases(current.id))
        }
        "archive_project" -> {
            val target = requireNotNull(selected)
            val current = requireNotNull(dao.project(target.id))
            require(current == target && !current.is_archived)
            dao.saveProject(current.copy(is_archived = true, is_default = false), dao.aliases(current.id))
        }
        "unarchive_project" -> {
            val target = requireNotNull(selected)
            val current = requireNotNull(dao.project(target.id))
            require(current == target && current.is_archived)
            dao.saveProject(current.copy(is_archived = false), dao.aliases(current.id))
        }
        "delete_project" -> {
            val target = requireNotNull(selected)
            val current = requireNotNull(dao.project(target.id))
            require(current == target)
            if (keepTasksOnDelete) dao.deleteProjectKeepingTasks(current.id)
            else dao.removeProject(current.id, null)
        }
        else -> error("Not a project command")
    }
}
