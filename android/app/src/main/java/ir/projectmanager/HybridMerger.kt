package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONObject

internal data class HybridTaskOutcome(
    val transcript: String,
    val command: LocalCommand? = null,
    val commandTargets: List<Task> = emptyList(),
    val projectTargets: List<Project> = emptyList(),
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

        if (intent in setOf("create_project", "rename_project", "archive_project", "unarchive_project", "delete_project")) {
            val cmd = resp.getJSONObject("command")
            val targetId = cmd.optString("target_project_id").takeIf { it.isNotBlank() && !cmd.isNull("target_project_id") }
            val newName = cmd.optString("new_project_name").takeIf { it.isNotBlank() && !cmd.isNull("new_project_name") }?.trim()
            val keepTasks = cmd.optBoolean("keep_tasks", true)
            val matchedProjects = if (intent == "create_project") emptyList()
            else projects.filter { it.id == targetId && it.deleted_at == null }
            val local = LocalCommand(
                intent = intent,
                target = matchedProjects.firstOrNull()?.name.orEmpty(),
                projectTarget = matchedProjects.firstOrNull()?.name,
                newProjectName = newName,
                keepTasksOnDelete = keepTasks,
            )
            return HybridTaskOutcome(
                transcript = transcript,
                command = local,
                projectTargets = matchedProjects,
                usedAudioStt = raw.usedAudioStt,
            )
        }

        if (intent in setOf("update_task", "complete_task", "reopen_task", "delete_task", "copy_task", "query_tasks")) {
            val cmd = resp.getJSONObject("command")
            val targetId = cmd.optString("target_task_id").takeIf { it.isNotBlank() && !cmd.isNull("target_task_id") }
            val changes = cmd.optJSONObject("changes")
            val nextDate = changes?.optString("due_date")?.takeIf { it.isNotBlank() && !changes.isNull("due_date") }
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: when (cmd.optString("period")) {
                    "today" -> today
                    "tomorrow" -> today.plusDays(1)
                    else -> null
                }
            val nextTime = changes?.optString("due_time")?.takeIf { it.isNotBlank() && !changes.isNull("due_time") }
                ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
            val nextPriority = changes?.optString("priority")?.takeIf { it in setOf("none", "low", "normal", "high", "urgent") }
            val nextTitle = changes?.optString("title")?.takeIf { it.isNotBlank() && !changes.isNull("title") }?.trim()
            val nextDesc = changes?.optString("description")?.takeIf { !changes.isNull("description") }?.trim()
            val nextProjId = changes?.optString("project_id")?.takeIf { it.isNotBlank() && !changes.isNull("project_id") && it in validProjects }
            val nextSecName = changes?.optString("section_name")?.takeIf { it.isNotBlank() && !changes.isNull("section_name") }?.trim()
            val clearProj = changes?.optBoolean("clear_project", false) == true
            val clearDate = changes?.optBoolean("clear_date", false) == true
            val clearTime = changes?.optBoolean("clear_time", false) == true

            val matched = if (targetId != null) {
                tasks.filter {
                    it.id == targetId && it.deleted_at == null &&
                        (if (intent == "reopen_task") it.is_completed else !it.is_completed)
                }
            } else {
                LocalCommand(intent, date = nextDate, priority = nextPriority).matches(tasks)
            }
            val resolvedSecId = resolveSection(nextProjId ?: matched.firstOrNull()?.project_id, nextSecName.orEmpty(), sectionByProject)
            val local = LocalCommand(
                intent = intent,
                target = matched.firstOrNull()?.title.orEmpty(),
                date = nextDate,
                priority = nextPriority,
                time = nextTime,
                newTitle = nextTitle,
                newDescription = nextDesc,
                destinationProject = nextProjId?.let { validProjects[it]?.name },
                destinationSection = nextSecName,
                clearProject = clearProj,
                clearDate = clearDate,
                clearTime = clearTime,
                destinationProjectId = nextProjId,
                destinationSectionId = resolvedSecId,
            )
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
            val offlineMatch = offlineFromCloudText.getOrNull(i) ?: offlineFromCloudText.firstOrNull()
            if (projectId == null && currentProject != null && currentProject in validProjects) {
                projectId = currentProject
            }
            if (projectId == null && offlineMatch?.project != null && offlineMatch.project in validProjects) {
                projectId = offlineMatch.project
            }
            val newProject = if (projectId == null) offlineMatch?.newProject else null
            val sectionName = item.optString("section_name").trim()
            val resolvedSection = resolveSection(projectId, sectionName, sectionByProject)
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
            if (date == null && effectiveRepeat != null) {
                date = offlineMatch?.date ?: Recurrence.firstOnOrAfter(today, effectiveRepeat, LocalTime.now(zone), explicitTime)
            }

            val resolvedTime = when {
                date == null -> null
                explicitTime != null -> explicitTime
                hint != null -> DayParts.clock(schedulePrefs, hint)
                else -> null
            }
            val rawOffsets = buildList {
                val arr = item.optJSONArray("reminder_offsets_minutes")
                if (arr != null) for (j in 0 until arr.length()) {
                    val v = arr.optInt(j, Int.MIN_VALUE)
                    if (v in -525600..525600) add(v)
                }
            }.distinct()
            val offlineOffsets = offlineMatch?.let { listOfNotNull(it.reminder) + it.extraReminders }.orEmpty()
            val offsets = if (date != null && resolvedTime != null) {
                when {
                    rawOffsets.isNotEmpty() -> rawOffsets
                    offlineOffsets.isNotEmpty() -> offlineOffsets
                    else -> DayParts.offsets(schedulePrefs, emptyList())
                }
            } else emptyList()

            val priority = item.optString("priority").takeIf { it in setOf("none", "low", "normal", "high", "urgent") } ?: "none"
            val repeat = effectiveRepeat?.takeIf { it.startsWith("FREQ=") && date != null }
            val tags = buildList {
                val arr = item.optJSONArray("tags")
                if (arr != null) for (j in 0 until arr.length()) {
                    val tag = arr.optString(j).trim().removePrefix("@")
                    if (tag.isNotBlank()) add(tag)
                }
            }.distinct()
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
        val suggestedTitle = json.optString("suggested_title")
            .takeIf { it.isNotBlank() && !json.isNull("suggested_title") }?.trim()?.take(200)
        var body = json.optString("formatted_body").trim().ifBlank { corrected }
        if (req.prefs["note.spacing"] == "true") body = NoteLanguage.spacing(body)
        val summary = json.optString("summary")
            .takeIf { it.isNotBlank() && !json.isNull("summary") }?.trim()
        val validProjects = req.projects.filterNot { it.is_archived }.associateBy { it.id }
        val sectionsByProject = req.sections.filterNot { it.archived }.groupBy { it.project_id }
        val schedulePrefs = req.prefs.filterKeys { it.startsWith("clock.") || it in setOf("automatic", "undated", "alsoDue") }

        val extracted = mutableListOf<Suggestion>()
        val arr = json.optJSONArray("extracted_tasks")
        if (arr != null) {
            for (i in 0 until minOf(arr.length(), 30)) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                if (title.isBlank()) continue
                val projectId = item.optString("project_id")
                    .takeIf { it.isNotBlank() && !item.isNull("project_id") && it in validProjects }
                val sectionName = item.optString("section_name").trim()
                val sectionId = HybridTaskMerger.resolveSection(projectId, sectionName, sectionsByProject)
                val date = item.optString("due_date").takeIf { it.isNotBlank() && !item.isNull("due_date") }
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val time = if (date != null) {
                    item.optString("due_time").takeIf { it.isNotBlank() && !item.isNull("due_time") }
                        ?.let { runCatching { LocalTime.parse(it) }.getOrNull() }
                } else null
                val offsets = if (date != null && time != null) DayParts.offsets(schedulePrefs, emptyList()) else emptyList()
                val priority = item.optString("priority").takeIf { it in setOf("none", "low", "normal", "high", "urgent") } ?: "none"
                extracted += Suggestion(
                    title = title,
                    detail = title,
                    project = projectId,
                    section = sectionId,
                    date = date,
                    time = time,
                    priority = priority,
                    reminder = offsets.firstOrNull(),
                    extraReminders = offsets.drop(1),
                )
            }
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
