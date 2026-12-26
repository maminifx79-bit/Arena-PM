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
    // Extended task attributes
    val appendDescription: String? = null,
    val clearDescription: Boolean = false,
    val clearSection: Boolean = false,
    val shiftDays: Int? = null,
    val shiftMinutes: Int? = null,
    val newStatus: String? = null,
    val newRepeat: String? = null,
    val clearRepeat: Boolean = false,
    val setReminders: List<Int>? = null,
    val clearReminders: Boolean = false,
    val snoozeMinutes: Int? = null,
    val addTags: List<String> = emptyList(),
    val removeTags: List<String> = emptyList(),
    val clearTags: Boolean = false,
    val addSubtasks: List<String> = emptyList(),
    val completeSubtask: String? = null,
    val reopenSubtask: String? = null,
    val removeSubtask: String? = null,
    val renameSubtaskFrom: String? = null,
    val renameSubtaskTo: String? = null,
    // Extended project attributes
    val projectDescription: String? = null,
    val clearProjectDescription: Boolean = false,
    val projectColor: Int? = null,
    val setDefaultProject: Boolean? = null,
    val addProjectAliases: List<String> = emptyList(),
    val removeProjectAliases: List<String> = emptyList(),
    val addProjectKeywords: List<String> = emptyList(),
    val removeProjectKeywords: List<String> = emptyList(),
    val deleteProjectMoveTo: String? = null,
    val deleteProjectMoveToId: String? = null,
    // Section commands
    val targetSectionName: String? = null,
    val targetSectionId: String? = null,
    val newSectionName: String? = null,
    val sectionProjectName: String? = null,
    val sectionProjectId: String? = null,
    val reorderDelta: Int? = null,
    // Extended query filters
    val queryFilter: String? = null,
    val queryProjectName: String? = null,
    val queryProjectId: String? = null,
    val queryTag: String? = null,
) {
    val isProjectCommand: Boolean
        get() = intent in setOf(
            "create_project", "rename_project", "update_project",
            "archive_project", "unarchive_project", "delete_project"
        )

    val isSectionCommand: Boolean
        get() = intent in setOf(
            "create_section", "rename_section", "move_section", "duplicate_section",
            "archive_section", "unarchive_section", "reorder_section", "delete_section"
        )

    val isTrashCommand: Boolean
        get() = intent in setOf("restore_task", "purge_task", "empty_trash")

    fun matches(tasks: List<Task>, today: LocalDate = LocalDate.now()): List<Task> {
        if (isProjectCommand || isSectionCommand || intent == "empty_trash") return emptyList()
        if (intent == "restore_task" || intent == "purge_task") {
            val trashed = tasks.filter { it.deleted_at != null }
            return filterByTarget(trashed)
        }
        val pool = when {
            intent == "reopen_task" -> tasks.filter { it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }
            intent == "update_task" && newStatus != null && newStatus != "ARCHIVED" ->
                tasks.filter { !it.is_completed && it.deleted_at == null }
            intent == "query_tasks" && queryFilter == "completed" ->
                tasks.filter { it.is_completed && it.deleted_at == null }
            intent == "query_tasks" && queryFilter == "archived" ->
                tasks.filter { it.status == "ARCHIVED" && it.deleted_at == null }
            else -> tasks.filter { !it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }
        }
        if (intent == "query_tasks") {
            val scoped = if (queryProjectId != null) pool.filter { it.project_id == queryProjectId } else pool
            return when (queryFilter) {
                "overdue" -> scoped.filter { it.due_date != null && it.due_date < today.toString() }
                "week" -> {
                    val end = today.plusDays(6).toString()
                    scoped.filter { it.due_date != null && it.due_date >= today.toString() && it.due_date <= end }
                }
                "today" -> scoped.filter { it.due_date == today.toString() }
                "tomorrow" -> scoped.filter { it.due_date == today.plusDays(1).toString() }
                "undated" -> scoped.filter { it.due_date == null }
                "in_progress" -> scoped.filter { it.status == "IN_PROGRESS" }
                "waiting" -> scoped.filter { it.status == "WAITING" }
                "urgent" -> scoped.filter { it.priority == "urgent" }
                "high" -> scoped.filter { it.priority in setOf("urgent", "high") }
                "completed" -> scoped
                "archived" -> scoped
                "project" -> if (queryProjectId != null) scoped else emptyList()
                "all" -> scoped
                else -> scoped.filter { it.due_date == date?.toString() }
            }
        }
        return filterByTarget(pool)
    }

    private fun filterByTarget(pool: List<Task>): List<Task> {
        if (target.isBlank()) return emptyList()
        val key = Persian.key(target)
        val loose = Persian.looseKey(target)
        val exact = ArrayList<Task>()
        val sub = ArrayList<Task>()
        for (task in pool) {
            val tk = Persian.key(task.title)
            if (tk == key) exact.add(task)
            else if (tk.contains(key) || Persian.looseKey(task.title).contains(loose)) sub.add(task)
        }
        if (exact.isNotEmpty()) return exact
        if (sub.isNotEmpty()) return sub.sortedBy { Persian.looseKey(it.title) != loose }
        val stopWords = setOf("رو", "را", "به", "با", "از", "در", "تو", "توی", "برای", "کار", "تسک", "من", "اون", "این", "همون", "دیگه", "قبلی", "جدیده", "مال")
        val rawTokens = target.split(' ').map(Persian::looseKey).filter { it.length >= 2 }
        val tokens = rawTokens.filter { it !in stopWords }.ifEmpty { rawTokens }
        if (tokens.size >= 2) {
            val allTokens = pool.filter { task ->
                val titleWords = task.title.split(' ').map(Persian::looseKey)
                val titleLoose = Persian.looseKey(task.title)
                tokens.all { tok -> titleWords.any { it == tok } || (tok.length >= 3 && titleLoose.contains(tok)) }
            }
            if (allTokens.isNotEmpty()) return allTokens
        }
        val rawWords = target.split(' ').map { it.trim() }.filter { it.length >= 2 }
        val queryWords = rawWords.filter { Persian.looseKey(it) !in stopWords }.ifEmpty { rawWords }
        if (queryWords.isEmpty()) return emptyList()
        val queryJoined = queryWords.joinToString(" ")
        val queryBigrams = HashSet<Int>().apply {
            for (qw in queryWords) {
                val lk = Persian.looseKey(qw)
                for (i in 0 until lk.length - 1) add((lk[i].code shl 16) or lk[i + 1].code)
            }
        }
        val minBigrams = minOf(2, queryBigrams.size / 3).coerceAtLeast(1)
        val candidates = if (pool.size > 1500 && queryBigrams.size >= 4) {
            pool.filter { task ->
                val tl = Persian.looseKey(task.title)
                var hits = 0
                var prevHit = -1
                for (i in 0 until tl.length - 1) {
                    val bg = (tl[i].code shl 16) or tl[i + 1].code
                    if (bg != prevHit && bg in queryBigrams) {
                        prevHit = bg
                        hits++
                        if (hits >= minBigrams) break
                    }
                }
                hits >= minBigrams
            }
        } else pool
        return candidates.mapNotNull { task ->
            val titleWords = task.title.split(' ').map { it.trim() }.filter { it.length >= 2 }
            if (titleWords.isEmpty()) return@mapNotNull null
            val matchedScore = queryWords.sumOf { qw ->
                titleWords.maxOf { tw ->
                    val sim = AdaptiveMemory.similarity(qw, tw)
                    if (sim >= 0.66) sim else 0.0
                }
            } / queryWords.size.toDouble()
            val wholeSim = AdaptiveMemory.similarity(queryJoined, task.title)
            val best = maxOf(matchedScore, if (wholeSim >= 0.68) wholeSim else 0.0)
            if (best >= 0.54) task to best else null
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
        return rankProjects(needle, pool, aliases)
    }

    fun matchesSections(sections: List<Section>, projects: List<Project>, aliases: List<Alias> = emptyList()): List<Section> {
        if (!isSectionCommand || intent == "create_section") return emptyList()
        val needle = (targetSectionName ?: target).trim()
        if (needle.isBlank()) return emptyList()
        val activeProjectIds = projects.filter { it.deleted_at == null && !it.is_archived }.map { it.id }.toSet()
        val effectiveProjectId = sectionProjectId ?: sectionProjectName?.let { pName ->
            rankProjects(pName, projects.filter { it.deleted_at == null && !it.is_archived }, aliases).firstOrNull()?.id
        }
        val pool = sections.filter { s ->
            s.project_id in activeProjectIds &&
                when (intent) {
                    "archive_section" -> !s.archived
                    "unarchive_section" -> s.archived
                    else -> true
                } &&
                (effectiveProjectId == null || s.project_id == effectiveProjectId)
        }
        val key = Persian.key(needle)
        val loose = Persian.looseKey(needle)
        val exact = pool.filter { Persian.key(it.name) == key || Persian.looseKey(it.name) == loose }
        if (exact.isNotEmpty()) return exact
        val sub = pool.filter { Persian.key(it.name).contains(key) || Persian.looseKey(it.name).contains(loose) }
        if (sub.isNotEmpty()) return sub
        return pool.mapNotNull { s ->
            val sim = AdaptiveMemory.similarity(needle, s.name)
            if (sim >= 0.68) s to sim else null
        }.sortedByDescending { it.second }.take(5).map { it.first }
    }

    private fun rankProjects(
        needle: String,
        pool: List<Project>,
        aliases: List<Alias>,
        pregrouped: Map<String, List<Alias>>? = null,
    ): List<Project> {
        val byProject = pregrouped ?: aliases.filter { it.kind == "alias" }.groupBy { it.project_id }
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

    private fun lookupProjectId(
        rawName: String?,
        activeProjects: List<Project>,
        byProject: Map<String, List<Alias>>,
    ): String? {
        val dest = rawName?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val k = Persian.key(dest)
        val l = Persian.looseKey(dest)
        return activeProjects.firstOrNull { p ->
            Persian.key(p.name) == k || byProject[p.id].orEmpty().any { Persian.key(it.alias) == k }
        }?.id ?: activeProjects.firstOrNull { p ->
            val names = listOf(p.name) + byProject[p.id].orEmpty().map { it.alias }
            names.any { Persian.looseKey(it) == l || Persian.looseKey(it).contains(l) }
        }?.id ?: activeProjects.mapNotNull { p ->
            val best = (listOf(p.name) + byProject[p.id].orEmpty().map { it.alias }).maxOf { AdaptiveMemory.similarity(dest, it) }
            if (best >= 0.72) p.id to best else null
        }.maxByOrNull { it.second }?.first
    }

    fun resolveDestination(projects: List<Project>, aliases: List<Alias>, sections: List<Section>): LocalCommand {
        val activeProjects = projects.filter { it.deleted_at == null && !it.is_archived }
        val activeIds = activeProjects.mapTo(HashSet(activeProjects.size.coerceAtLeast(4))) { it.id }
        val byProject = aliases.filter { it.kind == "alias" }.groupBy { it.project_id }
        val resolvedMoveToId = deleteProjectMoveToId?.takeIf { it in activeIds }
            ?: lookupProjectId(deleteProjectMoveTo, activeProjects, byProject)
        val resolvedSecProjId = sectionProjectId?.takeIf { it in activeIds }
            ?: lookupProjectId(sectionProjectName, activeProjects, byProject)
        val resolvedQueryProjId = queryProjectId?.takeIf { it in activeIds }
            ?: lookupProjectId(queryProjectName, activeProjects, byProject)

        if (clearProject) {
            return copy(
                destinationProjectId = null,
                destinationSectionId = null,
                deleteProjectMoveToId = resolvedMoveToId,
                sectionProjectId = resolvedSecProjId,
                queryProjectId = resolvedQueryProjId,
            )
        }
        val resolvedProjId = destinationProjectId?.takeIf { it in activeIds }
            ?: lookupProjectId(destinationProject, activeProjects, byProject)
        val activeSections = sections.filter { !it.archived }
        val resolvedSec = if (clearSection) null else {
            destinationSectionId?.takeIf { sid -> activeSections.any { it.id == sid } }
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
        }
        val inferredProjId = resolvedProjId ?: resolvedSec?.let { sid -> activeSections.find { it.id == sid }?.project_id }
        return copy(
            destinationProjectId = inferredProjId,
            destinationSectionId = resolvedSec,
            deleteProjectMoveToId = resolvedMoveToId,
            sectionProjectId = resolvedSecProjId,
            queryProjectId = resolvedQueryProjId,
        )
    }

    companion object {
        private val done = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:انجام شده|تکمیل شده) (?:علامت )?(?:بزن|کن)|(?:کار |تسک )?(.+?) (?:رو |را )?(?:انجام دادم|تکمیل کردم|تیک زدم|ببند|تکمیل کن)|(?:کار |تسک )?(.+?) (?:انجام|تکمیل|تموم|تمام|حل|ردیف|اوکی) شد|تیک (?:کار |تسک )?(.+?) (?:رو |را )?بزن|(?:کار |تسک )?(.+?) (?:رو |را )?خط بزن")
        private val reopenCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:دوباره )?(?:باز کن|برگردون به انجام نشده|برگردان به انجام نشده)|تیک (?:کار |تسک )?(.+?) (?:رو |را )?(?:بردار|حذف کن|پاک کن)")
        private val deletion = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف|پاک) کن|(?:کار |تسک )?(.+?) (?:رو |را )?بنداز (?:توی |تو )?سطل|(?:کار |تسک )?(.+?) (?:رو |را )?بذار (?:توی |تو )?سطل|(?:کار |تسک )?(.+?) (?:رو |را )?(?:لغو|کنسل|از بین ببر) کن|(?:کار |تسک )?(.+?) (?:رو |را )?از بین ببر")
        private val importance = Regex(
            "(?:کار |تسک )?(.+?) (?:رو |را )?(?:با اولویت |بذار روی اولویت |ببر روی اولویت |اولویت )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم) (?:کن|بذار|قرار بده)" +
                "|اولویت (?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار روی |ببر روی |تغییر بده به |عوض کن به |بکن )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم)(?: کن| بذار)?" +
                "|اولویت (?:کار |تسک )?(.+?) (?:رو |را )?(بالا ببر|زیاد کن|کم کن|بیار پایین)" +
                "|(?:کار |تسک )?(.+?) (?:رو |را )?(فوری تر|مهم تر|کم اهمیت تر) کن"
        )
        private val move = Regex("(?:مهلت|موعد|تاریخ|زمان|ساعت) (?:کار |تسک )?(.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن|تغییر بده|عوض کن|ببر) (?:به |برای |روی )?(.+)|(?:کار |تسک )(.+?) (?:رو |را )?(?:بنداز|بگذار|بذار|منتقل کن|ببر) (?:به |برای |روی )?(.+)|(.+?) (?:رو |را )?(?:بنداز|منتقل کن|ببر) (?:به |برای |روی )?(امروز|فردا|پس ?فردا|شنبه|یک ?شنبه|دو ?شنبه|سه ?شنبه|چهار ?شنبه|پنج ?شنبه|جمعه.*|هفته.*|ماه.*|ساعت.*|[0-9۰-۹]{1,4}/.*)")
        private val query = Regex("(.+?) (?:چه کارهایی|چه کارایی|چه کارها|چه کاری|چیا|چی|چه کار) دارم|(?:کارهای|کارای|برنامهٔ|برنامه‌ی|برنامه|فهرست کارهای|لیست کارهای) (.+?)(?: رو نشون بده| رو بیار| چیه| چیاست| کدوماست| لیست کن)?")
        private val unnamed = Regex(".*پروژه (?:جدیدم|جدید|نامشخص|نامعلوم) (?:یه |یک )?(?:کار|تسک) (?:ثبت|اضافه) کن")

        // Trash commands
        private val emptyTrashCmd = Regex("^(?:سطل(?: بازیابی| زباله)?|تراش) (?:رو |را )?(?:خالی|پاک) کن$|^(?:همهٔ |همه )?(?:کارهای|تسک‌های) (?:سطل|حذف‌شده) (?:رو |را )?(?:برای همیشه )?(?:حذف|پاک) کن$")
        private val restoreTaskCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:از سطل(?: بازیابی| زباله)? )?(?:بازیابی کن|برگردون|برگردان|ریکاور کن|از سطل دربیار)")
        private val purgeTaskCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:برای همیشه|به صورت دائمی|از سطل(?: بازیابی)?) (?:حذف|پاک) کن")

        // Section lifecycle commands
        private val createSectionCmd = Regex(
            "(?:توی|تو|در|داخل|برای) پروژه(?: ی|ٔ)? (.+?) (?:یه |یک )?(?:سکشن|بخش)(?: جدید)? (?:به اسم |به نام )?(.+?) (?:بساز|ایجاد کن|اضافه کن|درست کن)" +
                "|(?:یه |یک )?(?:سکشن|بخش)(?: جدید)? (?:به اسم |به نام )?(.+?) (?:توی|تو|در|داخل|برای) پروژه(?: ی|ٔ)? (.+?) (?:بساز|ایجاد کن|اضافه کن|درست کن)" +
                "|(?:ساخت|ایجاد) (?:سکشن|بخش)(?: جدید)? (?:به اسم |به نام )?(.+?) (?:توی|تو|در|داخل|برای) پروژه(?: ی|ٔ)? (.+)"
        )
        private val renameSectionCmd = Regex(
            "(?:اسم |نام )(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)" +
                "|(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:رو |را )?(?:تغییر نام|تغییر اسم) بده (?:به )?(.+)"
        )
        private val moveSectionCmd = Regex("(?:سکشن|بخش) (.+?) (?:رو |را )?(?:منتقل کن|انتقال بده|ببر|جابجا کن|جابه‌جا کن) (?:به |توی |تو |در )پروژه(?: ی|ٔ)? (.+)")
        private val duplicateSectionCmd = Regex("(?:از )?(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:یه |یک )?کپی (?:بگیر|بساز|درست کن)(?: (?:به اسم |به نام )?(.+?))?(?: (?:توی|تو|در) پروژه(?: ی|ٔ)? (.+))?|(?:سکشن|بخش) (.+?) (?:رو |را )?کپی کن(?: (?:توی|تو|در) پروژه(?: ی|ٔ)? (.+))?")
        private val archiveSectionCmd = Regex("(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:رو |را )?(?:بایگانی|آرشیو) کن")
        private val unarchiveSectionCmd = Regex("(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:رو |را )?(?:از (?:بایگانی|آرشیو) (?:دربیار|خارج کن)|بازگردانی کن|فعال کن)")
        private val reorderSectionCmd = Regex("(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:رو |را )?(?:ببر |بیار )?(بالاتر|بالا|پایین‌تر|پایین تر|پایین)(?: ببر| بیار| بذار)?")
        private val deleteSectionCmd = Regex("(?:سکشن|بخش) (.+?)(?: توی پروژه(?: ی|ٔ)? (.+?))? (?:رو |را )?(?:حذف|پاک) کن")

        // Project lifecycle patterns
        private val createProject = Regex(
            "(?:(?:یه |یک )?پروژه(?: ی|ٔ)? (?:جدید )?(?:به اسم|به نام) (.+?) (?:بساز|ایجاد کن|درست کن|اضافه کن)(?: (.+))?" +
                "|(?:یه |یک )?پروژه(?: ی|ٔ)? (?:جدید )?(.+?) (?:رو |را )(?:بساز|ایجاد کن|درست کن)(?: (.+))?" +
                "|(?:ساخت|ایجاد) پروژه(?: ی|ٔ)? (?:جدید )?(?:به اسم |به نام )?(.+))"
        )
        private val renameProject = Regex(
            "(?:اسم |نام )پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)" +
                "|پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:تغییر نام|تغییر اسم) بده (?:به )?(.+)"
        )
        private val archiveProject = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:بایگانی|آرشیو) کن")
        private val unarchiveProject = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:از (?:بایگانی|آرشیو) (?:دربیار|خارج کن)|فعال کن)")
        private val deleteProjectMove = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:حذف|پاک) کن و (?:همهٔ |همه )?(?:کارهاش|تسک‌هاش|کاراش) (?:رو |را )?(?:ببر|منتقل کن|انتقال بده) (?:به |توی |تو )پروژه(?: ی|ٔ)? (.+)")
        private val deleteProject = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:(با کارهاش |با تسک‌هاش |با همه کارهاش )?(?:حذف|پاک) کن|(?:حذف|پاک) کن)")
        private val updateProjectColor = Regex("رنگ پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:بذار |بکن |تغییر بده به |عوض کن به )?(سبز|فیروزه‌ای|بنفش|یاسی|نارنجی|آجری|زرد|آبی|سرمه‌ای|قرمز|صورتی|سرخابی)(?: کن| بذار)?")
        private val updateProjectDesc = Regex("(?:توضیحات|توضیح) پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:عوض کن به |تغییر بده به |بذار |بگذار |بنویس )(.+)")
        private val clearProjectDesc = Regex("(?:توضیحات|توضیح) پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:حذف|پاک) کن")
        private val setDefaultProj = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?(?:پروژه(?: ی|ٔ)? )?پیش‌?فرض کن")
        private val unsetDefaultProj = Regex("پروژه(?: ی|ٔ)? (.+?) (?:رو |را )?از پیش‌?فرض (?:دربیار|بردار|خارج کن)")
        private val addProjTerms = Regex("(?:به )پروژه(?: ی|ٔ)? (.+?) (?:نام(?: های)? (?:دیگر|مستعار)|نام مستعار|کلیدواژه‌های?|کلمات کلیدی|کلمه کلیدی) (.+?) (?:رو |را )?اضافه کن|(?:نام مستعار|کلیدواژه(?: ی)?|کلمه کلیدی) (.+?) (?:رو |را )?به پروژه(?: ی|ٔ)? (.+?) اضافه کن")
        private val removeProjTerms = Regex("(?:نام مستعار|کلیدواژه(?: ی)?|کلمه کلیدی) (.+?) (?:رو |را )?از پروژه(?: ی|ٔ)? (.+?) (?:حذف|پاک|بردار) کن")

        // Task extended single commands
        private val statusCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار|بگذار|ببر) (?:توی |در |به )?(در حال انجام|در انتظار|بایگانی|آرشیو)|وضعیت (?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار|بگذار|ببر|تغییر بده|عوض کن|بکن) (?:به |روی )?(در حال انجام|در انتظار|بعدی|ورودی|بایگانی|آرشیو|تکمیل شده|تکمیل‌شده)(?: کن| بذار)?")
        private val clearDescCmd = Regex("(?:توضیحات|توضیح|یادداشت) (?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف|پاک|خالی) کن")
        private val appendDescCmd = Regex("به (?:توضیحات|توضیح|یادداشت) (?:کار |تسک )?(.+?) اضافه کن (.+)")
        private val clearSectionCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:از سکشن|از بخش) (?:دربیار|حذف کن|خارج کن)|(?:کار |تسک )?(.+?) (?:رو |را )?بذار بدون سکشن")
        private val repeatEditCmd = Regex("تکرار (?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف کن|پاک کن|بردار|متوقف کن|لغو کن|بذار (.+)|تغییر بده به (.+)|عوض کن به (.+)|تنظیم کن روی (.+))")
        private val setRepeatDirectCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:تکرارش کن |بذار تکرار بشه )(هر روز|روزانه|هر هفته.*|هفتگی|هر ماه.*|ماهانه.*|هر سال.*|سالانه.*|هر دو هفته.*)")
        private val clearReminderCmd = Regex("(?:یادآورهای|یادآور|هشدار|آلارم) (?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف کن|پاک کن|خاموش کن|بردار|لغو کن)")
        private val snoozeReminderCmd = Regex("(?:یادآور|هشدار|موعد) (?:کار |تسک )?(.+?) (?:رو |را )?($num|[0-9۰-۹]+|نیم|ربع) (دقیقه|ساعت) (?:عقب بنداز|به تعویق بنداز|اسنوز کن|تمدید کن)")
        private val setReminderCmd = Regex("(?:برای )?(?:کار |تسک )?(.+?) یادآور (.+?) (?:بذار|بگذار|تنظیم کن|اضافه کن)|یادآور (?:کار |تسک )?(.+?) (?:رو |را )?(?:بذار|تنظیم کن) (?:روی |به )?(.+)")
        private val clearTagsCmd = Regex("(?:همهٔ |همه )?(?:برچسب‌های|برچسب های|تگ‌های|تگ های) (?:کار |تسک )?(.+?) (?:رو |را )?(?:حذف کن|پاک کن|بردار)")
        private val addTagsCmd = Regex("(?:به )?(?:کار |تسک )?(.+?) (?:برچسب|تگ)(?:‌های| های)? (.+?) (?:رو |را )?(?:اضافه کن|بذار|بزن)|(?:برچسب|تگ)(?:‌های| های)? (.+?) (?:رو |را )?(?:به|روی) (?:کار |تسک )?(.+?) (?:اضافه کن|بذار|بزن)")
        private val removeTagsCmd = Regex("(?:برچسب|تگ)(?:‌های| های)? (.+?) (?:رو |را )?از (?:کار |تسک )?(.+?) (?:حذف کن|پاک کن|بردار)")
        private val addSubtaskCmd = Regex("(?:به |برای )?(?:کار |تسک )?(.+?) زیرکار(?:های)? (.+?) (?:رو |را )?(?:اضافه کن|بذار|بساز)|زیرکار (.+?) (?:رو |را )?به (?:کار |تسک )?(.+?) اضافه کن")
        private val completeSubtaskCmd = Regex("زیرکار (.+?) (?:توی |در |از )(?:کار |تسک )?(.+?) (?:رو |را )?(?:تیک بزن|تکمیل کن|انجام شد|ببند)|تیک زیرکار (.+?) (?:توی |در |از )(?:کار |تسک )?(.+?) (?:رو |را )?بزن")
        private val reopenSubtaskCmd = Regex("زیرکار (.+?) (?:توی |در |از )(?:کار |تسک )?(.+?) (?:رو |را )?(?:باز کن|از تیک دربیار)|تیک زیرکار (.+?) (?:توی |در |از )(?:کار |تسک )?(.+?) (?:رو |را )?بردار")
        private val removeSubtaskCmd = Regex("زیرکار (.+?) (?:رو |را )?از (?:کار |تسک )?(.+?) (?:حذف کن|پاک کن|بردار)")
        private val renameSubtaskCmd = Regex("(?:اسم |عنوان )زیرکار (.+?) (?:توی |در |از )(?:کار |تسک )?(.+?) (?:رو |را )?(?:عوض کن|تغییر بده|بذار) (?:به )?(.+)")
        private val shiftScheduleCmd = Regex("(?:کار |تسک |موعد |تاریخ |ساعت )?(.+?) (?:رو |را )?($num|[0-9۰-۹]+|یک|یه|دو|سه|چهار|پنج|هفت|نیم|ربع) (روز|هفته|ماه|ساعت|دقیقه) (?:بنداز |ببر )?(عقب|جلو|به تعویق بنداز|زودتر کن|دیرتر کن)")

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
        private val compoundHead = Regex("^(?:کار |تسک )?(.+?) (?:رو |را )(.+)$")
        private val spacesRegex = Regex("[ \\t]+")
        private val listSepRegex = Regex("(?:\\s+و\\s+|\\s*[،,]\\s*)")
        private val num get() = SpokenClock.num
        private val reminderOffsetFallbackRegex by lazy { Regex("(نیم|ربع|$num|[0-9]+) (دقیقه|ساعت) (?:قبل|زودتر|پیش)") }
        private val destProjRegex = Regex("(?:پروژه(?: ی|ٔ)? )(.+?)(?= +(?:سکشن|بخش|برای|و )|$)")
        private val destSecRegex = Regex("(?:سکشن|بخش|section) (.+?)(?= +(?:پروژه|برای|و )|$)", RegexOption.IGNORE_CASE)
        private val dateTimeTailRegex by lazy { Regex("^(.+?) +((?:${DayParts.phrase} +)?(?:${SpokenClock.expression}|${DayParts.phrase}))$") }
        private val createProjColorRegex = Regex("(?:با )?رنگ (سبز|فیروزه‌ای|بنفش|یاسی|نارنجی|آجری|زرد|آبی|سرمه‌ای|قرمز|صورتی|سرخابی)")
        private val createProjDescRegex = Regex("(?:با )?(?:توضیحات|توضیح) ([^،؛]+)")
        private val createProjKwRegex = Regex("(?:با )?(?:کلیدواژه(?:‌های)?|کلمات کلیدی) ([^،؛]+?)(?= و رنگ| و پیش| و توضیح|$)")
        private val createProjAliasRegex = Regex("(?:با )?(?:نام مستعار|نام‌های دیگر) ([^،؛]+?)(?= و رنگ| و پیش| و کلید|$)")
        private val compoundBoundaryRegex = Regex(" +و +(?=(?:تاریخش|موعدش|مهلتش|ساعتش|زمانش|اولویتش|وضعیتش|تکرارش|یادآورش|پروژه(?:‌اش|اش)?|بخشش|سکشش|اسمش|عنوانش|توضیحاتش|توضیحش|یادداشتش|برچسب|تگ|زیرکار|ببرش|ببر|منتقل|انتقال|جابجا|جابه‌جا|عوض|تغییر|بذار|بگذار|بکن|کپی|برای|به|توی|تو|در|فوری|مهم|ساعت|تاریخ|مهلت|تکرار|یادآور|وضعیت)(?![\\p{L}\\p{N}‌]))")
        private val cmpCopyHeadRegex = Regex("^(?:کن|بگیر|بذار|بگذار)\\s*")
        private val cmpCopyDestRegex = Regex("(?:به |توی |تو |در |داخل )?((?:پروژه|سکشن|بخش|ورودی).+)")
        private val cmpClearSecRegex = Regex("^(?:از سکشن|از بخش) (?:دربیار|حذف کن|خارج کن)|بدون سکشن")
        private val cmpMoveVerbRegex = Regex("^(?:ببرش|ببر|منتقل کن|انتقال بده|جابجا کن|جابه‌جا کن|بنداز|بذار|بگذار)(?![\\p{L}\\p{N}‌])")
        private val cmpMoveLeadRegex = Regex("^(?:به |توی |تو |در |داخل )?(?:پروژه|سکشن|بخش|ورودی).*")
        private val cmpMoveStripRegex = Regex("^(?:ببرش|ببر|منتقل کن|انتقال بده|جابجا کن|جابه‌جا کن|بنداز|بذار|بگذار)\\s*(?:به |توی |تو |در |داخل )?")
        private val cmpRenameRegex = Regex("^(?:اسمش|عنوانش|نامش) (?:رو |را )?(?:عوض کن|تغییر بده|بذار|بگذار|بکن) (?:به |روی )?(.+)$")
        private val cmpRenameAltRegex = Regex("^(?:تغییر نام|تغییر عنوان) (?:بده|کن) (?:به )?(.+)$")
        private val cmpClearDescRegex = Regex("^(?:توضیحاتش|توضیحش|یادداشتش) (?:رو |را )?(?:حذف|پاک|خالی) کن$")
        private val cmpAppendDescRegex = Regex("^به (?:توضیحاتش|توضیحش|یادداشتش) اضافه کن (.+)$")
        private val cmpDescRegex = Regex("^(?:توضیحاتش|توضیحش|یادداشتش) (?:رو |را )?(?:عوض کن به |تغییر بده به |بذار |بگذار |بنویس |اضافه کن )(.+)$")
        private val cmpPrioRegex = Regex("^(?:اولویتش|اولویت) (?:رو |را )?(?:بذار روی |ببر روی |عوض کن به |تغییر بده به |بکن )?(فوری|مهم|بالا|معمولی|متوسط|عادی|کم اهمیت|پایین|کم)(?: کن| بذار)?$")
        private val cmpStatusRegex = Regex("^(?:وضعیتش|وضعیت) (?:رو |را )?(?:بذار|بگذار|ببر|تغییر بده|عوض کن|بکن)? ?(?:به |روی )?(در حال انجام|در انتظار|بعدی|ورودی|بایگانی|آرشیو|تکمیل شده)(?: کن| بذار)?$")
        private val cmpClearRepRegex = Regex("^(?:تکرارش|تکرار) (?:رو |را )?(?:حذف کن|پاک کن|بردار|متوقف کن|لغو کن)$")
        private val cmpSetRepRegex = Regex("^(?:تکرارش|تکرار) (?:رو |را )?(?:بذار |تنظیم کن روی |تغییر بده به |عوض کن به )?(.+)$")
        private val cmpClearRemRegex = Regex("^(?:یادآورش|یادآورهاش|یادآور) (?:رو |را )?(?:حذف کن|پاک کن|خاموش کن|بردار)$")
        private val cmpSetRemRegex = Regex("^(?:یادآورش|یادآور|براش یادآور) (?:رو |را )?(?:بذار |تنظیم کن )?(.+?)(?: بذار| تنظیم کن)?$")
        private val cmpClearTagsRegex = Regex("^(?:همهٔ |همه )?(?:برچسب‌هاش|برچسب هاش|تگ‌هاش) (?:رو |را )?(?:حذف کن|پاک کن|بردار)$")
        private val cmpAddTagsRegex = Regex("^(?:بهش )?(?:برچسب|تگ) (.+?) (?:رو |را )?(?:اضافه کن|بذار|بزن)$")
        private val cmpRemTagsRegex = Regex("^(?:برچسب|تگ) (.+?) (?:رو |را )?(?:حذف کن|پاک کن|بردار)$")
        private val cmpAddSubRegex = Regex("^(?:بهش )?زیرکار(?:های)? (.+?) (?:رو |را )?(?:اضافه کن|بذار|بساز)$")
        private val cmpClearTimeRegex = Regex("^(?:ساعتش|زمانش) (?:رو |را )?(?:حذف کن|پاک کن|بردار)$")
        private val cmpClearDateRegex = Regex("^(?:تاریخش|مهلتش|موعدش) (?:رو |را )?(?:حذف کن|پاک کن|بردار)$")
        private val cmpWhenLeadRegex = Regex("^(?:تاریخش|موعدش|مهلتش|ساعتش|زمانش|تاریخ|ساعت) (?:رو |را )?(?:بنداز|بذار|بگذار|عوض کن|تغییر بده|بکن)?\\s*(?:به |برای |روی )?")
        private val cmpWhenTrailRegex = Regex(" (?:بذار|بگذار|کن|بنداز)$")
        private val archiveTaskCmd = Regex("(?:کار |تسک )?(.+?) (?:رو |را )?(?:بایگانی|آرشیو) کن")
        private val smartFilterQueryRegex = Regex("^(?:کارهای |کارای |برنامهٔ |برنامه‌ی |برنامه |لیست کارهای |فهرست کارهای )?(این هفته|هفته جاری|هفته‌ام|عقب[ ‌]?افتاده|تاخیری|تأخیری|بدون تاریخ|بی[ ‌]?تاریخ|در حال انجام|در انتظار|فوری|خیلی فوری|مهم|تکمیل[ ‌]?شده|انجام[ ‌]?شده|بایگانی[ ‌]?شده|همه کارها|همه کارا)(?: رو نشون بده| رو بیار| چیه| چیان| چیاست| چیا هستن| کدوماست| کدوم‌هاست| لیست کن)?$|^(?:این هفته|هفته جاری) (?:چه کارهایی|چه کارایی|چیا|چی|چه برنامه[‌ ]?ای) دارم$")
        private val combinedProjectFilterQueryRegex = Regex("^(?:کارهای |کارای |برنامهٔ |برنامه‌ی |برنامه |لیست کارهای |فهرست کارهای )(امروز|فردا|این هفته|هفته جاری|عقب[ ‌]?افتاده|تاخیری|تأخیری|بدون تاریخ|بی[ ‌]?تاریخ|در حال انجام|در انتظار|فوری|خیلی فوری|مهم|تکمیل[ ‌]?شده|انجام[ ‌]?شده|بایگانی[ ‌]?شده) (?:توی |تو |در |برای )?پروژه(?: ی|ٔ)? (.+?)(?: رو نشون بده| رو بیار| چیه| چیان| چیاست| چیا هستن| کدوماست| کدوم‌هاست| لیست کن)?$")
        private val projectTasksQueryRegex = Regex("^(?:کارهای |کارای |لیست کارهای )پروژه(?: ی|ٔ)? (.+?)(?: رو نشون بده| رو بیار| چیه| چیاست| چیا هستن| کدوماست)?$")
        private val politePrefixRegex = Regex("^(?:سلام|خب|ببین|ببینید|راستی|راستش|یه لحظه|یه کاری کن|اگه میشه|اگه می‌شه|اگر میشه|اگر می‌شه|اگه زحمتی نیست|یه لطفی کن|لطف کن|لطفا|لطفاً|بی‌زحمت|بی زحمت|یه زحمت بکش|زحمت بکش|ممنون می‌شم|ممنون میشم|ممنون می‌شوم|میشه لطفا|می‌شه لطفاً|می‌شه|میشه|می‌تونی|میتونی|می‌خواستم|میخواستم|برام|بهم|واسم)[،,:\\s]+")
        private val politeSuffixRegex = Regex("[،,\\s]+(?:لطفا|لطفاً|بی‌زحمت|بی زحمت|ممنون|ممنونم|مرسی|ممنون می‌شم|ممنون میشم|دیگه لازم نیست|دیگه|برام|بهم|واسم|باشه|اوکی)[.؟?!]*$")

        private fun hasPersianScript(text: String): Boolean {
            for (ch in text) {
                if (ch in '\u0600'..'\u06FF' || ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFF') return true
            }
            return false
        }

        private fun firstNonEmpty(vararg values: String) = values.firstOrNull { it.isNotBlank() }.orEmpty().trim()

        private fun parsePriority(word: String): String? = when (word.trim()) {
            "فوری", "اضطراری", "خیلی فوری", "فوری تر", "فوری‌تر" -> "urgent"
            "مهم", "بالا", "خیلی مهم", "اولویت بالا", "بالا ببر", "زیاد کن", "مهم تر", "مهم‌تر" -> "high"
            "کم اهمیت", "پایین", "کم", "اولویت پایین", "کم کن", "بیار پایین", "کم اهمیت تر", "کم‌اهمیت‌تر" -> "low"
            "معمولی", "متوسط", "عادی" -> "normal"
            else -> null
        }

        private fun parseColor(word: String): Int? = when (word.trim()) {
            "سبز", "فیروزه‌ای" -> 0
            "بنفش", "یاسی" -> 1
            "نارنجی", "آجری", "زرد" -> 2
            "آبی", "سرمه‌ای" -> 3
            "قرمز", "صورتی", "سرخابی" -> 4
            else -> null
        }

        private fun parseStatus(word: String): String? = when (Persian.normalize(word).trim()) {
            "در حال انجام" -> "IN_PROGRESS"
            "در انتظار" -> "WAITING"
            "بعدی" -> "NEXT"
            "ورودی", "خودکار" -> "INBOX"
            "بایگانی", "آرشیو" -> "ARCHIVED"
            "تکمیل شده" -> "COMPLETED"
            else -> null
        }

        private fun cleanEntityName(raw: String): String =
            raw.trim().removePrefix("«").removeSuffix("»").removePrefix("\"").removeSuffix("\"").trim()

        private fun parseListValues(raw: String): List<String> =
            raw.split(listSepRegex)
                .map { cleanEntityName(it).removePrefix("@").trim() }
                .filter { it.isNotBlank() }
                .distinct()

        private fun parseReminderOffsets(raw: String): List<Int>? {
            val norm = Persian.normalize(raw).trim()
            if (norm.contains("سر موعد") || norm.contains("همان موقع")) {
                val extra = SpokenAlert.offset.findAll(norm).map { SpokenAlert.minutes(it) }.toList()
                return (extra + 0).distinct()
            }
            val found = SpokenAlert.offset.findAll(norm).map { SpokenAlert.minutes(it) }.distinct().toList()
            if (found.isNotEmpty()) return found
            // Also accept «نیم ساعت قبل» / «۱۰ دقیقه قبل» without full phrasing
            val m = reminderOffsetFallbackRegex.find(norm) ?: return null
            val amount = when (m.groupValues[1]) {
                "نیم" -> 30
                "ربع" -> 15
                else -> (SpokenClock.number(m.groupValues[1]) ?: m.groupValues[1].toIntOrNull() ?: return null) *
                    if (m.groupValues[2] == "ساعت") 60 else 1
            }
            return listOf(-amount)
        }

        private fun parseRepeatExpression(raw: String, today: LocalDate): String? {
            val norm = SpeechText.normalizeCompounds(raw).trim()
            if (norm.isBlank()) return null
            val parsed = QuickParser.parse("$norm پیگیری", today, emptyList()).singleOrNull()
            return parsed?.repeatFor(parsed.date ?: today)
        }

        private fun parseDestinationTail(raw: String): Triple<String?, String?, Boolean> {
            val text = Persian.normalize(raw).trim()
            if (text == "ورودی" || text.endsWith(" ورودی") || text == "بدون پروژه" || text.startsWith("ورودی ")) {
                return Triple(null, null, true)
            }
            var proj: String? = null
            var sec: String? = null
            val projMatch = destProjRegex.find(text)
            if (projMatch != null) {
                proj = cleanEntityName(projMatch.groupValues[1])
            }
            val secMatch = destSecRegex.find(text)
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
            val tail = dateTimeTailRegex.matchEntire(cleaned)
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
            val hint = RelativeDates.resolve(cleaned, today)
            if (hint.day != null && hint.through == null) return hint.day to null
            QuickParser.resolveDateTime(cleaned, today, prefs)?.let { (d, t) ->
                if (d != null || t != null) return d to t
            }
            val timeCandidate = if (cleaned.startsWith("ساعت ") || cleaned.contains(":")) cleaned else "ساعت $cleaned"
            val parsedTime = QuickParser.parse("فردا $timeCandidate پیگیری", today, emptyList(), schedulePrefs = prefs).singleOrNull()
            if (parsedTime != null && !parsedTime.defaultedTime && parsedTime.ambiguousHour == null && !parsedTime.needsReview && parsedTime.time != null) {
                return null to parsedTime.time
            }
            return null
        }

        private fun parseTrashCommand(text: String): LocalCommand? {
            if (emptyTrashCmd.matches(text)) return LocalCommand("empty_trash")
            purgeTaskCmd.matchEntire(text)?.let { m ->
                val t = cleanEntityName(m.groupValues[1])
                if (t.isNotBlank()) return LocalCommand("purge_task", target = t)
            }
            restoreTaskCmd.matchEntire(text)?.let { m ->
                val t = cleanEntityName(m.groupValues[1])
                if (t.isNotBlank()) return LocalCommand("restore_task", target = t)
            }
            return null
        }

        private fun parseSectionCommand(text: String): LocalCommand? {
            createSectionCmd.matchEntire(text)?.let { m ->
                val proj = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[4], m.groupValues[6]))
                val sec = cleanEntityName(firstNonEmpty(m.groupValues[2], m.groupValues[3], m.groupValues[5]))
                if (proj.isNotBlank() && sec.isNotBlank()) {
                    return LocalCommand("create_section", target = sec, newSectionName = sec, sectionProjectName = proj)
                }
            }
            renameSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[4]))
                val proj = cleanEntityName(firstNonEmpty(m.groupValues[2], m.groupValues[5])).ifBlank { null }
                val newName = cleanEntityName(firstNonEmpty(m.groupValues[3], m.groupValues[6]))
                if (sec.isNotBlank() && newName.isNotBlank()) {
                    return LocalCommand("rename_section", target = sec, targetSectionName = sec, newSectionName = newName, sectionProjectName = proj)
                }
            }
            moveSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(m.groupValues[1])
                val destProj = cleanEntityName(m.groupValues[2])
                if (sec.isNotBlank() && destProj.isNotBlank()) {
                    return LocalCommand("move_section", target = sec, targetSectionName = sec, destinationProject = destProj)
                }
            }
            duplicateSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[5]))
                val srcProj = cleanEntityName(m.groupValues[2]).ifBlank { null }
                val copyName = cleanEntityName(m.groupValues[3]).ifBlank { null }
                val destProj = cleanEntityName(firstNonEmpty(m.groupValues[4], m.groupValues[6])).ifBlank { null }
                if (sec.isNotBlank()) {
                    return LocalCommand("duplicate_section", target = sec, targetSectionName = sec, sectionProjectName = srcProj, newSectionName = copyName, destinationProject = destProj)
                }
            }
            unarchiveSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(m.groupValues[1])
                val proj = cleanEntityName(m.groupValues[2]).ifBlank { null }
                if (sec.isNotBlank()) return LocalCommand("unarchive_section", target = sec, targetSectionName = sec, sectionProjectName = proj)
            }
            archiveSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(m.groupValues[1])
                val proj = cleanEntityName(m.groupValues[2]).ifBlank { null }
                if (sec.isNotBlank()) return LocalCommand("archive_section", target = sec, targetSectionName = sec, sectionProjectName = proj)
            }
            reorderSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(m.groupValues[1])
                val proj = cleanEntityName(m.groupValues[2]).ifBlank { null }
                val dir = if (m.groupValues[3].startsWith("بالا")) -1 else 1
                if (sec.isNotBlank()) return LocalCommand("reorder_section", target = sec, targetSectionName = sec, sectionProjectName = proj, reorderDelta = dir)
            }
            deleteSectionCmd.matchEntire(text)?.let { m ->
                val sec = cleanEntityName(m.groupValues[1])
                val proj = cleanEntityName(m.groupValues[2]).ifBlank { null }
                if (sec.isNotBlank()) return LocalCommand("delete_section", target = sec, targetSectionName = sec, sectionProjectName = proj)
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
            deleteProjectMove.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                val destProj = cleanEntityName(m.groupValues[2])
                if (name.isNotBlank() && destProj.isNotBlank() && !hasTaskMarker(name)) {
                    return LocalCommand("delete_project", target = name, projectTarget = name, keepTasksOnDelete = false, deleteProjectMoveTo = destProj)
                }
            }
            deleteProject.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                val withTasks = m.groupValues[2].isNotBlank() || text.contains("با کارهاش") || text.contains("با تسک‌هاش")
                if (name.isNotBlank() && !hasTaskMarker(name)) return LocalCommand("delete_project", target = name, projectTarget = name, keepTasksOnDelete = !withTasks)
            }
            updateProjectColor.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                val color = parseColor(m.groupValues[2])
                if (name.isNotBlank() && color != null && !hasTaskMarker(name)) {
                    return LocalCommand("update_project", target = name, projectTarget = name, projectColor = color)
                }
            }
            clearProjectDesc.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                if (name.isNotBlank() && !hasTaskMarker(name)) {
                    return LocalCommand("update_project", target = name, projectTarget = name, clearProjectDescription = true)
                }
            }
            updateProjectDesc.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                val desc = cleanEntityName(m.groupValues[2])
                if (name.isNotBlank() && desc.isNotBlank() && !hasTaskMarker(name)) {
                    return LocalCommand("update_project", target = name, projectTarget = name, projectDescription = desc)
                }
            }
            unsetDefaultProj.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                if (name.isNotBlank() && !hasTaskMarker(name)) {
                    return LocalCommand("update_project", target = name, projectTarget = name, setDefaultProject = false)
                }
            }
            setDefaultProj.matchEntire(text)?.let { m ->
                val name = cleanEntityName(m.groupValues[1])
                if (name.isNotBlank() && !hasTaskMarker(name)) {
                    return LocalCommand("update_project", target = name, projectTarget = name, setDefaultProject = true)
                }
            }
            addProjTerms.matchEntire(text)?.let { m ->
                val name = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[4]))
                val termsRaw = firstNonEmpty(m.groupValues[2], m.groupValues[3])
                val terms = parseListValues(termsRaw)
                if (name.isNotBlank() && terms.isNotEmpty() && !hasTaskMarker(name)) {
                    val isAlias = text.contains("نام")
                    return LocalCommand(
                        "update_project", target = name, projectTarget = name,
                        addProjectAliases = if (isAlias) terms else emptyList(),
                        addProjectKeywords = if (isAlias) emptyList() else terms,
                    )
                }
            }
            removeProjTerms.matchEntire(text)?.let { m ->
                val terms = parseListValues(m.groupValues[1])
                val name = cleanEntityName(m.groupValues[2])
                if (name.isNotBlank() && terms.isNotEmpty() && !hasTaskMarker(name)) {
                    val isAlias = text.contains("نام")
                    return LocalCommand(
                        "update_project", target = name, projectTarget = name,
                        removeProjectAliases = if (isAlias) terms else emptyList(),
                        removeProjectKeywords = if (isAlias) emptyList() else terms,
                    )
                }
            }
            createProject.matchEntire(text)?.let { m ->
                val name = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[2], m.groupValues[4]))
                val tail = m.groupValues[3].trim()
                val words = name.split(' ').filter { it.isNotBlank() }
                if (name.isNotBlank() && !hasTaskMarker(name) && words.size in 1..6 && name !in listOf("جدید", "جدیدم", "نامشخص", "نامعلوم") && !text.contains(" و برای ") && !text.contains(" و یه کار")) {
                    var color: Int? = null
                    var desc: String? = null
                    var isDef: Boolean? = null
                    val keywords = mutableListOf<String>()
                    val aliases = mutableListOf<String>()
                    if (tail.isNotBlank()) {
                        createProjColorRegex.find(tail)?.let { cm ->
                            color = parseColor(cm.groupValues[1])
                        }
                        if (tail.contains("پیش‌فرض") || tail.contains("پیش فرض")) isDef = true
                        createProjDescRegex.find(tail)?.let { dm -> desc = cleanEntityName(dm.groupValues[1]) }
                        createProjKwRegex.find(tail)?.let { km ->
                            keywords += parseListValues(km.groupValues[1])
                        }
                        createProjAliasRegex.find(tail)?.let { am ->
                            aliases += parseListValues(am.groupValues[1])
                        }
                    }
                    return LocalCommand(
                        "create_project",
                        newProjectName = name,
                        projectColor = color,
                        projectDescription = desc,
                        setDefaultProject = isDef,
                        addProjectKeywords = keywords,
                        addProjectAliases = aliases,
                    )
                }
            }
            return null
        }

        private fun parseCompoundEdit(text: String, today: LocalDate, prefs: Map<String, String>): LocalCommand? {
            if (" و " !in text || (" رو " !in text && " را " !in text)) return null
            val m = compoundHead.matchEntire(text) ?: return null
            val hasExplicitTaskPrefix = text.startsWith("کار ") || text.startsWith("تسک ")
            val target = cleanEntityName(m.groupValues[1])
            val rhs = m.groupValues[2].trim()
            if (target.isBlank() || rhs.isBlank()) return null
            val clauses = rhs.split(compoundBoundaryRegex).map { it.trim() }.filter { it.isNotBlank() }
            if (clauses.size < 2) return null

            var isCopy = false
            var newTitle: String? = null
            var newDesc: String? = null
            var appendDesc: String? = null
            var clearDesc = false
            var destProj: String? = null
            var destSec: String? = null
            var clearProj = false
            var clearSec = false
            var date: LocalDate? = null
            var time: LocalTime? = null
            var prio: String? = null
            var clearD = false
            var clearT = false
            var newStatus: String? = null
            var newRepeat: String? = null
            var clearRep = false
            var setReminders: List<Int>? = null
            var clearRem = false
            val addTags = mutableListOf<String>()
            val removeTags = mutableListOf<String>()
            var clearTgs = false
            val addSubtasks = mutableListOf<String>()
            var recognizedClauses = 0

            for (clause in clauses) {
                val c = clause.removePrefix("و ").trim()
                val renameMatch = cmpRenameRegex.matchEntire(c) ?: cmpRenameAltRegex.matchEntire(c)
                val appendDescMatch = cmpAppendDescRegex.matchEntire(c)
                val descMatch = cmpDescRegex.matchEntire(c)
                val prioMatch = cmpPrioRegex.matchEntire(c)
                val statusMatch = cmpStatusRegex.matchEntire(c)
                val setRepMatch = cmpSetRepRegex.matchEntire(c)
                val setRemMatch = cmpSetRemRegex.matchEntire(c)
                val addTagsMatch = cmpAddTagsRegex.matchEntire(c)
                val remTagsMatch = cmpRemTagsRegex.matchEntire(c)
                val addSubMatch = cmpAddSubRegex.matchEntire(c)
                when {
                    c.contains("کپی") -> {
                        isCopy = true
                        recognizedClauses++
                        val after = c.substringAfter("کپی", "").replace(cmpCopyHeadRegex, "").trim()
                        if (after.isNotBlank()) {
                            val destMatch = cmpCopyDestRegex.find(after)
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
                    cmpClearSecRegex.containsMatchIn(c) -> {
                        clearSec = true
                        recognizedClauses++
                    }
                    cmpMoveVerbRegex.containsMatchIn(c) &&
                        (c.contains("پروژه") || c.contains("سکشن") || c.contains("بخش") || c.contains("ورودی")) -> {
                        val tail = c.replace(cmpMoveStripRegex, "")
                        val (p, s, clr) = parseDestinationTail(tail)
                        destProj = p ?: destProj
                        destSec = s ?: destSec
                        clearProj = clearProj || clr
                        recognizedClauses++
                    }
                    renameMatch != null -> {
                        newTitle = cleanEntityName(renameMatch.groupValues[1])
                        recognizedClauses++
                    }
                    cmpClearDescRegex.matches(c) -> {
                        clearDesc = true
                        recognizedClauses++
                    }
                    appendDescMatch != null -> {
                        appendDesc = cleanEntityName(appendDescMatch.groupValues[1])
                        recognizedClauses++
                    }
                    descMatch != null -> {
                        newDesc = cleanEntityName(descMatch.groupValues[1])
                        recognizedClauses++
                    }
                    prioMatch != null -> {
                        prio = parsePriority(prioMatch.groupValues[1])
                        if (prio != null) recognizedClauses++
                    }
                    c in listOf("فوری کن", "مهم کن", "فوری بذار", "مهم بذار") -> {
                        prio = parsePriority(c.substringBefore(' '))
                        if (prio != null) recognizedClauses++
                    }
                    statusMatch != null -> {
                        newStatus = parseStatus(statusMatch.groupValues[1])
                        if (newStatus != null) recognizedClauses++
                    }
                    cmpClearRepRegex.matches(c) -> {
                        clearRep = true
                        recognizedClauses++
                    }
                    setRepMatch != null -> {
                        val r = parseRepeatExpression(setRepMatch.groupValues[1], today)
                        if (r != null) { newRepeat = r; recognizedClauses++ }
                    }
                    cmpClearRemRegex.matches(c) -> {
                        clearRem = true
                        recognizedClauses++
                    }
                    setRemMatch != null -> {
                        val offs = parseReminderOffsets(setRemMatch.groupValues[1])
                        if (offs != null) { setReminders = offs; recognizedClauses++ }
                    }
                    cmpClearTagsRegex.matches(c) -> {
                        clearTgs = true
                        recognizedClauses++
                    }
                    addTagsMatch != null -> {
                        addTags += parseListValues(addTagsMatch.groupValues[1])
                        recognizedClauses++
                    }
                    remTagsMatch != null -> {
                        removeTags += parseListValues(remTagsMatch.groupValues[1])
                        recognizedClauses++
                    }
                    addSubMatch != null -> {
                        addSubtasks += parseListValues(addSubMatch.groupValues[1])
                        recognizedClauses++
                    }
                    cmpClearTimeRegex.matches(c) -> {
                        clearT = true
                        recognizedClauses++
                    }
                    cmpClearDateRegex.matches(c) -> {
                        clearD = true
                        recognizedClauses++
                    }
                    else -> {
                        val cleanedWhen = c.replace(cmpWhenLeadRegex, "").replace(cmpWhenTrailRegex, "")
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
            // Without an explicit «کار/تسک» prefix, require strong edit intent (at least 2 recognized clauses)
            if (!hasExplicitTaskPrefix && recognizedClauses < 2) return null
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
                appendDescription = appendDesc,
                clearDescription = clearDesc,
                clearSection = clearSec,
                newStatus = newStatus,
                newRepeat = newRepeat,
                clearRepeat = clearRep,
                setReminders = setReminders,
                clearReminders = clearRem,
                addTags = addTags,
                removeTags = removeTags,
                clearTags = clearTgs,
                addSubtasks = addSubtasks,
            )
        }

        fun parse(input: String, today: LocalDate, prefs: Map<String, String> = emptyMap()): LocalCommand? {
            if (input.isBlank() || !hasPersianScript(input)) return null
            val normalizedInput = SpeechText.normalizeColloquial(input)
            val stripPolite = { s: String ->
                var cur = s.trimEnd('.', '!', '?', '؟').trim()
                while (politePrefixRegex.containsMatchIn(cur)) cur = cur.replace(politePrefixRegex, "").trim()
                while (politeSuffixRegex.containsMatchIn(cur)) cur = cur.replace(politeSuffixRegex, "").trim()
                cur
            }
            val zwnjText = stripPolite(normalizedInput.replace(spacesRegex, " "))
            val text = stripPolite(Persian.normalize(normalizedInput))
            if (zwnjText.length < 3) return null
            val speechCheckNeeded = !text.startsWith("کار ") && !text.startsWith("تسک ") && !text.startsWith("پروژه ") &&
                !text.startsWith("اسم پروژه ") && !text.startsWith("نام پروژه ") && !text.startsWith("یه پروژه ") && !text.startsWith("یک پروژه ") &&
                !text.startsWith("سکشن ") && !text.startsWith("بخش ") && !text.startsWith("زیرکار ")
            if (speechCheckNeeded && Communication.isContact(input)) {
                val speech = Communication(input)
                speech.protect(input)
                if (speech.hasContent) return null
            }

            // 1. Trash commands first so «پروژه / سطل» never collides with delete_task
            if ("سطل" in zwnjText || "تراش" in zwnjText || "بازیابی" in zwnjText || "برگرد" in zwnjText || "ریکاور" in zwnjText || "همیشه" in zwnjText || "دائمی" in zwnjText) {
                parseTrashCommand(zwnjText)?.let { return it }
            }

            // 2. Section commands before project/task commands
            if ("سکشن" in zwnjText || "بخش" in zwnjText) {
                parseSectionCommand(zwnjText)?.let { return it }
            }

            // 3. Project lifecycle & editing commands before task commands
            if ("پروژه" in zwnjText) {
                parseProjectCommand(zwnjText)?.let { return it }
            }

            // 4. Compound multi-attribute task commands
            parseCompoundEdit(zwnjText, today, prefs)?.let { return it }

            // 5. Clear date / time / description / repeat / reminders / tags / section before delete_task
            if ("ساعت" in text || "زمان" in text || "تاریخ" in text || "مهلت" in text || "موعد" in text) {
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
            }
            if ("توضیح" in zwnjText || "یادداشت" in zwnjText) {
                clearDescCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    if (target.isNotBlank()) return LocalCommand("update_task", target = target, clearDescription = true)
                }
            }
            if ("سکشن" in zwnjText || "بخش" in zwnjText) {
                clearSectionCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[2]))
                    if (target.isNotBlank()) return LocalCommand("update_task", target = target, clearSection = true)
                }
            }
            if ("یادآور" in text || "هشدار" in text || "آلارم" in text || "موعد" in text) {
                clearReminderCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    if (target.isNotBlank()) return LocalCommand("update_task", target = target, clearReminders = true)
                }
                snoozeReminderCmd.matchEntire(text)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    val amountWord = m.groupValues[2]
                    val unit = m.groupValues[3]
                    val base = when (amountWord) {
                        "نیم" -> 30
                        "ربع" -> 15
                        else -> (SpokenClock.number(amountWord) ?: amountWord.toIntOrNull() ?: 0) * if (unit == "ساعت") 60 else 1
                    }
                    if (target.isNotBlank() && base > 0) {
                        return LocalCommand("update_task", target = target, snoozeMinutes = base)
                    }
                }
                setReminderCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3]))
                    val expr = firstNonEmpty(m.groupValues[2], m.groupValues[4])
                    val offs = parseReminderOffsets(expr)
                    if (target.isNotBlank() && offs != null) {
                        return LocalCommand("update_task", target = target, setReminders = offs)
                    }
                }
            }
            if ("برچسب" in zwnjText || "تگ" in zwnjText) {
                clearTagsCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    if (target.isNotBlank()) return LocalCommand("update_task", target = target, clearTags = true)
                }
                removeTagsCmd.matchEntire(zwnjText)?.let { m ->
                    val tags = parseListValues(m.groupValues[1])
                    val target = cleanEntityName(m.groupValues[2])
                    if (target.isNotBlank() && tags.isNotEmpty()) {
                        return LocalCommand("update_task", target = target, removeTags = tags)
                    }
                }
                addTagsCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[4]))
                    val tags = parseListValues(firstNonEmpty(m.groupValues[2], m.groupValues[3]))
                    if (target.isNotBlank() && tags.isNotEmpty()) {
                        return LocalCommand("update_task", target = target, addTags = tags)
                    }
                }
            }
            if ("تکرار" in zwnjText) {
                repeatEditCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    val ruleRaw = firstNonEmpty(m.groupValues[2], m.groupValues[3], m.groupValues[4], m.groupValues[5])
                    if (target.isNotBlank()) {
                        if (ruleRaw.isBlank()) return LocalCommand("update_task", target = target, clearRepeat = true)
                        val rule = parseRepeatExpression(ruleRaw, today)
                        if (rule != null) return LocalCommand("update_task", target = target, newRepeat = rule)
                    }
                }
                setRepeatDirectCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    val rule = parseRepeatExpression(m.groupValues[2], today)
                    if (target.isNotBlank() && rule != null) return LocalCommand("update_task", target = target, newRepeat = rule)
                }
            }
            if ("زیرکار" in zwnjText) {
                renameSubtaskCmd.matchEntire(zwnjText)?.let { m ->
                    val subFrom = cleanEntityName(m.groupValues[1])
                    val target = cleanEntityName(m.groupValues[2])
                    val subTo = cleanEntityName(m.groupValues[3])
                    if (target.isNotBlank() && subFrom.isNotBlank() && subTo.isNotBlank()) {
                        return LocalCommand("update_task", target = target, renameSubtaskFrom = subFrom, renameSubtaskTo = subTo)
                    }
                }
                completeSubtaskCmd.matchEntire(zwnjText)?.let { m ->
                    val sub = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3]))
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[2], m.groupValues[4]))
                    if (target.isNotBlank() && sub.isNotBlank()) {
                        return LocalCommand("update_task", target = target, completeSubtask = sub)
                    }
                }
                reopenSubtaskCmd.matchEntire(zwnjText)?.let { m ->
                    val sub = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3]))
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[2], m.groupValues[4]))
                    if (target.isNotBlank() && sub.isNotBlank()) {
                        return LocalCommand("update_task", target = target, reopenSubtask = sub)
                    }
                }
                removeSubtaskCmd.matchEntire(zwnjText)?.let { m ->
                    val sub = cleanEntityName(m.groupValues[1])
                    val target = cleanEntityName(m.groupValues[2])
                    if (target.isNotBlank() && sub.isNotBlank()) {
                        return LocalCommand("update_task", target = target, removeSubtask = sub)
                    }
                }
                addSubtaskCmd.matchEntire(zwnjText)?.let { m ->
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[4]))
                    val subs = parseListValues(firstNonEmpty(m.groupValues[2], m.groupValues[3]))
                    if (target.isNotBlank() && subs.isNotEmpty()) {
                        return LocalCommand("update_task", target = target, addSubtasks = subs)
                    }
                }
            }
            if ("در حال انجام" in text || "در انتظار" in text || "بعدی" in text || "ورودی" in text || "بایگانی" in text || "آرشیو" in text || "تکمیل" in text) {
                statusCmd.matchEntire(text)?.let { m ->
                    val target = cleanEntityName(firstNonEmpty(m.groupValues[1], m.groupValues[3]))
                    val status = parseStatus(firstNonEmpty(m.groupValues[2], m.groupValues[4]))
                    if (target.isNotBlank() && status != null) {
                        return if (status == "COMPLETED") LocalCommand("complete_task", target)
                        else LocalCommand("update_task", target = target, newStatus = status)
                    }
                }
            }
            if ("بایگانی" in text || "آرشیو" in text) {
                archiveTaskCmd.matchEntire(text)?.let { m ->
                    val target = cleanEntityName(m.groupValues[1])
                    if (target.isNotBlank() && !target.startsWith("پروژه")) return LocalCommand("update_task", target = target, newStatus = "ARCHIVED")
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
                val target = firstNonEmpty(priorityEdit.groupValues[1], priorityEdit.groupValues[3], priorityEdit.groupValues[5], priorityEdit.groupValues[7])
                val level = firstNonEmpty(priorityEdit.groupValues[2], priorityEdit.groupValues[4], priorityEdit.groupValues[6], priorityEdit.groupValues[8])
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

            // Append / replace description
            appendDescCmd.matchEntire(zwnjText)?.let { m ->
                val target = cleanEntityName(m.groupValues[1])
                val desc = cleanEntityName(m.groupValues[2])
                if (target.isNotBlank() && desc.isNotBlank()) {
                    return LocalCommand("update_task", target = target, appendDescription = desc)
                }
            }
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

            // Relative date/time shift
            shiftScheduleCmd.matchEntire(text)?.let { m ->
                val target = cleanEntityName(m.groupValues[1])
                val numWord = m.groupValues[2]
                val unit = m.groupValues[3]
                val dirWord = m.groupValues[4]
                val backward = dirWord.startsWith("جلو") || dirWord.startsWith("زودتر")
                val sign = if (backward) -1 else 1
                val amount = when (numWord) {
                    "نیم" -> 30
                    "ربع" -> 15
                    else -> SpokenClock.number(numWord) ?: numWord.toIntOrNull() ?: 0
                }
                if (target.isNotBlank() && amount > 0) {
                    return when (unit) {
                        "روز" -> LocalCommand("update_task", target = target, shiftDays = sign * amount)
                        "هفته" -> LocalCommand("update_task", target = target, shiftDays = sign * amount * 7)
                        "ماه" -> LocalCommand("update_task", target = target, shiftDays = sign * amount * 30)
                        "ساعت" -> LocalCommand("update_task", target = target, shiftMinutes = sign * amount * 60)
                        "دقیقه" -> LocalCommand("update_task", target = target, shiftMinutes = sign * amount)
                        else -> null
                    }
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

            // Smart filtered queries
            if ("پروژه" in text) {
                combinedProjectFilterQueryRegex.matchEntire(text)?.let { m ->
                    val f = Persian.normalize(m.groupValues[1]).trim()
                    val pName = cleanEntityName(m.groupValues[2])
                    if (pName.isNotBlank()) {
                        val (qf, qDate) = when {
                            f == "امروز" -> "today" to today
                            f == "فردا" -> "tomorrow" to today.plusDays(1)
                            "هفته" in f -> "week" to null
                            "عقب" in f || "تاخیر" in f || "تأخیر" in f -> "overdue" to null
                            "بدون تاریخ" in f || "بی تاریخ" in f -> "undated" to null
                            "در حال انجام" in f -> "in_progress" to null
                            "در انتظار" in f -> "waiting" to null
                            "فوری" in f -> "urgent" to null
                            "مهم" in f -> "high" to null
                            "تکمیل" in f || "انجام" in f -> "completed" to null
                            "بایگانی" in f -> "archived" to null
                            else -> "all" to null
                        }
                        return LocalCommand("query_tasks", date = qDate, queryFilter = qf, queryProjectName = pName)
                    }
                }
            }
            smartFilterQueryRegex.matchEntire(text)?.let { m ->
                val f = Persian.normalize(m.groupValues[1]).trim()
                val qf = when {
                    f.isBlank() || "هفته" in f -> "week"
                    "عقب" in f || "تاخیر" in f || "تأخیر" in f -> "overdue"
                    "بدون تاریخ" in f || "بی تاریخ" in f -> "undated"
                    "در حال انجام" in f -> "in_progress"
                    "در انتظار" in f -> "waiting"
                    "فوری" in f -> "urgent"
                    "مهم" in f -> "high"
                    "تکمیل" in f || "انجام" in f -> "completed"
                    "بایگانی" in f -> "archived"
                    else -> "all"
                }
                return LocalCommand("query_tasks", queryFilter = qf)
            }
            if ("پروژه" in text) {
                projectTasksQueryRegex.matchEntire(text)?.let { m ->
                    val pName = cleanEntityName(m.groupValues[1])
                    if (pName.isNotBlank()) return LocalCommand("query_tasks", queryFilter = "project", queryProjectName = pName)
                }
            }

            val update = move.matchEntire(text)
            val qMatch = query.matchEntire(text)
            val moveTarget = update?.let { firstNonEmpty(it.groupValues[1], it.groupValues[3], it.groupValues[5]) }
            val day = update?.let { firstNonEmpty(it.groupValues[2], it.groupValues[4], it.groupValues[6]) }
                ?: qMatch?.let { firstNonEmpty(it.groupValues[1], it.groupValues[2]) }
                ?: return parseFlexibleCommand(zwnjText, text, input, today, prefs)
            if (update != null && moveTarget != null) {
                val tail = dateTimeTailRegex.matchEntire(day)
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
            if (resolvedDay == null) {
                return parseFlexibleCommand(zwnjText, text, input, today, prefs) ?: LocalCommand("needs_clarification")
            }
            return if (update == null || moveTarget == null) LocalCommand("query_tasks", date = resolvedDay)
            else LocalCommand("update_task", moveTarget, resolvedDay)
        }

        private val multiTaskGuardRegex = Regex("(?<!\\S)(?:بعدش|سپس|کار بعدی|تسک بعدی|و بعد)(?!\\S)")
        private val queryCueRegex = Regex("(?:چه کارهایی|چه کارایی|چه کاری|چیا داریم|چیا دارم|چی داریم|چی دارم|چی مونده|چیا مونده|چه کارایی مونده|چند تا کار|چندتا کار|کارهام|کارام|برنامه‌ام|برنامه‌م|برنامه چیه|چه خبره|لیست کار|فهرست کار|نشون بده|نشان بده|بهم بگو|بگو ببینم|چیاست|چیا هستن|چیه|کدوماست|کدوما|کدوم کار)")
        private val createVerbGuardRegex = Regex("(?:ثبت کن|اضافه کن|ایجاد کن|بنویس|بساز|یادآوری کن|یادم بنداز|یه کار بذار|یک کار بذار|یه یادآوری)")
        private val flexCompleteTailRegex = Regex("^(.+?)\\s+(?:رو|را)\\s+(?:دیگه )?(?:تیکش رو بزن|تیک بزن|تیک زدم|انجام شده بذار|انجام شد|تکمیل شد|تموم شد|تمومش کن|تموم کردم|ببندش|ببند|بستم|انجامش بده|انجامش دادم|انجام دادم|تکمیلش کن|تکمیل کردم|خطش بزن|خط بزن|اوکی شد|حل شد|ردیف شد)$")
        private val flexCompleteHeadRegex = Regex("^(?:تیک(?: کار| تسک)?\\s+(.+?)(?:\\s+(?:رو|را))?\\s+بزن(?: انجام شد)?|(?:انجام شد|تموم شد|تکمیل شد|ببند|تیک بزن)\\s+(?:کار |تسک )?(.+?)(?:\\s+(?:رو|را))?)$")
        private val flexDeleteTailRegex = Regex("^(.+?)\\s+(?:رو|را)\\s+(?:(?:دیگه )?(?:لازم نیست|نمی ?خوام|نمی ?خواهم) )?(?:حذفش کن|پاکش کن|حذف کن|پاک کن|کنسلش کن|کنسل کن|لغوش کن|لغو کن|بندازش دور|بی‌خیالش شو|بی خیالش شو)$")
        private val flexDeleteHeadRegex = Regex("^(?:کنسل کن|لغو کن|پاک کن|حذف کن)\\s+(?:کار |تسک )?(.+?)(?:\\s+(?:رو|را))?$")
        private val flexRestoreTailRegex = Regex("^(.+?)\\s+(?:رو|را)\\s+(?:از سطل )?(?:برگردونش|برگردون|برگردان|بازیابیش کن|بازیابی کن|ریکاور کن)$")
        private val flexReopenTailRegex = Regex("^(.+?)\\s+(?:رو|را)\\s+(?:دوباره )?(?:بازش کن|باز کن|برگردون به انجام نشده)$")
        private val flexRelClauseRegex = Regex("\\s+که\\s+(?:دیروز|امروز|قبلا|قبلاً|هفته پیش|داشتم|ثبت کردم|گذاشتم|گفتم|نوشتم).*$")
        private val flexShiftRegex = Regex("($num|[0-9۰-۹]+|یک|یه|دو|سه|چهار|پنج|هفت|نیم|ربع)\\s+(روز|هفته|ماه|ساعت|دقیقه)\\s+(?:بنداز(?:ش)?\\s+|ببر(?:ش)?\\s+)?(عقب|جلو|به تعویق بنداز|زودتر(?: کن)?|دیرتر(?: کن)?)")
        private val flexQueryProjRegex = Regex("(?:توی|تو|در|داخل|برای|از)?\\s*پروژه(?: ی|ٔ)?\\s+([^،؟?]+?)(?=\\s+(?:چه |چیا|چی|رو |چند|داریم|دارم|مونده|چیاست|چیه|کدوما|بگو|نشون|نشان|$))")
        private val flexCreationVerbGuard = Regex("(?<!\\S)(?:بفرستم|بخرم|بگیرم|بدم|بنویسم|بسازم|بذارم|بگذارم|بپردازم|برم|ثبت کنم|ایجاد کنم|اضافه کنم)(?!\\S)")
        private fun cleanFlexTarget(raw: String): String {
            var s = cleanEntityName(raw)
                .replace(Regex("^(?:من|لطفا|لطفاً|اون|این|همون)\\s+"), "")
                .replace(Regex("^(?:کار|تسک)\\s+"), "")
                .replace(Regex("^(?:من|اون|این|همون)\\s+"), "")
                .replace(flexRelClauseRegex, "")
                .trim()
            return s
        }

        private fun parseFlexibleCommand(
            zwnjText: String,
            text: String,
            originalInput: String,
            today: LocalDate,
            prefs: Map<String, String>,
        ): LocalCommand? {
            if (multiTaskGuardRegex.containsMatchIn(text)) return null
            val hasExplicitTaskOrContainer = text.startsWith("کار ") || text.startsWith("تسک ") ||
                " کار " in text || " تسک " in text || "پروژه" in text || "سکشن" in text || "بخش" in text
            if (!hasExplicitTaskOrContainer && Communication.isContact(originalInput)) {
                val speech = Communication(originalInput)
                speech.protect(originalInput)
                if (speech.hasContent) return null
            }

            // 1. Flexible natural Persian queries (never when a creation verb is present)
            if (queryCueRegex.containsMatchIn(text) && !createVerbGuardRegex.containsMatchIn(text) && !flexCreationVerbGuard.containsMatchIn(text)) {
                val qProj = flexQueryProjRegex.find(text)?.groupValues?.get(1)?.let(::cleanEntityName)?.takeIf { it.isNotBlank() }
                val (qf, qDate) = when {
                    "عقب" in text || "تاخیر" in text || "تأخیر" in text -> "overdue" to null
                    "بدون تاریخ" in text || "بی تاریخ" in text -> "undated" to null
                    "در حال انجام" in text -> "in_progress" to null
                    "در انتظار" in text -> "waiting" to null
                    "فوری" in text -> "urgent" to null
                    "مهم" in text -> "high" to null
                    "تکمیل" in text || "انجام شده" in text -> "completed" to null
                    "بایگانی" in text || "آرشیو" in text -> "archived" to null
                    "هفته" in text -> "week" to null
                    "فردا" in text -> "tomorrow" to today.plusDays(1)
                    "امروز" in text -> "today" to today
                    else -> {
                        val parsedDate = QuickParser.parse(text, today, emptyList(), voice = true, schedulePrefs = prefs)
                            .singleOrNull()?.date
                        if (parsedDate != null) null to parsedDate
                        else if (qProj != null) "project" to null
                        else if ("برنامه ام" in text || "برنامه م" in text || "برنامه چیه" in text) "today" to today
                        else "all" to null
                    }
                }
                if (qf != null || qDate != null || qProj != null) {
                    return LocalCommand("query_tasks", date = qDate, queryFilter = qf, queryProjectName = qProj)
                }
            }

            // 2. Flexible lifecycle commands (complete / delete / reopen / restore)
            flexCompleteHeadRegex.matchEntire(text)?.let { m ->
                val t = cleanFlexTarget(firstNonEmpty(m.groupValues[1], m.groupValues[2]))
                if (t.isNotBlank()) return LocalCommand("complete_task", target = t)
            }
            flexCompleteTailRegex.matchEntire(text)?.let { m ->
                val t = cleanFlexTarget(m.groupValues[1])
                if (t.isNotBlank() && (hasExplicitTaskOrContainer || " رو " in text || " را " in text)) {
                    return LocalCommand("complete_task", target = t)
                }
            }
            flexDeleteHeadRegex.matchEntire(text)?.let { m ->
                val t = cleanFlexTarget(m.groupValues[1])
                if (t.isNotBlank() && !t.startsWith("پروژه")) {
                    return LocalCommand("delete_task", target = t)
                }
            }
            flexDeleteTailRegex.matchEntire(text)?.let { m ->
                val t = cleanFlexTarget(m.groupValues[1])
                if (t.isNotBlank() && !t.startsWith("پروژه") && (hasExplicitTaskOrContainer || " رو " in text || " را " in text)) {
                    return LocalCommand("delete_task", target = t)
                }
            }
            flexRestoreTailRegex.matchEntire(text)?.let { m ->
                val t = cleanFlexTarget(m.groupValues[1])
                if (t.isNotBlank()) return LocalCommand("restore_task", target = t)
            }
            flexReopenTailRegex.matchEntire(text)?.let { m ->
                val t = cleanFlexTarget(m.groupValues[1])
                if (t.isNotBlank()) return LocalCommand("reopen_task", target = t)
            }

            // 3. Flexible task attribute updates (e.g., «کار X رو تاریخش رو بنداز پس‌فردا» / «ارسال گزارش رو بنداز سه روز دیگه»)
            val hasEditVerb = Regex("(?:بنداز(?:ش)?|ببر(?:ش)?|منتقل کن|انتقال بده|جابجا کن|جابه‌جا کن|عوض کن|تغییر بده|بکن|بذار(?:ش)?|بگذار(?:ش)?)").containsMatchIn(text)
            if (hasEditVerb && (" رو " in text || " را " in text) && !createVerbGuardRegex.containsMatchIn(text) && !flexCreationVerbGuard.containsMatchIn(text)) {
                val headSplit = Regex("^(?:کار |تسک |اون کار |این کار |موعد کار |تاریخ کار |ساعت کار |اولویت کار )?(.+?)\\s+(?:رو|را)\\s+(.+)$").matchEntire(text)
                if (headSplit != null) {
                    val rawTarget = headSplit.groupValues[1]
                    val rhs = headSplit.groupValues[2].trim()
                    val t = cleanFlexTarget(rawTarget)
                    val targetLooksLikeDatePrefix = Regex("^(?:فردا|امروز|پس[ ‌]?فردا|دیروز|ساعت)\\b").containsMatchIn(t)
                    if (t.isNotBlank() && !targetLooksLikeDatePrefix) {
                        var date: LocalDate? = null
                        var time: LocalTime? = null
                        var shiftDays: Int? = null
                        var shiftMinutes: Int? = null
                        var prio: String? = null
                        var destProj: String? = null
                        var destSec: String? = null
                        var clearProj = false

                        val shiftM = flexShiftRegex.find(rhs)
                        if (shiftM != null) {
                            val nWord = shiftM.groupValues[1]
                            val unit = shiftM.groupValues[2]
                            val dir = shiftM.groupValues[3]
                            val sign = if (dir.startsWith("جلو") || dir.startsWith("زودتر")) -1 else 1
                            val amt = when (nWord) {
                                "نیم" -> 30; "ربع" -> 15
                                else -> SpokenClock.number(nWord) ?: nWord.toIntOrNull() ?: 0
                            }
                            if (amt > 0) when (unit) {
                                "روز" -> shiftDays = sign * amt
                                "هفته" -> shiftDays = sign * amt * 7
                                "ماه" -> shiftDays = sign * amt * 30
                                "ساعت" -> shiftMinutes = sign * amt * 60
                                "دقیقه" -> shiftMinutes = sign * amt
                            }
                        }

                        Regex("(?:اولویتش(?: رو| را)? )?(?:بذار|ببر|عوض کن|تغییر بده|بکن)?\\s*(?:به |روی )?(فوری|خیلی فوری|مهم|بالا|پایین|کم اهمیت|معمولی|متوسط|عادی)").find(rhs)?.let { pm ->
                            prio = parsePriority(pm.groupValues[1])
                        }

                        if ("پروژه" in rhs || "سکشن" in rhs || "بخش" in rhs || "ورودی" in rhs) {
                            val destTail = rhs.replace(Regex("^.*?(?:ببر(?:ش)?|منتقل کن|انتقال بده|جابجا کن|جابه‌جا کن|بنداز(?:ش)?|بذار(?:ش)?|بگذار(?:ش)?)\\s*(?:به |توی |تو |در |داخل )?"), "")
                            val (p, s, clr) = parseDestinationTail(destTail)
                            destProj = p; destSec = s; clearProj = clr
                        }

                        if (shiftDays == null && shiftMinutes == null) {
                            val cleanedRhs = rhs
                                .replace(Regex("(?:تاریخش|موعدش|مهلتش|ساعتش|زمانش|تاریخ|موعد|مهلت|ساعت|زمان)\\s*(?:رو|را)?"), " ")
                                .replace(Regex("(?:بنداز(?:ش)?|ببر(?:ش)?|بذار(?:ش)?|بگذار(?:ش)?|عوض کن|تغییر بده|بکن)\\s*(?:به |برای |روی )?"), " ")
                                .replace(Regex("\\s+"), " ").trim()
                            parseDateAndOrTime(cleanedRhs, today, prefs)?.let { (d, tm) ->
                                date = d; time = tm
                            }
                        }

                        if (date != null || time != null || shiftDays != null || shiftMinutes != null || prio != null || destProj != null || destSec != null || clearProj) {
                            return if (prio != null && date == null && time == null && shiftDays == null && shiftMinutes == null && destProj == null && destSec == null && !clearProj) {
                                LocalCommand("update_priority", target = t, priority = prio)
                            } else {
                                LocalCommand(
                                    intent = "update_task",
                                    target = t,
                                    date = date,
                                    time = time,
                                    shiftDays = shiftDays,
                                    shiftMinutes = shiftMinutes,
                                    priority = prio,
                                    destinationProject = destProj,
                                    destinationSection = destSec,
                                    clearProject = clearProj,
                                )
                            }
                        }
                    }
                }
            }
            return null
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
        "restore_task" -> dao.trash(current.id, false)
        "purge_task" -> dao.deleteFromTrash(current.id)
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
                resolved.clearProject || resolved.clearSection -> null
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
                recurrence_rule = resolved.newRepeat ?: current.recurrence_rule,
                series_id = current.series_id?.let { newId() },
                occurrence_date = current.series_id?.let { nextDate?.toString() },
                dedupe_key = null,
                parent_task_id = null,
                created_at = System.currentTimeMillis(),
            )
            val copiedSteps = dao.steps(current.id).map { it.copy(id = newId(), task_id = copyId) }
            val copiedReminders = resolved.setReminders ?: dao.reminders(current.id).mapNotNull { it.offset_minutes }
            val mergedTags = (dao.labels(current.id) + resolved.addTags).distinct()
            dao.save(copyTask, copiedSteps, mergedTags, copiedReminders.takeIf { it.isNotEmpty() && utc != null })
        }
        "update_task" -> {
            val zone = ZoneId.of(current.timezone)
            val local = java.time.ZonedDateTime.now(zone)
            val settings = listOf("clock.default", "automatic", "alsoDue", "undated")
                .associateWith { dao.setting(it).orEmpty() }.filterValues(String::isNotBlank)

            var day = when {
                resolved.clearDate -> null
                resolved.date != null -> resolved.date
                else -> current.due_date?.let(LocalDate::parse)
            }
            var time = when {
                resolved.clearDate || resolved.clearTime -> null
                resolved.time != null -> resolved.time
                resolved.date != null -> current.due_time?.let(LocalTime::parse)
                    ?: if (settings["undated"] == "on") DayParts.fallback(day!!, local.toLocalDate(), local.toLocalTime(), DayParts.clock(settings, "default")) else null
                else -> current.due_time?.let(LocalTime::parse)
            }
            if (resolved.shiftDays != null && !resolved.clearDate) {
                val baseDay = day ?: local.toLocalDate()
                val shifted = baseDay.plusDays(resolved.shiftDays.toLong())
                if (SolarDate.supports(shifted)) day = shifted
            }
            if (resolved.shiftMinutes != null && !resolved.clearDate && !resolved.clearTime) {
                val baseDay = day ?: local.toLocalDate()
                val baseTime = time ?: local.toLocalTime().withSecond(0).withNano(0)
                val shiftedDt = baseDay.atTime(baseTime).plusMinutes(resolved.shiftMinutes.toLong())
                if (SolarDate.supports(shiftedDt.toLocalDate())) {
                    day = shiftedDt.toLocalDate()
                    time = shiftedDt.toLocalTime()
                }
            }
            if (resolved.snoozeMinutes != null) {
                val existingReminders = dao.reminders(current.id).filter { it.is_enabled }
                if (existingReminders.isNotEmpty()) {
                    val deltaMs = resolved.snoozeMinutes * 60_000L
                    for (r in existingReminders) {
                        dao.snooze(r.id, r.reminder_at_utc, maxOf(System.currentTimeMillis() + deltaMs, r.reminder_at_utc + deltaMs))
                    }
                    return@withTransaction
                } else if (day != null && time != null) {
                    val shiftedDt = day.atTime(time).plusMinutes(resolved.snoozeMinutes.toLong())
                    day = shiftedDt.toLocalDate()
                    time = shiftedDt.toLocalTime()
                }
            }
            val existingReminders = dao.reminders(current.id)
            val offsets = when {
                resolved.clearDate || resolved.clearTime || resolved.clearReminders -> emptyList()
                resolved.setReminders != null -> resolved.setReminders
                (resolved.date != null || resolved.time != null || resolved.shiftDays != null || resolved.shiftMinutes != null) &&
                    time != null && (current.due_time == null || resolved.time != null && existingReminders.isEmpty()) ->
                    DayParts.offsets(settings, emptyList())
                else -> null
            }
            val nextProjId = when {
                resolved.clearProject -> null
                resolved.destinationProjectId != null -> resolved.destinationProjectId
                else -> current.project_id
            }
            val nextSecId = when {
                resolved.clearProject || resolved.clearSection -> null
                resolved.destinationSectionId != null -> resolved.destinationSectionId
                resolved.destinationProjectId != null && resolved.destinationProjectId != current.project_id -> null
                else -> current.section_id
            }
            val nextTitle = resolved.newTitle?.takeIf { it.isNotBlank() } ?: current.title
            val nextDesc = when {
                resolved.clearDescription -> ""
                resolved.appendDescription != null -> listOf(current.description, resolved.appendDescription).filter { it.isNotBlank() }.joinToString("\n")
                resolved.newDescription != null -> resolved.newDescription
                else -> current.description
            }
            val nextPriority = resolved.priority ?: current.priority
            val nextStatus = resolved.newStatus ?: current.status
            val nextCompleted = if (resolved.newStatus == "COMPLETED") true else current.is_completed
            val nextRepeat = when {
                resolved.clearRepeat -> null
                resolved.newRepeat != null -> resolved.newRepeat
                else -> current.recurrence_rule
            }
            if (nextRepeat != null && day == null) day = local.toLocalDate()
            val nextSeriesId = if (nextRepeat == null) null else current.series_id ?: newId()
            val nextOccurrence = if (nextRepeat == null) null else day?.toString()

            val currentSteps = dao.steps(current.id).toMutableList()
            if (resolved.addSubtasks.isNotEmpty()) {
                for (subTitle in resolved.addSubtasks) {
                    currentSteps += Subtask(task_id = current.id, title = subTitle, position = currentSteps.size)
                }
            }
            fun findSubtaskIdx(needle: String): Int {
                val nk = Persian.looseKey(needle)
                return currentSteps.indexOfFirst { Persian.looseKey(it.title) == nk }
                    .takeIf { it >= 0 }
                    ?: currentSteps.indexOfFirst { Persian.looseKey(it.title).contains(nk) }
                        .takeIf { it >= 0 }
                    ?: currentSteps.indices.maxByOrNull { AdaptiveMemory.similarity(needle, currentSteps[it].title) }
                        ?.takeIf { AdaptiveMemory.similarity(needle, currentSteps[it].title) >= 0.65 }
                    ?: -1
            }
            resolved.completeSubtask?.let { sub ->
                val idx = findSubtaskIdx(sub)
                if (idx >= 0) currentSteps[idx] = currentSteps[idx].copy(is_completed = true)
            }
            resolved.reopenSubtask?.let { sub ->
                val idx = findSubtaskIdx(sub)
                if (idx >= 0) currentSteps[idx] = currentSteps[idx].copy(is_completed = false)
            }
            resolved.removeSubtask?.let { sub ->
                val idx = findSubtaskIdx(sub)
                if (idx >= 0) currentSteps.removeAt(idx)
            }
            if (resolved.renameSubtaskFrom != null && resolved.renameSubtaskTo != null) {
                val idx = findSubtaskIdx(resolved.renameSubtaskFrom)
                if (idx >= 0) currentSteps[idx] = currentSteps[idx].copy(title = resolved.renameSubtaskTo)
            }

            val currentTags = dao.labels(current.id)
            val nextTags = when {
                resolved.clearTags -> emptyList()
                else -> (currentTags.filterNot { t ->
                    resolved.removeTags.any { Persian.looseKey(it) == Persian.looseKey(t) }
                } + resolved.addTags).distinct()
            }

            dao.save(
                current.copy(
                    title = nextTitle,
                    description = nextDesc,
                    priority = nextPriority,
                    status = nextStatus,
                    is_completed = nextCompleted,
                    project_id = nextProjId,
                    section_id = nextSecId,
                    due_date = day?.toString(),
                    due_time = time?.toString(),
                    due_at_utc = if (day != null && time != null) day.atTime(time).atZone(zone).toInstant().toEpochMilli() else null,
                    recurrence_rule = nextRepeat,
                    series_id = nextSeriesId,
                    occurrence_date = nextOccurrence,
                ),
                currentSteps,
                nextTags,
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
    moveToProjectId: String? = command.deleteProjectMoveToId,
) = withTransaction {
    val dao = records()
    val allProjects = dao.projects().first()
    val aliases = dao.vocabulary().first()
    val resolved = command.resolveDestination(allProjects, aliases, dao.sections().first())
    when (resolved.intent) {
        "create_project" -> {
            val name = requireNotNull(resolved.newProjectName).trim()
            require(name.isNotBlank() && name.length <= 80)
            require(allProjects.none { it.deleted_at == null && Persian.looseKey(it.name) == Persian.looseKey(name) })
            val newProj = Project(
                name = name,
                description = resolved.projectDescription.orEmpty(),
                color = resolved.projectColor ?: (allProjects.size % 5),
                is_default = resolved.setDefaultProject == true,
            )
            val initialAliases = resolved.addProjectAliases.map {
                Alias(project_id = newProj.id, alias = it, normalized_key = Persian.key(it), kind = "alias")
            } + resolved.addProjectKeywords.map {
                Alias(project_id = newProj.id, alias = it, normalized_key = Persian.key(it), kind = "keyword")
            }
            dao.saveProject(newProj, initialAliases)
        }
        "rename_project" -> {
            val target = requireNotNull(selected)
            val current = requireNotNull(dao.project(target.id))
            require(current == target)
            val newName = requireNotNull(resolved.newProjectName).trim()
            require(newName.isNotBlank() && newName.length <= 80)
            require(allProjects.none { it.id != current.id && it.deleted_at == null && Persian.looseKey(it.name) == Persian.looseKey(newName) })
            dao.saveProject(current.copy(name = newName), dao.aliases(current.id))
        }
        "update_project" -> {
            val target = requireNotNull(selected)
            val current = requireNotNull(dao.project(target.id))
            require(current == target)
            val existingAliases = dao.aliases(current.id).toMutableList()
            if (resolved.removeProjectAliases.isNotEmpty()) {
                val remKeys = resolved.removeProjectAliases.map(Persian::looseKey).toSet()
                existingAliases.removeAll { it.kind == "alias" && Persian.looseKey(it.alias) in remKeys }
            }
            if (resolved.removeProjectKeywords.isNotEmpty()) {
                val remKeys = resolved.removeProjectKeywords.map(Persian::looseKey).toSet()
                existingAliases.removeAll { it.kind == "keyword" && Persian.looseKey(it.alias) in remKeys }
            }
            for (a in resolved.addProjectAliases) {
                if (existingAliases.none { it.kind == "alias" && Persian.key(it.alias) == Persian.key(a) }) {
                    existingAliases += Alias(project_id = current.id, alias = a, normalized_key = Persian.key(a), kind = "alias")
                }
            }
            for (k in resolved.addProjectKeywords) {
                if (existingAliases.none { it.kind == "keyword" && Persian.key(it.alias) == Persian.key(k) }) {
                    existingAliases += Alias(project_id = current.id, alias = k, normalized_key = Persian.key(k), kind = "keyword")
                }
            }
            val nextDesc = when {
                resolved.clearProjectDescription -> ""
                resolved.projectDescription != null -> resolved.projectDescription
                else -> current.description
            }
            val nextDefault = resolved.setDefaultProject ?: current.is_default
            val nextColor = resolved.projectColor ?: current.color
            val nextName = resolved.newProjectName?.takeIf { it.isNotBlank() } ?: current.name
            dao.saveProject(
                current.copy(name = nextName, description = nextDesc, color = nextColor, is_default = nextDefault),
                existingAliases,
            )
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
            val destId = moveToProjectId?.takeIf { it != current.id } ?: resolved.deleteProjectMoveToId?.takeIf { it != current.id }
            when {
                destId != null -> dao.removeProject(current.id, destId)
                keepTasksOnDelete -> dao.deleteProjectKeepingTasks(current.id)
                else -> dao.removeProject(current.id, null)
            }
        }
        else -> error("Not a project command")
    }
}

internal suspend fun Store.confirmSectionCommand(
    command: LocalCommand,
    selected: Section? = null,
) = withTransaction {
    val dao = records()
    val projects = dao.projects().first()
    val aliases = dao.vocabulary().first()
    val sections = dao.sections().first()
    val resolved = command.resolveDestination(projects, aliases, sections)
    when (resolved.intent) {
        "create_section" -> {
            val name = requireNotNull(resolved.newSectionName).trim()
            val projId = requireNotNull(resolved.sectionProjectId)
            dao.saveSection(Section(project_id = projId, name = name), duplicate = false)
        }
        "rename_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            val nextName = requireNotNull(resolved.newSectionName).trim()
            dao.saveSection(cur.copy(name = nextName), duplicate = false)
        }
        "move_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            val destProjId = requireNotNull(resolved.destinationProjectId)
            dao.saveSection(cur.copy(project_id = destProjId), duplicate = false)
        }
        "duplicate_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            val nextProjId = resolved.destinationProjectId ?: cur.project_id
            val nextName = resolved.newSectionName?.takeIf { it.isNotBlank() } ?: tr("Copy of ${cur.name}", "کپی ${cur.name}")
            dao.saveSection(cur.copy(project_id = nextProjId, name = nextName), duplicate = true)
        }
        "archive_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            dao.saveSection(cur.copy(archived = true), duplicate = false)
        }
        "unarchive_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            dao.saveSection(cur.copy(archived = false), duplicate = false)
        }
        "reorder_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            dao.reorderSection(cur, resolved.reorderDelta ?: -1)
        }
        "delete_section" -> {
            val cur = requireNotNull(dao.section(requireNotNull(selected).id))
            dao.removeSection(cur.id)
        }
        else -> error("Not a section command")
    }
}

internal suspend fun Store.confirmTrashCommand(command: LocalCommand, selected: Task? = null) = withTransaction {
    val dao = records()
    when (command.intent) {
        "empty_trash" -> dao.emptyTrash()
        "restore_task" -> dao.trash(requireNotNull(selected).id, false)
        "purge_task" -> dao.deleteFromTrash(requireNotNull(selected).id)
        else -> error("Not a trash command")
    }
}
