package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject

internal data class HybridTaskOutcome(
    val transcript: String,
    val command: LocalCommand? = null,
    val commandTargets: List<Task> = emptyList(),
    val projectTargets: List<Project> = emptyList(),
    val sectionTargets: List<Section> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val usedAudioStt: Boolean = false,
)

data class OnlineNoteOutcome(
    val correctedTranscript: String,
    val suggestedTitle: String? = null,
    val formattedBody: String,
    val summary: String? = null,
    val extractedTasks: List<Suggestion> = emptyList(),
    val usedAudioStt: Boolean = false,
)

internal object HybridTaskMerger {
    private fun stringList(arr: JSONArray?): List<String> = buildList {
        if (arr != null) for (j in 0 until arr.length()) {
            val s = arr.optString(j).trim()
            if (s.isNotBlank()) add(s)
        }
    }.distinct()

    private fun intList(arr: JSONArray?): List<Int> = buildList {
        if (arr != null) for (j in 0 until arr.length()) {
            val v = arr.optInt(j, Int.MIN_VALUE)
            if (v in -525600..525600) add(v)
        }
    }.distinct()

    fun merge(
        raw: OnlineTaskRawResult,
        projects: List<Project>,
        aliases: List<Alias>,
        sections: List<Section>,
        tasks: List<Task>,
        today: LocalDate,
        zone: ZoneId,
        currentProject: String?,
        defaultDay: LocalDate?,
        initialSection: String?,
        compact: Boolean,
        schedulePrefs: Map<String, String>,
        adaptiveProjects: Map<String, List<String>> = emptyMap(),
    ): HybridTaskOutcome {
        val resp = raw.responseJson
        val intent = resp.getString("intent")
        val transcript = raw.transcript
        val validProjects = projects.filter { it.deleted_at == null && !it.is_archived }.associateBy { it.id }
        val sectionByProject = sections.filterNot { it.archived }.groupBy { it.project_id }

        if (intent in setOf("create_project", "rename_project", "update_project", "archive_project", "unarchive_project", "delete_project")) {
            val cmd = resp.getJSONObject("command")
            val targetId = cmd.optString("target_project_id").takeIf { it.isNotBlank() && !cmd.isNull("target_project_id") }
            val newName = cmd.optString("new_project_name").takeIf { it.isNotBlank() && !cmd.isNull("new_project_name") }?.trim()
            val keepTasks = cmd.optBoolean("keep_tasks", true)
            val moveToId = cmd.optString("move_to_project_id").takeIf { it.isNotBlank() && !cmd.isNull("move_to_project_id") && it in validProjects }
            val desc = cmd.optString("description").takeIf { it.isNotBlank() && !cmd.isNull("description") }?.trim()
            val clearDesc = cmd.optBoolean("clear_description", false)
            val colorIdx = if (cmd.has("color_index") && !cmd.isNull("color_index")) cmd.optInt("color_index").takeIf { it in 0..4 } else null
            val isDefault = if (cmd.has("is_default") && !cmd.isNull("is_default")) cmd.optBoolean("is_default") else null
            val matchedProjects = if (intent == "create_project") emptyList()
            else projects.filter { it.id == targetId && it.deleted_at == null }
            val local = LocalCommand(
                intent = intent,
                target = matchedProjects.firstOrNull()?.name.orEmpty(),
                projectTarget = matchedProjects.firstOrNull()?.name,
                newProjectName = newName,
                keepTasksOnDelete = keepTasks && moveToId == null,
                projectDescription = desc,
                clearProjectDescription = clearDesc,
                projectColor = colorIdx,
                setDefaultProject = isDefault,
                addProjectAliases = stringList(cmd.optJSONArray("add_aliases")),
                removeProjectAliases = stringList(cmd.optJSONArray("remove_aliases")),
                addProjectKeywords = stringList(cmd.optJSONArray("add_keywords")),
                removeProjectKeywords = stringList(cmd.optJSONArray("remove_keywords")),
                deleteProjectMoveTo = moveToId?.let { validProjects[it]?.name },
                deleteProjectMoveToId = moveToId,
            )
            return HybridTaskOutcome(
                transcript = transcript,
                command = local,
                projectTargets = matchedProjects,
                usedAudioStt = raw.usedAudioStt,
            )
        }

        if (intent in setOf("create_section", "rename_section", "move_section", "duplicate_section", "archive_section", "unarchive_section", "reorder_section", "delete_section")) {
            val cmd = resp.getJSONObject("command")
            val targetSecId = cmd.optString("target_section_id").takeIf { it.isNotBlank() && !cmd.isNull("target_section_id") }
            val targetSecName = cmd.optString("target_section_name").takeIf { it.isNotBlank() && !cmd.isNull("target_section_name") }?.trim()
            val projId = cmd.optString("project_id").takeIf { it.isNotBlank() && !cmd.isNull("project_id") && it in validProjects }
                ?: cmd.optString("destination_project_id").takeIf { it.isNotBlank() && !cmd.isNull("destination_project_id") && it in validProjects }
            val newName = cmd.optString("new_section_name").takeIf { it.isNotBlank() && !cmd.isNull("new_section_name") }?.trim()
            val delta = if (cmd.has("reorder_delta") && !cmd.isNull("reorder_delta")) cmd.optInt("reorder_delta") else null
            val matchedSections = when {
                intent == "create_section" -> emptyList()
                targetSecId != null -> sections.filter { it.id == targetSecId }
                targetSecName != null -> {
                    val pool = if (intent == "unarchive_section") sections.filter { it.archived } else sections.filterNot { it.archived }
                    val k = Persian.looseKey(targetSecName)
                    val scoped = if (projId != null) pool.filter { it.project_id == projId } else pool
                    scoped.filter { Persian.looseKey(it.name) == k }
                }
                else -> emptyList()
            }
            val local = LocalCommand(
                intent = intent,
                targetSectionName = matchedSections.firstOrNull()?.name ?: targetSecName,
                targetSectionId = matchedSections.firstOrNull()?.id ?: targetSecId,
                newSectionName = newName,
                sectionProjectName = projId?.let { validProjects[it]?.name },
                sectionProjectId = projId,
                destinationProject = projId?.let { validProjects[it]?.name },
                destinationProjectId = projId,
                reorderDelta = delta,
            )
            return HybridTaskOutcome(
                transcript = transcript,
                command = local,
                sectionTargets = matchedSections,
                usedAudioStt = raw.usedAudioStt,
            )
        }

        if (intent in setOf("update_task", "complete_task", "reopen_task", "delete_task", "restore_task", "purge_task", "empty_trash", "copy_task", "query_tasks")) {
            val cmd = resp.getJSONObject("command")
            val targetId = cmd.optString("target_task_id").takeIf { it.isNotBlank() && !cmd.isNull("target_task_id") }
            val changes = cmd.optJSONObject("changes")
            val period = cmd.optString("period").takeIf { it.isNotBlank() && !cmd.isNull("period") }
            val nextDate = changes?.optString("due_date")?.takeIf { it.isNotBlank() && !changes.isNull("due_date") }
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: when (period) {
                    "today" -> today
                    "tomorrow" -> today.plusDays(1)
                    else -> null
                }
            val nextTime = changes?.optString("due_time")?.takeIf { it.isNotBlank() && !changes.isNull("due_time") }
                ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            val nextPriority = changes?.optString("priority")?.takeIf { it in setOf("none", "low", "normal", "high", "urgent") }
            val nextTitle = changes?.optString("title")?.takeIf { it.isNotBlank() && !changes.isNull("title") }?.trim()
            val nextDesc = changes?.optString("description")?.takeIf { !changes.isNull("description") }?.trim()
            val appendDesc = changes?.optString("append_description")?.takeIf { it.isNotBlank() && !changes.isNull("append_description") }?.trim()
            val clearDesc = changes?.optBoolean("clear_description", false) == true
            val nextProjId = changes?.optString("project_id")?.takeIf { it.isNotBlank() && !changes.isNull("project_id") && it in validProjects }
            val nextSecName = changes?.optString("section_name")?.takeIf { it.isNotBlank() && !changes.isNull("section_name") }?.trim()
            val clearProj = changes?.optBoolean("clear_project", false) == true
            val clearSec = changes?.optBoolean("clear_section", false) == true
            val clearDate = changes?.optBoolean("clear_date", false) == true
            val clearTime = changes?.optBoolean("clear_time", false) == true
            val newStatus = changes?.optString("status")?.takeIf { it in setOf("INBOX", "NEXT", "IN_PROGRESS", "WAITING", "COMPLETED", "ARCHIVED") }
            val newRepeat = changes?.optString("recurrence_rule")?.takeIf { it.startsWith("FREQ=") }
            val clearRepeat = changes?.optBoolean("clear_repeat", false) == true
            val setReminders = if (changes?.has("reminder_offsets_minutes") == true && !changes.isNull("reminder_offsets_minutes")) {
                intList(changes.optJSONArray("reminder_offsets_minutes"))
            } else null
            val clearReminders = changes?.optBoolean("clear_reminders", false) == true
            val snoozeMin = if (changes?.has("snooze_minutes") == true && !changes.isNull("snooze_minutes")) {
                changes.optInt("snooze_minutes").takeIf { it in 1..525600 }
            } else null
            val shiftDays = if (changes?.has("shift_days") == true && !changes.isNull("shift_days")) changes.optInt("shift_days") else null
            val shiftMinutes = if (changes?.has("shift_minutes") == true && !changes.isNull("shift_minutes")) changes.optInt("shift_minutes") else null

            val queryFilter = when (period) {
                "week" -> "week"
                "overdue" -> "overdue"
                "today" -> "today"
                "tomorrow" -> "tomorrow"
                else -> cmd.optString("filter").takeIf { it.isNotBlank() && !cmd.isNull("filter") }
            }
            val queryProjId = cmd.optString("project_id").takeIf { it.isNotBlank() && !cmd.isNull("project_id") && it in validProjects }
            val queryTag = cmd.optString("tag").takeIf { it.isNotBlank() && !cmd.isNull("tag") }?.removePrefix("@")?.trim()

            val resolvedSecId = resolveSection(nextProjId ?: tasks.firstOrNull { it.id == targetId }?.project_id, nextSecName.orEmpty(), sectionByProject)
            val local = LocalCommand(
                intent = intent,
                target = tasks.firstOrNull { it.id == targetId }?.title.orEmpty(),
                date = nextDate,
                priority = nextPriority,
                time = nextTime,
                newTitle = nextTitle,
                newDescription = nextDesc,
                appendDescription = appendDesc,
                clearDescription = clearDesc,
                destinationProject = nextProjId?.let { validProjects[it]?.name },
                destinationSection = nextSecName,
                clearProject = clearProj,
                clearSection = clearSec,
                clearDate = clearDate,
                clearTime = clearTime,
                destinationProjectId = nextProjId,
                destinationSectionId = resolvedSecId,
                shiftDays = shiftDays,
                shiftMinutes = shiftMinutes,
                newStatus = newStatus,
                newRepeat = newRepeat,
                clearRepeat = clearRepeat,
                setReminders = setReminders,
                clearReminders = clearReminders,
                snoozeMinutes = snoozeMin,
                addTags = stringList(changes?.optJSONArray("add_tags")),
                removeTags = stringList(changes?.optJSONArray("remove_tags")),
                clearTags = changes?.optBoolean("clear_tags", false) == true,
                addSubtasks = stringList(changes?.optJSONArray("add_subtasks")),
                completeSubtask = changes?.optString("complete_subtask")?.takeIf { it.isNotBlank() && !changes.isNull("complete_subtask") }?.trim(),
                reopenSubtask = changes?.optString("reopen_subtask")?.takeIf { it.isNotBlank() && !changes.isNull("reopen_subtask") }?.trim(),
                removeSubtask = changes?.optString("remove_subtask")?.takeIf { it.isNotBlank() && !changes.isNull("remove_subtask") }?.trim(),
                renameSubtaskFrom = changes?.optString("rename_subtask_from")?.takeIf { it.isNotBlank() && !changes.isNull("rename_subtask_from") }?.trim(),
                renameSubtaskTo = changes?.optString("rename_subtask_to")?.takeIf { it.isNotBlank() && !changes.isNull("rename_subtask_to") }?.trim(),
                queryFilter = queryFilter,
                queryProjectId = queryProjId,
                queryProjectName = queryProjId?.let { validProjects[it]?.name },
                queryTag = queryTag,
            )

            val matched = when {
                intent == "empty_trash" -> emptyList()
                targetId != null -> tasks.filter {
                    it.id == targetId && when (intent) {
                        "restore_task", "purge_task" -> it.deleted_at != null
                        "reopen_task" -> it.deleted_at == null && it.is_completed
                        else -> it.deleted_at == null && !it.is_completed
                    }
                }
                else -> local.matches(tasks, today)
            }
            return HybridTaskOutcome(transcript, command = local, commandTargets = matched, usedAudioStt = raw.usedAudioStt)
        }

        if (intent != "create_tasks") {
            return HybridTaskOutcome(transcript, usedAudioStt = raw.usedAudioStt)
        }

        val vocab = ProjectVocabulary.build(projects, aliases, tasks, adaptiveKeywords = adaptiveProjects)
        val offlineFromCloudText = QuickParser.parse(
            SpeechText.normalizeColloquial(transcript), today, vocab, currentProject, defaultDay, sections, initialSection, compact,
            voice = true, now = LocalTime.now(zone), schedulePrefs = schedulePrefs
        )
        val array = resp.getJSONArray("tasks")
        val out = mutableListOf<Suggestion>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val title = item.optString("title").trim()
            if (title.isBlank()) continue
            val projObj = item.optJSONObject("project")
            var projectId = projObj?.optString("project_id")
                ?.takeIf { it.isNotBlank() && !projObj.isNull("project_id") && it in validProjects }
            val span = item.optString("source_span").trim()
            val spanOrTranscript = Persian.normalize(span.ifBlank { transcript })
            val explicitNoProject = Regex("(?<!\\S)(?:بدون پروژه|توی ورودی|تو ورودی|در ورودی|تو صفحه ورودی|در لیست اصلی|در اینباکس|اینباکس)(?!\\S)").containsMatchIn(spanOrTranscript)
            val offlineMatch = when {
                offlineFromCloudText.size == array.length() -> offlineFromCloudText.getOrNull(i)
                offlineFromCloudText.isEmpty() -> null
                else -> offlineFromCloudText.map { cand ->
                    val score = maxOf(
                        AdaptiveMemory.similarity(title, cand.title),
                        if (span.isNotBlank()) AdaptiveMemory.similarity(span, cand.detail.ifBlank { cand.title }) else 0.0,
                    )
                    cand to score
                }.filter { it.second >= 0.45 }.maxByOrNull { it.second }?.first
            }
            if (!explicitNoProject && projectId == null && currentProject != null && currentProject in validProjects) {
                projectId = currentProject
            }
            if (!explicitNoProject && projectId == null && offlineMatch?.namedProject == true && offlineMatch.project != null && offlineMatch.project in validProjects) {
                projectId = offlineMatch.project
            }
            val newProject = if (!explicitNoProject && projectId == null) offlineMatch?.newProject else null
            val sectionName = item.optString("section_name").trim()
            val resolvedSection = if (explicitNoProject) null else resolveSection(projectId, sectionName, sectionByProject)
                ?: offlineMatch?.section?.takeIf { sid -> sectionByProject[projectId].orEmpty().any { it.id == sid } }
                ?: initialSection?.takeIf { sid -> sectionByProject[projectId].orEmpty().any { it.id == sid } }

            var rawRepeat = item.optString("recurrence_rule").takeIf { it.isNotBlank() && !item.isNull("recurrence_rule") }
                ?.takeIf { it.startsWith("FREQ=") }
            if (rawRepeat != null && ";X-CAL=SOLAR" !in rawRepeat && offlineMatch?.repeat?.contains(";X-CAL=SOLAR") == true &&
                (rawRepeat.startsWith("FREQ=MONTHLY") || rawRepeat.startsWith("FREQ=YEARLY"))
            ) {
                rawRepeat = offlineMatch.repeat
            }
            val effectiveRepeat = rawRepeat ?: offlineMatch?.repeat

            val explicitTime = item.optString("due_time").takeIf { it.isNotBlank() && !item.isNull("due_time") }
                ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                ?: if (item.optString("time_hint").isBlank() || item.isNull("time_hint")) {
                    offlineMatch?.takeIf { !it.defaultedTime }?.time
                } else null
            val hint = item.optString("time_hint").takeIf { it.isNotBlank() && !item.isNull("time_hint") }

            var date = item.optString("due_date").takeIf { it.isNotBlank() && !item.isNull("due_date") }
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: defaultDay
            if (date == null && offlineMatch?.date != null &&
                Regex("(?<!\\S)(?:امروز|فردا|پس‌فردا|پسفردا|امشب|شنبه|یک‌شنبه|یکشنبه|دوشنبه|سه‌شنبه|سه شنبه|چهارشنبه|پنج‌شنبه|پنجشنبه|جمعه|هفته|ماه)(?!\\S)").containsMatchIn(spanOrTranscript)
            ) {
                date = offlineMatch.date
            }
            if (date == null && effectiveRepeat != null) {
                date = offlineMatch?.date ?: Recurrence.firstOnOrAfter(today, effectiveRepeat, LocalTime.now(zone), explicitTime)
            }

            val resolvedTime = when {
                date == null -> null
                explicitTime != null -> explicitTime
                hint != null -> DayParts.clock(schedulePrefs, hint)
                schedulePrefs["undated"] == "on" -> DayParts.clock(schedulePrefs, "default")
                else -> null
            }
            val rawOffsets = intList(item.optJSONArray("reminder_offsets_minutes"))
            val offlineOffsets = offlineMatch?.let { listOfNotNull(it.reminder) + it.extraReminders }.orEmpty()
            val offsets = if (date != null && resolvedTime != null) {
                when {
                    rawOffsets.isNotEmpty() -> rawOffsets
                    offlineOffsets.isNotEmpty() -> offlineOffsets
                    else -> DayParts.offsets(schedulePrefs, emptyList())
                }
            } else emptyList()

            val cloudPriority = item.optString("priority").takeIf { it in setOf("none", "low", "normal", "high", "urgent") } ?: "none"
            val priority = if (cloudPriority == "none" && offlineMatch != null && offlineMatch.priority != "none") {
                offlineMatch.priority
            } else cloudPriority
            val repeat = effectiveRepeat?.takeIf { it.startsWith("FREQ=") && date != null }
            val tags = (buildList {
                val arr = item.optJSONArray("tags")
                if (arr != null) for (j in 0 until arr.length()) {
                    val tag = arr.optString(j).trim().removePrefix("@")
                    if (tag.isNotBlank()) add(tag)
                }
            } + offlineMatch?.tags.orEmpty()).distinct()
            val subtasks = stringList(item.optJSONArray("subtasks"))
                .ifEmpty { offlineMatch?.subtasks.orEmpty() }
                .distinct()
            val ambiguities = item.optJSONArray("ambiguities")
            val needsReview = (ambiguities != null && ambiguities.length() > 0) ||
                item.optDouble("confidence", 1.0) < 0.65

            out += Suggestion(
                title = title,
                detail = span.ifBlank { transcript },
                project = projectId,
                newProject = newProject,
                section = resolvedSection,
                date = date,
                time = resolvedTime,
                defaultedTime = explicitTime == null && resolvedTime != null,
                priority = priority,
                reminder = offsets.firstOrNull(),
                extraReminders = offsets.drop(1),
                repeat = repeat,
                tags = tags,
                needsReview = needsReview,
                subtasks = subtasks,
            )
        }
        return HybridTaskOutcome(transcript, suggestions = out, usedAudioStt = raw.usedAudioStt)
    }

    internal fun resolveSection(projectId: String?, sectionName: String, byProject: Map<String, List<Section>>): String? {
        if (projectId == null || sectionName.isBlank()) return null
        val target = Persian.looseKey(sectionName)
        return byProject[projectId].orEmpty().firstOrNull { Persian.looseKey(it.name) == target }?.id
    }
}

object HybridNoteMerger {
    fun parse(json: JSONObject, req: OnlineNoteRequest, usedAudioStt: Boolean): OnlineNoteOutcome {
        val corrected = json.optString("corrected_transcript").trim().ifBlank { req.transcript }
        var body = json.optString("formatted_body").trim().ifBlank { corrected }
        if (req.prefs["note.spacing"] == "true") body = NoteLanguage.spacing(body)
        val suggestedTitle = json.optString("suggested_title")
            .takeIf { it.isNotBlank() && !json.isNull("suggested_title") }?.trim()?.take(200)
            ?: if (req.title.isBlank()) NoteIntelligence.suggestTitle(body, req.title) else null
        val summary = json.optString("summary")
            .takeIf { it.isNotBlank() && !json.isNull("summary") }?.trim()
            ?: if (req.mode == "summarize" || (req.mode != "extract_tasks" && body.length >= 220)) {
                NoteIntelligence.summarize(body)
            } else null
        val validProjects = req.projects.filterNot { it.is_archived }.associateBy { it.id }
        val sectionsByProject = req.sections.filterNot { it.archived }.groupBy { it.project_id }
        val schedulePrefs = req.prefs.filterKeys { it.startsWith("clock.") || it in setOf("automatic", "undated", "alsoDue") }
        val vocab = ProjectVocabulary.build(req.projects, req.aliases, emptyList())
        val notebookProjectId = if (req.notebook.isNotBlank()) {
            req.projects.firstOrNull { !it.is_archived && Persian.looseKey(it.name) == Persian.looseKey(req.notebook) }?.id
        } else null

        val extracted = mutableListOf<Suggestion>()
        val arr = json.optJSONArray("extracted_tasks")
        if (arr != null) {
            for (i in 0 until minOf(arr.length(), 30)) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                if (title.isBlank()) continue
                val rawProj = item.optString("project_id").takeIf { it.isNotBlank() && !item.isNull("project_id") }
                val projectId = when {
                    rawProj != null && rawProj in validProjects -> rawProj
                    rawProj == null -> notebookProjectId
                    else -> null
                }
                val sectionName = item.optString("section_name").trim()
                val sectionId = HybridTaskMerger.resolveSection(projectId, sectionName, sectionsByProject)
                val offlineHint = QuickParser.parse(
                    input = title,
                    today = req.now.toLocalDate(),
                    projects = vocab,
                    currentProject = projectId,
                    sections = req.sections,
                    compact = true,
                    voice = true,
                    schedulePrefs = schedulePrefs,
                ).singleOrNull()
                val date = item.optString("due_date").takeIf { it.isNotBlank() && !item.isNull("due_date") }
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val explicitTime = if (date != null) {
                    item.optString("due_time").takeIf { it.isNotBlank() && !item.isNull("due_time") }
                        ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                } else null
                val time = when {
                    date == null -> null
                    explicitTime != null -> explicitTime
                    schedulePrefs["undated"] == "on" -> DayParts.clock(schedulePrefs, "default")
                    else -> null
                }
                val offsets = if (date != null && time != null) DayParts.offsets(schedulePrefs, emptyList()) else emptyList()
                val priority = item.optString("priority").takeIf { it in setOf("none", "low", "normal", "high", "urgent") } ?: "none"
                val repeat = item.optString("recurrence_rule")
                    .takeIf { it.startsWith("FREQ=") && !item.isNull("recurrence_rule") && date != null }
                    ?: offlineHint?.repeat?.takeIf { date != null }
                val tags = buildList {
                    val tArr = item.optJSONArray("tags")
                    if (tArr != null) for (j in 0 until tArr.length()) {
                        val tag = tArr.optString(j).trim().removePrefix("@")
                        if (tag.isNotBlank()) add(tag)
                    }
                    addAll(offlineHint?.tags.orEmpty())
                }.distinct()
                val subtasks = buildList {
                    val sArr = item.optJSONArray("subtasks")
                    if (sArr != null) for (j in 0 until sArr.length()) {
                        val s = sArr.optString(j).trim()
                        if (s.isNotBlank()) add(s)
                    }
                }.ifEmpty { offlineHint?.subtasks.orEmpty() }.distinct()
                extracted += Suggestion(
                    title = title,
                    detail = title,
                    project = projectId,
                    section = sectionId,
                    date = date,
                    time = time,
                    defaultedTime = explicitTime == null && time != null,
                    priority = priority,
                    reminder = offsets.firstOrNull(),
                    extraReminders = offsets.drop(1),
                    repeat = repeat,
                    tags = tags,
                    subtasks = subtasks,
                )
            }
        }
        if (extracted.isEmpty() && req.mode == "extract_tasks") {
            extracted += NoteIntelligence.extractActionItems(
                body = body,
                today = req.now.toLocalDate(),
                projects = req.projects,
                aliases = req.aliases,
                sections = req.sections,
                notebookName = req.notebook,
                schedulePrefs = schedulePrefs,
            )
        }
        return OnlineNoteOutcome(
            correctedTranscript = corrected,
            suggestedTitle = suggestedTitle,
            formattedBody = body,
            summary = summary,
            extractedTasks = extracted,
            usedAudioStt = usedAudioStt,
        )
    }
}
