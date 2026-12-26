package ir.projectmanager

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.room.withTransaction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Match Room's instant-based offset, including midnight and daylight-saving transitions. */
internal fun Suggestion.reminderPreview(zone: ZoneId): String? {
    if (extraReminders.isNotEmpty()) return offsets.joinToString("  ·  ") {
        copy(reminder = it,extraReminders = emptyList()).reminderPreview(zone).orEmpty()
    }
    val offset = reminder ?: return null
    if (offset == 0) return tr("Reminder at due time", "یادآور سر موعد")
    if (time == null || date == null || ambiguousHour != null) return tr("${-offset} min before", "${-offset} دقیقه قبل").faDigits()
    val alert = date.atTime(time).atZone(zone).plusMinutes(offset.toLong())
    val day = when (alert.toLocalDate()) {
        date -> ""
        date.minusDays(1) -> tr("previous day, ", "روز قبل، ")
        else -> alert.toLocalDate().displayDate() + tr(", ", "، ")
    }
    return tr("Reminder $day${alert.toLocalTime().withSecond(0).withNano(0)}", "یادآور $day${alert.toLocalTime().withSecond(0).withNano(0)}").faDigits()
}

internal fun Suggestion.hasPastAlert(zone: ZoneId,now: Long = System.currentTimeMillis()): Boolean {
    if (date == null || time == null || ambiguousHour != null) return false
    val due = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
    return offsets.any { due + it * 60000L <= now }
}

private fun Suggestion.asTask(zone: ZoneId, spoken: Boolean, batch: String, index: Int): Task {
    val due = if (date != null && time != null) date.atTime(time).atZone(zone).toInstant().toEpochMilli() else null
    return Task(title = title.trim(), section_id = section, description = if (spoken) detail else "", project_id = project, due_date = date?.toString(),due_time = time?.toString(),
        due_at_utc = due, timezone = zone.id, priority = priority, recurrence_rule = repeat,
        series_id = if (repeat == null) null else newId(), occurrence_date = if (repeat == null) null else date?.toString(),
        source_type = if (spoken) "voice" else "manual", source_request_id = if (spoken) batch else null,
        dedupe_key = "$batch:$index".toByteArray().sha256())
}

internal data class Receipt(val rows: List<Suggestion>,val tasks: List<String>,val created: List<Project>)

/** Manual correction only. Never silently throw away a different destination or schedule. */
internal fun Suggestion.joinWith(next: Suggestion): Suggestion? {
    if (project != next.project || section != next.section || newProject != next.newProject ||
        listOf(this,next).any { it.needsReview || it.ambiguousHour != null || it.note.isNotBlank() }) return null
    if (date != next.date && next.date != null || time != next.time && next.time != null ||
        offsets.toSet() != next.offsets.toSet() && next.reminder != null || repeat != next.repeat && next.repeat != null ||
        priority != next.priority && next.priority != "none" && priority != "none") return null
    return copy(title = "$title و ${next.title}",
        detail = detail.ifBlank { title } + " و " + next.detail.ifBlank { next.title },
        tags = (tags + next.tags).distinct(),priority = if (priority == "none") next.priority else priority)
}

internal fun canAutoFile(rows: List<Suggestion>, tasks: List<Task>): Boolean =
    canAutoFile(rows, DuplicateIndex(tasks))

internal fun canAutoFile(rows: List<Suggestion>, index: DuplicateIndex): Boolean {
    // Do not skip the one-tap correction when a short call and a compatible
    // non-contact fragment could still be a single instruction.
    if (rows.size == 2 && rows.first().joinWith(rows.last()) != null) {
        fun contact(row: Suggestion) = row.title.startsWith("تماس با ") || Communication.isContact(row.detail.ifBlank { row.title })
        val next = rows.last()
        val independent = next.title.startsWith("خرید ") || next.title.startsWith("ارسال ") ||
            next.title.startsWith("جلسه ") || next.title.endsWith(" بنویسم")
        if (contact(rows.first()) && !contact(next) && !independent) return false
    }
    val existing = index.newBatchChecker()
    return rows.size in 1..30 && rows.all { r ->
        val destination = r.project ?: r.newProject?.let(Persian::key)
        val key = Persian.key(r.title)
        // An unambiguous local match is also a destination. In mixed batches a
        // clearly spoken action without a destination belongs in the inbox.
        val inbox = rows.size > 1 && rows.any { it.project != null || it.newProject != null } && r.title.contains(' ')
        (destination != null || inbox) && key.isNotEmpty() && !SpeechText.ghostTask(r.title) &&
            (r.namedProject || r.title.contains(' ')) && r.note.isBlank() && !r.needsReview &&
            r.ambiguousHour == null && (r.reminder == null || (r.date != null && r.time != null)) &&
            existing.addIfDistinct(destination,r.date?.toString(),r.title)
    }
}

private val noDraft = Setting("capture.draft","",0L)
private val draftSaver = listSaver<Setting,Any>(
    save = { listOf(it.value,it.updated_at) },
    restore = { Setting("capture.draft",it[0] as String,it[1] as Long) }
)

internal suspend fun Store.saveSuggestions(items: List<Suggestion>,zone: ZoneId,spoken: Boolean,batch: String,
                                           automatic: Boolean = false, draft: Setting? = null): Receipt = withTransaction {
    require(items.size in 1..30)
    val dao = records()
    val created = mutableListOf<Project>()
    val taskIds = mutableListOf<String>()
    val known = dao.projects().first().toMutableList()
    val aliases = dao.vocabulary().first().filter { it.kind == "alias" }.groupBy { it.project_id }
    // Check again inside the writer transaction: flows can lag another save/restore.
    val existing = if (automatic) DuplicateIndex(dao.tasksIncludingTrash().first()) else null
    val rows = items.mapIndexed { index,item ->
        require(!automatic || !SpeechText.ghostTask(item.title))
        require(!item.needsReview && item.ambiguousHour == null && (item.reminder == null || item.time != null && item.date != null))
        val id = item.newProject?.let { name ->
            val key = Persian.key(name)
            require(key.isNotBlank() && item.project == null && name.length <= 80)
            val matches = known.filter { p -> Persian.key(p.name) == key || aliases[p.id].orEmpty().any { Persian.key(it.alias) == key } }
            require(matches.size <= 1)
            val project = matches.singleOrNull() ?: Project(name = name.trim(),color = known.size % 5).also {
                dao.saveProject(it,emptyList()); known += it; created += it
            }
            project.id
        } ?: item.project
        if (id != null) require(known.any { it.id == id && !it.is_archived })
        val row = item.copy(project = id,newProject = null)
        val task = row.asTask(zone,spoken,batch,index)
        if (existing != null) {
            require(existing.addIfDistinct(task.project_id,task.due_date,task.title))
        }
        val steps = row.subtasks.mapIndexedNotNull { idx, sub ->
            sub.trim().takeIf { it.isNotBlank() }?.let { Subtask(task_id = task.id, title = it, position = idx) }
        }
        dao.save(task,steps,row.tags,row.offsets)
        taskIds += task.id
        row
    }
    if (draft != null) dao.consumeDraft(draft.value,draft.updated_at)
    Receipt(rows,taskIds,created)
}

internal suspend fun Store.undoCapture(receipt: Receipt) = withTransaction {
    val dao = records()
    receipt.tasks.forEach { dao.trash(it,true) }
    val remaining = dao.tasksIncludingTrash().first().filter { it.deleted_at == null }
    for (p in receipt.created) {
        if (remaining.none { it.project_id == p.id } && dao.sectionsOf(p.id).isEmpty() && dao.project(p.id)?.name == p.name) dao.removeProject(p.id,null)
    }
}

private class CapturePreview(
    val command: LocalCommand? = null,
    val targets: List<Task> = emptyList(),
    val projectTargets: List<Project> = emptyList(),
    val sectionTargets: List<Section> = emptyList(),
    val suggestions: List<Suggestion> = emptyList(),
    val automatic: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickAdd(spoken: Boolean, today: LocalDate, zone: ZoneId, defaultDay: LocalDate?, current: String?,
             projects: List<Project>, aliases: List<Alias>, tasks: List<Task>, sections: List<Section>, initial: String?, prefs: Map<String,String>, close: () -> Unit,
             dictation: @Composable (Boolean, (String) -> Unit) -> Dictation = { continuous, receive ->
                 val (names, hintTokens) = remember(projects,aliases,sections) {
                     val base = projects.flatMap { p ->
                         val trimmed = p.name.trim()
                         val stripped = when {
                             trimmed.startsWith("پروژهٔ ") -> trimmed.removePrefix("پروژهٔ ").trim()
                             trimmed.startsWith("پروژه‌ی ") -> trimmed.removePrefix("پروژه‌ی ").trim()
                             trimmed.startsWith("پروژه ") -> trimmed.removePrefix("پروژه ").trim()
                             else -> ""
                         }
                         listOf(p.name, stripped).filter { it.isNotBlank() }
                     }
                     val sectionNames = sections.filterNot { it.archived }.map { it.name }
                     val taskWords = tasks.asSequence()
                         .filter { !it.is_completed && it.deleted_at == null }
                         .take(80)
                         .flatMap { it.title.trim().split(' ', '‌').asSequence() }
                         .filter { it.length >= 2 }
                         .take(200)
                         .toList()
                     val allLabels = base + sectionNames + aliases.filter { it.kind == "alias" }.map { it.alias }
                     val keys = allLabels.map(Persian::key).toSet()
                     val words = (allLabels.flatMap { it.trim().split(' ', '‌') }.filter { it.length >= 2 } + taskWords).toSet()
                     keys to words
                 }
                 val ctx = LocalContext.current
                 val onlineActive = remember(prefs["online.assist"]) { CloudVault.activeForTasks(ctx, prefs) }
                 val recordWav = remember(onlineActive) {
                     onlineActive && CloudVault.hasCustomProvider(ctx) && CloudVault.load(ctx).sendAudio
                 }
                 rememberDictation(
                     continuous,
                     dictionary = prefs["speech.dictionary"].orEmpty(),
                     enhanced = prefs["speech.enhanced"] == "true",
                     projectKeys = names,
                     recordAudio = recordWav,
                     onlineAssist = onlineActive,
                     adaptiveWords = prefs[AdaptiveMemory.KEY_WORDS].orEmpty(),
                     adaptivePatterns = prefs[AdaptiveMemory.KEY_PATTERNS].orEmpty(),
                     wordHints = hintTokens,
                     onWords = receive,
                 )
             }, allProjects: List<Project> = projects, allTasks: List<Task> = tasks, saved: (Receipt) -> Unit) {
    val ctx = LocalContext.current
    val db = ctx.db()
    val scope = rememberCoroutineScope()
    val activeProjectIds = remember(projects) { projects.filterNot { it.is_archived }.map { it.id }.toSet() }
    val adaptiveProjects = remember(prefs[AdaptiveMemory.KEY_PROJECTS], activeProjectIds) {
        AdaptiveMemory.projectKeywords(prefs, activeProjectIds)
    }
    val vocabulary = remember(projects, aliases, tasks, adaptiveProjects) {
        lazy { ProjectVocabulary.build(projects, aliases, tasks, adaptiveKeywords = adaptiveProjects) }
    }
    val openKeys = remember(tasks) { lazy { DuplicateIndex(tasks) } }
    val colors = MaterialTheme.colorScheme
    val batch = rememberSaveable { newId() }
    var input by rememberSaveable { mutableStateOf("") }
    var fromVoice by rememberSaveable { mutableStateOf(spoken) }
    var busy by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf("") }
    var editing by remember { mutableIntStateOf(-1) }
    var manualEdit by rememberSaveable { mutableStateOf(false) }
    var reviewable by remember { mutableStateOf(false) }
    val speech = dictation(prefs["continuous"] != "false") {
        reviewable = true
        input = listOf(input,it).filter { part -> part.isNotBlank() }.joinToString("\n")
        fromVoice = true
    }
    val typed = listOf(input,speech.partial).filter { it.isNotBlank() }.joinToString("\n")
    val focus = remember { FocusRequester() }
    var started by rememberSaveable { mutableStateOf(false) }
    val voiceInput = (fromVoice || speech.listening) && !manualEdit
    val compact = prefs["compact"] != "false"
    val schedulePrefs = remember(prefs) {
        prefs.filterKeys { it.startsWith("clock.") || it in setOf("automatic","undated","alsoDue") }
    }
    val onlineTasks = remember(prefs["online.assist"]) { CloudVault.activeForTasks(ctx, prefs) }
    val onlineConfig = remember(onlineTasks) {
        if (onlineTasks) CloudVault.load(ctx).takeIf { it.isValid() } else null
    }
    var voiceRawSnapshot by remember { mutableStateOf<String?>(null) }
    var onlineOutcome by remember { mutableStateOf<HybridTaskOutcome?>(null) }
    var onlineOutcomeSource by remember { mutableStateOf("") }
    var onlineAnalyzing by remember { mutableStateOf(false) }
    var onlineJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var onlineNotice by remember { mutableStateOf("") }
    var offlineBackupInput by remember { mutableStateOf<String?>(null) }
    var holdingAutoFile by remember { mutableStateOf(false) }
    var wasListening by remember { mutableStateOf(false) }
    // Each request owns its result slot. A cancelled worker can never populate
    // a newer slot, even when the user changes A -> B -> A while it runs.
    val slot = remember(typed,vocabulary,defaultDay,current,sections,compact,schedulePrefs,initial,today,voiceInput,zone) {
        mutableStateOf(if (typed.isBlank()) CapturePreview() else null)
    }
    LaunchedEffect(slot) {
        if (typed.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(75)
        // A composition's dispatcher can be unconfined in UI tests. Always
        // publish on Android's main looper, retaining the effect's parent Job.
        launch(Dispatchers.Main.immediate) {
            slot.value = withContext(Dispatchers.Default) {
                val parsedAction = if (typed.length <= 1200) LocalCommand.parse(typed,today,schedulePrefs) else null
                if (parsedAction != null) {
                    val action = parsedAction.resolveDestination(allProjects, aliases, sections)
                    val matchedTasks = if (action.isProjectCommand || action.isSectionCommand) emptyList() else action.matches(allTasks, today)
                    val matchedProjects = if (action.isProjectCommand) action.matchesProjects(allProjects, aliases) else emptyList()
                    val matchedSections = if (action.isSectionCommand) action.matchesSections(sections, allProjects, aliases) else emptyList()
                    val fallbackSuggestions = if (
                        action.intent == "update_task" &&
                        matchedTasks.isEmpty() &&
                        action.destinationProject != null &&
                        !typed.trimStart().startsWith("کار ") &&
                        !typed.trimStart().startsWith("تسک ")
                    ) {
                        QuickParser.parse(typed, today, vocabulary.value, current, defaultDay, sections, initial, compact, voice = voiceInput, now = LocalTime.now(zone), schedulePrefs = schedulePrefs)
                    } else emptyList()
                    if (fallbackSuggestions.isEmpty()) {
                        return@withContext CapturePreview(
                            command = action,
                            targets = matchedTasks,
                            projectTargets = matchedProjects,
                            sectionTargets = matchedSections,
                        )
                    }
                }
                val suggestions = QuickParser.parse(typed,today,vocabulary.value,current,defaultDay,sections,initial,compact,voice = voiceInput,now = LocalTime.now(zone),schedulePrefs = schedulePrefs)
                val dupIndex = openKeys.value // Warm the duplicate index off the UI thread before showing cards.
                CapturePreview(suggestions = suggestions,automatic = voiceInput && canAutoFile(suggestions,dupIndex))
            }
        }
    }
    val activeOnline = onlineOutcome?.takeIf { !speech.listening && typed == onlineOutcomeSource }
    val onlineAuto by produceState(false, activeOnline, openKeys, voiceInput) {
        value = if (activeOnline != null && voiceInput && activeOnline.command == null) {
            withContext(Dispatchers.Default) { canAutoFile(activeOnline.suggestions, openKeys.value) }
        } else false
    }
    val preview = if (activeOnline != null) {
        CapturePreview(
            command = activeOnline.command,
            targets = activeOnline.commandTargets,
            projectTargets = activeOnline.projectTargets,
            sectionTargets = activeOnline.sectionTargets,
            suggestions = activeOnline.suggestions,
            automatic = onlineAuto,
        )
    } else slot.value
    val command = preview?.command
    val parsed = preview?.suggestions.orEmpty()
    val sourceText = input
    var changes by remember(typed) { mutableStateOf<Map<Int,Suggestion?>>(emptyMap()) }
    var beforeJoin by remember(typed) { mutableStateOf<Map<Int,Suggestion?>?>(null) }
    val rows = parsed.mapIndexedNotNull { i,row -> (if (changes.containsKey(i)) changes[i] else row)?.let { i to it } }
    val ready = rows.size in 1..30 && rows.all { (_,r) -> !r.needsReview && r.ambiguousHour == null && (r.reminder == null || (r.date != null && r.time != null)) }
    val dao = db.records()
    // null means Room has not answered yet. Keep the revision owned by this
    // capture separate from the live flow: a late confirmation must not clear
    // a newer draft, even if someone restored the very same text.
    val previousDraft by remember(dao) { dao.draftSnapshot().map { it ?: noDraft } }.collectAsState(null)
    var owned by rememberSaveable(stateSaver = draftSaver) { mutableStateOf(noDraft) }
    val draftLock = remember { Mutex() }
    var touched by rememberSaveable { mutableStateOf(false) }
    var draftConflict by remember { mutableStateOf(false) }
    fun draftFailure(error: Throwable) {
        if (error is StaleCaptureDraft) draftConflict = true
        else if (error !is kotlinx.coroutines.CancellationException) {
            failure = tr("Draft could not be saved.", "پیش‌نویس ذخیره نشد.")
        }
    }
    suspend fun storeText(text: String, closing: Boolean = false): Unit = draftLock.withLock {
        if (!closing && (busy || input != text)) return@withLock
        // Finish recording ownership if cancellation arrives during a Room write.
        withContext(NonCancellable) {
            if (text.isBlank()) {
                if (owned != noDraft) dao.consumeDraft(owned.value,owned.updated_at)
                owned = noDraft
            } else if (owned.value != text) {
                owned = dao.writeDraft(owned.takeUnless { it == noDraft },text)
            }
            draftConflict = false
        }
    }
    suspend fun pendingDraft() = draftLock.withLock { owned.takeUnless { it == noDraft } }
    LaunchedEffect(input,busy) {
        if (!busy && (input.isNotEmpty() || touched)) {
            touched = true
            if (!fromVoice) kotlinx.coroutines.delay(350)
            runCatching { storeText(input) }.onFailure(::draftFailure)
        }
    }
    fun dismissCapture() {
        if (busy) return
        if (speech.listening) { speech.finish(); return }
        busy = true
        scope.launch {
            runCatching { storeText(input,closing = true) }.onSuccess { close() }
                .onFailure {
                    busy = false
                    draftFailure(it)
                }
        }
    }
    fun submit(automatic: Boolean = false) {
        if (busy || !ready || input != sourceText || speech.listening) return
        val entries = rows.map { it.second }
        busy = true
        scope.launch {
            runCatching { db.saveSuggestions(entries,zone,fromVoice,batch,automatic,pendingDraft()) }
                .onSuccess { receipt ->
                    // Learn word corrections and project-keyword associations for future offline & online accuracy
                    runCatching {
                        var wordsRaw = prefs[AdaptiveMemory.KEY_WORDS].orEmpty()
                        val initialVoice = voiceRawSnapshot ?: offlineBackupInput
                        if (!initialVoice.isNullOrBlank() && initialVoice != sourceText) {
                            wordsRaw = AdaptiveMemory.learnFromAlignment(wordsRaw, initialVoice, sourceText).first
                        }
                        var projectsRaw = prefs[AdaptiveMemory.KEY_PROJECTS].orEmpty()
                        for (savedRow in receipt.rows) {
                            val pid = savedRow.project
                            if (!pid.isNullOrBlank()) {
                                projectsRaw = AdaptiveMemory.learnProjectKeywords(projectsRaw, savedRow.title, pid)
                            }
                        }
                        var patternsRaw = prefs[AdaptiveMemory.KEY_PATTERNS].orEmpty()
                        val backup = offlineBackupInput
                        if (!backup.isNullOrBlank() && backup != sourceText && backup.length <= 100 && sourceText.length <= 100) {
                            patternsRaw = AdaptiveMemory.learnPattern(patternsRaw, backup, sourceText)
                        }
                        val updates = buildList {
                            if (wordsRaw != prefs[AdaptiveMemory.KEY_WORDS].orEmpty()) add(Setting(AdaptiveMemory.KEY_WORDS, wordsRaw))
                            if (projectsRaw != prefs[AdaptiveMemory.KEY_PROJECTS].orEmpty()) add(Setting(AdaptiveMemory.KEY_PROJECTS, projectsRaw))
                            if (patternsRaw != prefs[AdaptiveMemory.KEY_PATTERNS].orEmpty()) add(Setting(AdaptiveMemory.KEY_PATTERNS, patternsRaw))
                        }
                        if (updates.isNotEmpty()) dao.storeSettings(updates)
                    }
                    (ctx.applicationContext as? ProjectManagerApp)?.requestAlertRefresh()
                    saved(receipt)
                }.onFailure { failure = if (automatic) tr("Auto-filing stopped. Check for duplicates or an invalid destination.", "ثبت خودکار متوقف شد. مقصد یا کار تکراری را بررسی کنید.") else tr("Could not save. Check the project name, archive and time.", "ذخیره نشد. نام پروژه، بایگانی و زمان را بررسی کنید."); busy = false }
        }
    }
    fun triggerOnlineAnalysis(wav: ByteArray?, snapshot: String, holdAuto: Boolean, wavChunks: List<ByteArray> = listOfNotNull(wav)) {
        if (!onlineTasks || snapshot.isBlank() || onlineAnalyzing) return
        if (!CloudVault.hasNetwork(ctx)) {
            onlineNotice = tr("Offline — using offline analysis", "بدون اینترنت — تحلیل آفلاین حفظ شد")
            holdingAutoFile = false
            return
        }
        onlineAnalyzing = true
        onlineNotice = ""
        if (holdAuto) holdingAutoFile = true
        val offlineAlts = speech.phrases.flatMap { it.others }.distinct().take(6)
        val cloudAlts = speech.cloudAlternatives.distinct().take(4)
        val wordsPref = prefs[AdaptiveMemory.KEY_WORDS].orEmpty()
        val patternsPref = prefs[AdaptiveMemory.KEY_PATTERNS].orEmpty()
        onlineJob = scope.launch {
            runCatching {
                val req = OnlineTaskRequest(
                    now = java.time.ZonedDateTime.now(zone),
                    zone = zone,
                    transcript = snapshot,
                    offlineTranscript = snapshot,
                    offlineAlternatives = offlineAlts,
                    projects = allProjects,
                    aliases = aliases,
                    sections = sections,
                    openTasks = allTasks,
                    schedulePrefs = schedulePrefs,
                    currentProjectId = current,
                    currentSectionId = initial,
                    defaultDate = defaultDay,
                    cloudAlternatives = cloudAlts,
                    adaptiveKeywords = adaptiveProjects,
                    adaptiveWords = wordsPref,
                )
                OnlineClient().analyzeTasksAuto(
                    config = onlineConfig,
                    req = req,
                    wav = wav,
                    cloudAlternatives = cloudAlts,
                    usedCloudMic = speech.activeEngine == "online_cloud",
                    adaptiveWords = wordsPref,
                    adaptiveProjects = adaptiveProjects,
                    currentProject = current,
                    defaultDay = defaultDay,
                    initialSection = initial,
                    compact = compact,
                    adaptivePatterns = patternsPref,
                    wavChunks = wavChunks,
                )
            }.onSuccess { outcome ->
                if (input == snapshot) {
                    if (outcome.transcript.isNotBlank() && outcome.transcript != snapshot) {
                        offlineBackupInput = snapshot
                        onlineOutcomeSource = outcome.transcript
                        input = outcome.transcript
                        val (updatedWords, pairs) = AdaptiveMemory.learnFromAlignment(wordsPref, snapshot, outcome.transcript)
                        val updatedPatterns = AdaptiveMemory.learnPattern(patternsPref, snapshot, outcome.transcript)
                        val updates = buildList {
                            if (pairs.isNotEmpty() && updatedWords != wordsPref) add(Setting(AdaptiveMemory.KEY_WORDS, updatedWords))
                            if (updatedPatterns != patternsPref) add(Setting(AdaptiveMemory.KEY_PATTERNS, updatedPatterns))
                        }
                        if (updates.isNotEmpty()) {
                            runCatching { dao.storeSettings(updates) }
                        }
                    } else {
                        onlineOutcomeSource = snapshot
                    }
                    onlineOutcome = outcome
                }
                onlineAnalyzing = false
                holdingAutoFile = false
                onlineJob = null
            }.onFailure { e ->
                if (e !is kotlinx.coroutines.CancellationException) {
                    onlineNotice = tr("Online unavailable — keeping offline result", "ارتباط آنلاین برقرار نشد — نتیجهٔ آفلاین حفظ شد")
                }
                onlineAnalyzing = false
                holdingAutoFile = false
                onlineJob = null
            }
        }
    }
    LaunchedEffect(onlineAnalyzing) {
        while (onlineAnalyzing) {
            kotlinx.coroutines.delay(250)
            if (onlineAnalyzing && !CloudVault.hasNetwork(ctx)) {
                onlineJob?.cancel()
                onlineJob = null
                onlineAnalyzing = false
                holdingAutoFile = false
                onlineNotice = tr("Connection lost — keeping offline result", "اینترنت قطع شد — نتیجهٔ آفلاین حفظ شد")
                break
            }
        }
    }
    LaunchedEffect(speech.listening) {
        if (speech.listening) {
            wasListening = true
            holdingAutoFile = onlineTasks
            onlineNotice = ""
        } else if (wasListening) {
            wasListening = false
            if (voiceRawSnapshot == null && input.isNotBlank()) voiceRawSnapshot = input
            if (onlineTasks && input.isNotBlank()) {
                triggerOnlineAnalysis(speech.recordedWav, input, holdAuto = true, wavChunks = speech.recordedWavChunks)
            } else {
                holdingAutoFile = false
            }
        }
    }
    // Appending a second dictation must not silently approve an earlier uncertain segment.
    var reviewRequired by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(speech.uncertain,input) {
        if (input.isBlank()) reviewRequired = false
        else if (speech.uncertain) reviewRequired = true
    }
    LaunchedEffect(speech.completed,speech.listening,preview,holdingAutoFile) {
        if (speech.completed && !speech.listening && !holdingAutoFile && preview != null) {
            speech.completed = false
            if (!reviewRequired && !speech.uncertain && !manualEdit && prefs["autoFile"] != "false" && changes.isEmpty() && parsed.none { it.hasPastAlert(zone) } && preview.automatic) submit(automatic = true)
        }
    }
    // Keep the editor and IME in the activity window. In particular, Android 11
    // no longer needs to transfer focus to an attached bottom-sheet dialog.
    androidx.activity.compose.BackHandler { dismissCapture() }
    Surface(Modifier.fillMaxSize(),color = colors.surface) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CaptureTitle(speech, fromVoice, Modifier.weight(1f))
                IconButton({ dismissCapture() },enabled = !busy,modifier = Modifier.testTag("closeCapture")) { Icon(Icons.Rounded.Close,tr("Close", "بستن")) }
            }
            if (draftConflict && input.isNotBlank() && !speech.listening) {
                Text(tr("Another draft was kept. Save these tasks or close without saving this text.",
                    "پیش‌نویس دیگر حفظ شد. کارها را ثبت کنید یا بدون ذخیرهٔ این متن ببندید."),color = colors.error)
                TextButton(close,Modifier.testTag("leaveUnsaved"),enabled = !busy) {
                    Text(tr("Close without saving", "بستن بدون ذخیره"))
                }
            }
            val resumable = previousDraft
            if (!speech.listening && input.isEmpty() && owned == noDraft && resumable != null && resumable.value.isNotBlank()) {
                Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
                    TextButton({
                        if (input.isEmpty() && !busy && !speech.listening) {
                            owned = resumable
                            input = resumable.value
                            manualEdit = true
                            focus.requestFocus()
                        }
                    },Modifier.weight(1f).testTag("resumeDraft"),enabled = !busy) {
                        Text(tr("Resume draft", "ادامهٔ پیش‌نویس قبلی"))
                    }
                    TextButton({
                        scope.launch {
                            runCatching { dao.consumeDraft(resumable.value,resumable.updated_at) }.onFailure {
                                if (it !is kotlinx.coroutines.CancellationException) failure = tr("Could not discard draft.", "حذف پیش‌نویس انجام نشد.")
                            }
                        }
                    },Modifier.weight(1f),enabled = !busy) {
                        Text(tr("Discard draft", "حذف پیش‌نویس"))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                EditorInput(if (speech.listening) typed else input, { if (it.length <= 9000) { reviewable = false; input = it; manualEdit = it.isNotBlank(); failure = "" } },
                    Modifier.weight(1f).testTag("quickInput").focusRequester(focus).padding(vertical = 10.dp),
                    limit = 9000, readOnly = speech.listening || busy, maxLines = 4,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface, fontSize = 18.sp, lineHeight = 31.sp),
                    cursorBrush = SolidColor(colors.primary),decorationBox = { field ->
                        Box(Modifier.heightIn(min = 52.dp)) {
                            if (typed.isEmpty()) Text(if (speech.listening) tr("Speak in Persian, e.g. پروژه کاری فردا ساعت نه صبح گزارش بفرستم", "مثلاً: پروژه کاری فردا ساعت نه صبح گزارش بفرستم") else tr("What needs doing?", "چه کاری می‌خواهید انجام دهید؟"),color = colors.onSurfaceVariant)
                            field()
                        }
                    })
                if (!speech.listening && !busy && input.isNotBlank()) {
                    IconButton(
                        onClick = {
                            input = ""
                            manualEdit = false
                            reviewable = false
                            failure = ""
                            onlineOutcome = null
                            onlineOutcomeSource = ""
                            offlineBackupInput = null
                            onlineNotice = ""
                            changes = emptyMap()
                            beforeJoin = null
                            focus.requestFocus()
                        },
                        modifier = Modifier.testTag("clearQuickInput").size(36.dp),
                    ) {
                        Icon(Icons.Rounded.Close, tr("Clear", "پاک کردن"), tint = colors.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
            LaunchedEffect(previousDraft != null) {
                if (!started && (spoken || previousDraft != null)) {
                    started = true
                    if (spoken) speech.start() else if (previousDraft == noDraft) focus.requestFocus()
                }
            }
            if (speech.listening) {
                VoiceWaveform(level = { speech.level }, color = colors.primary)
                Text(
                    tr("Take your time — pauses keep the same task. Say «next» or «next task» to add another.",
                        "با آرامش فکر کنید و بگویید؛ با مکث کار جدا نمی‌شود مگر اینکه «بعدش» یا «کار بعدی» بگویید."),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
            if ((reviewRequired || speech.uncertain) && !speech.listening) Text(tr("Check the recognized text and time before saving.", "پیش از ثبت، متن و ساعت تشخیص‌داده‌شده را بررسی کنید."),color = colors.error)
            if (speech.statusHint.isNotBlank()) Text(speech.statusHint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            if (speech.error.isNotEmpty()) Text(speech.error,color = colors.error,style = MaterialTheme.typography.bodyMedium)
            if (onlineTasks && !speech.listening) {
                if (onlineAnalyzing) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(tr("Refining with online + offline AI…", "در حال تحلیل ترکیبی آنلاین + آفلاین…"), style = MaterialTheme.typography.bodySmall, color = colors.primary)
                    }
                } else if (activeOnline != null) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.CloudDone, null, Modifier.size(16.dp), tint = colors.primary)
                        Text(
                            if (activeOnline.usedAudioStt) tr("Boosted with online voice + AI", "تقویت‌شده با گفتار و تحلیل آنلاین")
                            else tr("Boosted with online AI", "تقویت‌شده با تحلیل آنلاین"),
                            style = MaterialTheme.typography.labelMedium, color = colors.primary, modifier = Modifier.weight(1f)
                        )
                        val backup = offlineBackupInput
                        if (backup != null) {
                            TextButton({
                                onlineOutcome = null
                                onlineOutcomeSource = ""
                                input = backup
                                offlineBackupInput = null
                            }, Modifier.testTag("revertOfflineTask")) {
                                Text(tr("Use offline text", "متن آفلاین"))
                            }
                        }
                    }
                } else if (input.isNotBlank() && !busy) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { triggerOnlineAnalysis(null, input, holdAuto = false) },
                            modifier = Modifier.testTag("onlineAnalyzeTasks"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("Enhance online", "تحلیل آنلاین"), style = MaterialTheme.typography.labelMedium)
                        }
                        if (onlineNotice.isNotBlank()) {
                            Text(onlineNotice, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                        }
                    }
                } else if (onlineNotice.isNotBlank()) {
                    Text(onlineNotice, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (!speech.listening && !busy && reviewable && changes.isEmpty()) {
                Alternatives(speech.phrases) { index,choice ->
                    val suffix = speech.phrases.joinToString("\n") { it.text }
                    if (input.endsWith(suffix)) {
                        val oldPhrase = speech.phrases[index].text
                        val replaced = speech.phrases[index].edit(choice)
                        val proposed = input.dropLast(suffix.length) + speech.phrases.mapIndexed { i,item ->
                            if (i == index) replaced.text else item.text
                        }.joinToString("\n")
                        if (proposed.length <= 9000) {
                            speech.phrases[index] = replaced
                            input = proposed
                            reviewRequired = true
                            speech.completed = false
                            val updatedWords = AdaptiveMemory.learnPair(prefs[AdaptiveMemory.KEY_WORDS], oldPhrase, choice)
                            if (updatedWords != prefs[AdaptiveMemory.KEY_WORDS].orEmpty()) {
                                scope.launch { runCatching { dao.storeSettings(listOf(Setting(AdaptiveMemory.KEY_WORDS, updatedWords))) } }
                            }
                        } else failure = tr("Maximum 9,000 characters", "حداکثر ۹۰۰۰ نویسه")
                    }
                }
            }
            if (command != null && !speech.listening) {
                val date = command.date?.let { SolarDate.from(it).display() + (command.time?.let { clock -> "  $clock".faDigits() } ?: "") }
                if (command.isProjectCommand) {
                    val projectTargets = preview?.projectTargets.orEmpty()
                    var deletingProj by remember(command, typed) { mutableStateOf<Project?>(null) }
                    var keepTasks by remember(command, typed) { mutableStateOf(command.keepTasksOnDelete) }
                    val projectChangeSummary = buildList {
                        command.newProjectName?.let { add(tr("Name: «$it»", "نام: «$it»")) }
                        command.projectColor?.let { idx ->
                            val names = listOf(tr("Green", "سبز"), tr("Purple", "بنفش"), tr("Orange", "نارنجی"), tr("Blue", "آبی"), tr("Pink", "صورتی"))
                            add(tr("Color: ${names.getOrElse(idx) { idx.toString() }}", "رنگ: ${names.getOrElse(idx) { idx.toString() }}"))
                        }
                        if (command.clearProjectDescription) add(tr("Clear description", "حذف توضیحات"))
                        else command.projectDescription?.let { add(tr("Note: «${it.take(30)}»", "توضیح: «${it.take(30)}»")) }
                        command.setDefaultProject?.let { add(if (it) tr("Default project", "پروژهٔ پیش‌فرض") else tr("Unset default", "خروج از پیش‌فرض")) }
                        if (command.addProjectAliases.isNotEmpty()) add(tr("+Alias: ${command.addProjectAliases.joinToString(", ")}", "+نام مستعار: ${command.addProjectAliases.joinToString("، ")}"))
                        if (command.removeProjectAliases.isNotEmpty()) add(tr("-Alias: ${command.removeProjectAliases.joinToString(", ")}", "-نام مستعار: ${command.removeProjectAliases.joinToString("، ")}"))
                        if (command.addProjectKeywords.isNotEmpty()) add(tr("+Keyword: ${command.addProjectKeywords.joinToString(", ")}", "+کلیدواژه: ${command.addProjectKeywords.joinToString("، ")}"))
                        if (command.removeProjectKeywords.isNotEmpty()) add(tr("-Keyword: ${command.removeProjectKeywords.joinToString(", ")}", "-کلیدواژه: ${command.removeProjectKeywords.joinToString("، ")}"))
                    }.joinToString(" · ")
                    val moveDestName = command.deleteProjectMoveToId?.let { mid -> allProjects.find { it.id == mid }?.displayName } ?: command.deleteProjectMoveTo
                    val projLabel = when (command.intent) {
                        "create_project" -> tr("Create project «${command.newProjectName.orEmpty()}»", "ایجاد پروژهٔ «${command.newProjectName.orEmpty()}»")
                        "rename_project" -> tr("Rename project to «${command.newProjectName.orEmpty()}»", "تغییر نام پروژه به «${command.newProjectName.orEmpty()}»")
                        "update_project" -> tr("Update project${if (projectChangeSummary.isNotBlank()) " • $projectChangeSummary" else ""}", "ویرایش پروژه${if (projectChangeSummary.isNotBlank()) " • $projectChangeSummary" else ""}")
                        "archive_project" -> tr("Choose a project to archive", "برای بایگانی، پروژه را انتخاب کنید")
                        "unarchive_project" -> tr("Choose a project to restore from archive", "برای خروج از بایگانی، پروژه را انتخاب کنید")
                        "delete_project" -> tr("Choose a project to delete${if (!moveDestName.isNullOrBlank()) " (move tasks to $moveDestName)" else ""}", "برای حذف، پروژه را انتخاب کنید${if (!moveDestName.isNullOrBlank()) " (انتقال کارها به $moveDestName)" else ""}")
                        else -> ""
                    }
                    Text(projLabel, color = colors.primary)
                    if (command.intent == "create_project") {
                        ListItem(
                            headlineContent = { Text(command.newProjectName.orEmpty()) },
                            supportingContent = { Text(tr("New project", "پروژهٔ جدید")) },
                            trailingContent = {
                                TextButton({
                                    if (!busy && input == sourceText && !speech.listening) {
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                val draft = pendingDraft()
                                                db.withTransaction {
                                                    db.confirmProjectCommand(command)
                                                    if (draft != null) dao.consumeDraft(draft.value, draft.updated_at)
                                                }
                                                ctx.refreshAlerts()
                                            }.onSuccess { close() }
                                                .onFailure { busy = false; failure = tr("Could not create project (may already exist).", "ساخت پروژه انجام نشد (احتمالاً تکراری است).") }
                                        }
                                    }
                                }, enabled = !busy, modifier = Modifier.testTag("confirmCommand")) {
                                    Text(tr("Create", "ایجاد پروژه"))
                                }
                            }
                        )
                    } else {
                        if (command.intent == "delete_project" && projectTargets.isNotEmpty() && command.deleteProjectMoveToId == null) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(keepTasks, { keepTasks = it }, enabled = !busy)
                                Text(tr("Keep existing tasks in Inbox", "نگهداری کارهای موجود در ورودی"), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (projectTargets.isEmpty()) Text(tr("No matching project found.", "پروژه‌ای با این نام پیدا نشد."))
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            itemsIndexed(projectTargets, key = { _, proj -> proj.id }) { _, proj ->
                                ListItem(
                                    headlineContent = { Text(proj.displayName) },
                                    supportingContent = { Text(if (proj.is_archived) tr("Archived", "بایگانی‌شده") else tr("Active", "فعال")) },
                                    trailingContent = {
                                        TextButton({
                                            if (!busy && input == sourceText && !speech.listening) {
                                                if (command.intent == "delete_project" && deletingProj != proj) {
                                                    deletingProj = proj
                                                    return@TextButton
                                                }
                                                deletingProj = null
                                                busy = true
                                                scope.launch {
                                                    runCatching {
                                                        val draft = pendingDraft()
                                                        db.withTransaction {
                                                            db.confirmProjectCommand(command, proj, keepTasks)
                                                            if (draft != null) dao.consumeDraft(draft.value, draft.updated_at)
                                                        }
                                                        ctx.refreshAlerts()
                                                    }.onSuccess { close() }
                                                        .onFailure { busy = false; failure = tr("Could not update project.", "تغییر پروژه انجام نشد.") }
                                                }
                                            }
                                        }, enabled = !busy, modifier = Modifier.testTag("confirmCommand")) {
                                            Text(when (command.intent) {
                                                "rename_project" -> tr("Rename", "تغییر نام")
                                                "update_project" -> tr("Apply", "اعمال")
                                                "archive_project" -> tr("Archive", "بایگانی")
                                                "unarchive_project" -> tr("Restore", "فعال‌سازی")
                                                "delete_project" -> if (deletingProj == proj) tr("Confirm delete", "تأیید حذف") else tr("Delete…", "حذف…")
                                                else -> tr("Apply", "اعمال")
                                            })
                                        }
                                    }
                                )
                            }
                        }
                    }
                } else if (command.isSectionCommand) {
                    val sectionTargets = preview?.sectionTargets.orEmpty()
                    var deletingSec by remember(command, typed) { mutableStateOf<Section?>(null) }
                    val secProjName = command.sectionProjectId?.let { pid -> allProjects.find { it.id == pid }?.displayName }
                        ?: command.destinationProjectId?.let { pid -> allProjects.find { it.id == pid }?.displayName }
                        ?: command.sectionProjectName
                        ?: command.destinationProject
                    val secLabel = when (command.intent) {
                        "create_section" -> tr("Create section «${command.newSectionName.orEmpty()}»${secProjName?.let { " in $it" }.orEmpty()}", "ایجاد بخش «${command.newSectionName.orEmpty()}»${secProjName?.let { " در $it" }.orEmpty()}")
                        "rename_section" -> tr("Rename section to «${command.newSectionName.orEmpty()}»", "تغییر نام بخش به «${command.newSectionName.orEmpty()}»")
                        "move_section" -> tr("Move section to «${secProjName.orEmpty()}»", "انتقال بخش به «${secProjName.orEmpty()}»")
                        "duplicate_section" -> tr("Duplicate section", "کپی کردن بخش")
                        "archive_section" -> tr("Choose a section to archive", "برای بایگانی، بخش را انتخاب کنید")
                        "unarchive_section" -> tr("Choose a section to unarchive", "برای خروج از بایگانی، بخش را انتخاب کنید")
                        "reorder_section" -> tr("Reorder section (${if ((command.reorderDelta ?: -1) < 0) "up" else "down"})", "جابه‌جایی ترتیب بخش (${if ((command.reorderDelta ?: -1) < 0) "بالا" else "پایین"})")
                        "delete_section" -> tr("Choose a section to delete", "برای حذف، بخش را انتخاب کنید")
                        else -> ""
                    }
                    Text(secLabel, color = colors.primary)
                    if (command.intent == "create_section") {
                        if (command.sectionProjectId == null) {
                            Text(tr("Specify which project this section belongs to.", "مشخص کنید این بخش در کدام پروژه ساخته شود."))
                        } else {
                            ListItem(
                                headlineContent = { Text(command.newSectionName.orEmpty()) },
                                supportingContent = { Text(secProjName.orEmpty()) },
                                trailingContent = {
                                    TextButton({
                                        if (!busy && input == sourceText && !speech.listening) {
                                            busy = true
                                            scope.launch {
                                                runCatching {
                                                    val draft = pendingDraft()
                                                    db.withTransaction {
                                                        db.confirmSectionCommand(command)
                                                        if (draft != null) dao.consumeDraft(draft.value, draft.updated_at)
                                                    }
                                                }.onSuccess { close() }
                                                    .onFailure { busy = false; failure = tr("Could not create section (may already exist).", "ساخت بخش انجام نشد (احتمالاً تکراری است).") }
                                            }
                                        }
                                    }, enabled = !busy, modifier = Modifier.testTag("confirmCommand")) {
                                        Text(tr("Create", "ایجاد بخش"))
                                    }
                                }
                            )
                        }
                    } else {
                        if (sectionTargets.isEmpty()) Text(tr("No matching section found.", "بخشی با این نام پیدا نشد."))
                        LazyColumn(Modifier.weight(1f, fill = false)) {
                            itemsIndexed(sectionTargets, key = { _, sec -> sec.id }) { _, sec ->
                                val owner = allProjects.find { it.id == sec.project_id }?.displayName.orEmpty()
                                ListItem(
                                    headlineContent = { Text(sec.name) },
                                    supportingContent = { Text(listOfNotNull(owner.ifBlank { null }, if (sec.archived) tr("Archived", "بایگانی‌شده") else null).joinToString(" · ")) },
                                    trailingContent = {
                                        TextButton({
                                            if (!busy && input == sourceText && !speech.listening) {
                                                if (command.intent == "delete_section" && deletingSec != sec) {
                                                    deletingSec = sec
                                                    return@TextButton
                                                }
                                                deletingSec = null
                                                busy = true
                                                scope.launch {
                                                    runCatching {
                                                        val draft = pendingDraft()
                                                        db.withTransaction {
                                                            db.confirmSectionCommand(command, sec)
                                                            if (draft != null) dao.consumeDraft(draft.value, draft.updated_at)
                                                        }
                                                        ctx.refreshAlerts()
                                                    }.onSuccess { close() }
                                                        .onFailure { busy = false; failure = tr("Could not update section.", "تغییر بخش انجام نشد.") }
                                                }
                                            }
                                        }, enabled = !busy, modifier = Modifier.testTag("confirmCommand")) {
                                            Text(when (command.intent) {
                                                "rename_section" -> tr("Rename", "تغییر نام")
                                                "move_section" -> tr("Move", "انتقال")
                                                "duplicate_section" -> tr("Duplicate", "کپی")
                                                "archive_section" -> tr("Archive", "بایگانی")
                                                "unarchive_section" -> tr("Restore", "بازگردانی")
                                                "reorder_section" -> tr("Reorder", "جابه‌جایی")
                                                "delete_section" -> if (deletingSec == sec) tr("Confirm delete", "تأیید حذف") else tr("Delete…", "حذف…")
                                                else -> tr("Apply", "اعمال")
                                            })
                                        }
                                    }
                                )
                            }
                        }
                    }
                } else if (command.intent == "empty_trash") {
                    val trashedCount = remember(allTasks) { allTasks.count { it.deleted_at != null } }
                    var confirmEmpty by remember(command, typed) { mutableStateOf(false) }
                    Text(tr("Empty Trash (${trashedCount} item(s))", "خالی کردن سطل بازیابی ($trashedCount مورد)").faDigits(), color = colors.primary)
                    if (trashedCount == 0) {
                        Text(tr("Trash is already empty.", "سطل بازیابی خالی است."))
                    } else {
                        ListItem(
                            headlineContent = { Text(tr("Permanently delete $trashedCount trashed task(s)", "حذف دائمی $trashedCount کار داخل سطل").faDigits()) },
                            trailingContent = {
                                TextButton({
                                    if (!busy && input == sourceText && !speech.listening) {
                                        if (!confirmEmpty) {
                                            confirmEmpty = true
                                            return@TextButton
                                        }
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                val draft = pendingDraft()
                                                db.withTransaction {
                                                    db.confirmTrashCommand(command)
                                                    if (draft != null) dao.consumeDraft(draft.value, draft.updated_at)
                                                }
                                                ctx.refreshAlerts()
                                            }.onSuccess { close() }
                                                .onFailure { busy = false; failure = tr("Could not empty Trash.", "خالی کردن سطل انجام نشد.") }
                                        }
                                    }
                                }, enabled = !busy, modifier = Modifier.testTag("confirmCommand")) {
                                    Text(if (confirmEmpty) tr("Confirm empty", "تأیید پاک‌سازی") else tr("Empty Trash…", "خالی کردن…"), color = colors.error)
                                }
                            }
                        )
                    }
                } else {
                    val targets = preview?.targets.orEmpty()
                    var deleting by remember(command,typed) { mutableStateOf<Task?>(null) }
                    val destProjName = when {
                        command.clearProject -> tr("Inbox", "ورودی")
                        command.destinationProjectId != null -> allProjects.find { it.id == command.destinationProjectId }?.displayName ?: command.destinationProject
                        else -> command.destinationProject
                    }
                    val destSecName = command.destinationSectionId?.let { sid -> sections.find { it.id == sid }?.name } ?: command.destinationSection
                    val statusLabels = mapOf(
                        "INBOX" to tr("Inbox", "ورودی"),
                        "NEXT" to tr("Next", "بعدی"),
                        "IN_PROGRESS" to tr("In progress", "در حال انجام"),
                        "WAITING" to tr("Waiting", "در انتظار"),
                        "COMPLETED" to tr("Completed", "تکمیل‌شده"),
                        "ARCHIVED" to tr("Archived", "بایگانی"),
                    )
                    val changeSummary = buildList {
                        command.newTitle?.let { add(tr("Title: «$it»", "عنوان: «$it»")) }
                        if (command.clearDescription) add(tr("Clear note", "حذف توضیحات"))
                        else if (command.appendDescription != null) add(tr("+Note: «${command.appendDescription.take(30)}»", "+توضیح: «${command.appendDescription.take(30)}»"))
                        else command.newDescription?.let { add(tr("Note: «${it.take(30)}»", "توضیح: «${it.take(30)}»")) }
                        destProjName?.let { add(tr("Project: $it", "پروژه: $it")) }
                        if (command.clearSection) add(tr("Clear section", "بدون بخش"))
                        else destSecName?.let { add(tr("Section: $it", "بخش: $it")) }
                        command.newStatus?.let { add(tr("Status: ${statusLabels[it] ?: it}", "وضعیت: ${statusLabels[it] ?: it}")) }
                        if (command.clearDate) add(tr("Clear date", "حذف تاریخ"))
                        else if (command.clearTime) add(tr("Clear time", "حذف ساعت"))
                        else if (date != null) add(date)
                        else command.time?.let { add(it.toString().faDigits()) }
                        command.shiftDays?.let { d -> add(if (d > 0) tr("+$d day(s)", "+$d روز").faDigits() else tr("$d day(s)", "$d روز").faDigits()) }
                        command.shiftMinutes?.let { m -> add(if (m > 0) tr("+$m min", "+$m دقیقه").faDigits() else tr("$m min", "$m دقیقه").faDigits()) }
                        command.priority?.let { add(priorities[it] ?: it) }
                        if (command.clearRepeat) add(tr("Clear repeat", "حذف تکرار"))
                        else command.newRepeat?.let { add(Recurrence.describe(it)) }
                        if (command.clearReminders) add(tr("Clear reminders", "حذف یادآور"))
                        else if (command.snoozeMinutes != null) add(tr("Snooze ${command.snoozeMinutes} min", "تعویق ${command.snoozeMinutes} دقیقه").faDigits())
                        else command.setReminders?.let { add(tr("Set reminder", "تنظیم یادآور")) }
                        if (command.clearTags) add(tr("Clear tags", "حذف برچسب‌ها"))
                        if (command.addTags.isNotEmpty()) add("+${command.addTags.joinToString(" ") { "@$it" }}")
                        if (command.removeTags.isNotEmpty()) add("-${command.removeTags.joinToString(" ") { "@$it" }}")
                        if (command.addSubtasks.isNotEmpty()) add(tr("+${command.addSubtasks.size} subtask(s)", "+${command.addSubtasks.size} زیرکار").faDigits())
                        command.completeSubtask?.let { add(tr("✓ $it", "✓ $it")) }
                        command.reopenSubtask?.let { add(tr("↺ $it", "↺ $it")) }
                        command.removeSubtask?.let { add(tr("✕ $it", "✕ $it")) }
                        if (command.renameSubtaskFrom != null && command.renameSubtaskTo != null) {
                            add("${command.renameSubtaskFrom} → ${command.renameSubtaskTo}")
                        }
                    }.joinToString(" · ")
                    val queryLabel = when (command.queryFilter) {
                        "overdue" -> tr("Overdue tasks", "کارهای عقب‌افتاده")
                        "week" -> tr("This week's tasks", "کارهای این هفته")
                        "undated" -> tr("Undated tasks", "کارهای بدون تاریخ")
                        "urgent" -> tr("Urgent & high-priority tasks", "کارهای فوری و مهم")
                        "completed" -> tr("Completed tasks", "کارهای تکمیل‌شده")
                        "archived" -> tr("Archived tasks", "کارهای بایگانی‌شده")
                        "project" -> tr("Project tasks", "کارهای پروژه")
                        "tag" -> tr("Tasks tagged @${command.queryTag.orEmpty()}", "کارهای برچسب‌دار @${command.queryTag.orEmpty()}")
                        else -> tr("Tasks for ${date.orEmpty()}", "کارهای ${date.orEmpty()}")
                    }
                    val label = when (command.intent) {
                        "delete_task" -> tr("Choose a task to move to Trash", "برای انتقال به سطل بازیابی، کار را انتخاب کنید")
                        "restore_task" -> tr("Choose a trashed task to restore", "برای بازیابی از سطل، کار را انتخاب کنید")
                        "purge_task" -> tr("Choose a trashed task to delete permanently", "برای حذف همیشگی، کار را انتخاب کنید")
                        "update_priority" -> tr("Choose a task • ${priorities[command.priority]}", "انتخاب کار • اولویت ${priorities[command.priority]}")
                        "query_tasks" -> queryLabel
                        "complete_task" -> tr("Choose a task to complete", "برای تکمیل، کار را انتخاب کنید")
                        "reopen_task" -> tr("Choose a completed task to reopen", "برای باز کردن مجدد، کار را انتخاب کنید")
                        "copy_task" -> tr("Choose a task to copy${if (changeSummary.isNotBlank()) " ($changeSummary)" else ""}", "برای کپی، کار را انتخاب کنید${if (changeSummary.isNotBlank()) " ($changeSummary)" else ""}")
                        "update_task" -> tr("Choose a task to update${if (changeSummary.isNotBlank()) " • $changeSummary" else ""}", "ویرایش کار${if (changeSummary.isNotBlank()) " • $changeSummary" else ""}؛ کار را انتخاب کنید")
                        else -> tr("Specify the project name or exact day.", "نام پروژه یا روز دقیق را در متن مشخص کنید.")
                    }
                    Text(label,color = colors.primary)
                    if (targets.isEmpty() && command.intent != "needs_clarification") Text(
                        when (command.intent) {
                            "reopen_task" -> tr("No completed tasks found.", "کار تکمیل‌شده‌ای پیدا نشد.")
                            "restore_task", "purge_task" -> tr("No matching tasks found in Trash.", "کار مطابقی در سطل بازیابی پیدا نشد.")
                            else -> tr("No matching tasks found.", "کار مطابقی پیدا نشد.")
                        }
                    )
                    LazyColumn(Modifier.weight(1f,fill = false)) {
                        itemsIndexed(targets,key = { _,task -> task.id }) { _,task ->
                            ListItem(headlineContent = { Text(task.title) },supportingContent = {
                                Text(listOfNotNull(
                                    allProjects.find { it.id == task.project_id }?.displayName ?: tr("Inbox", "ورودی"),
                                    task.due_date?.let { SolarDate.from(LocalDate.parse(it)).display() },
                                    task.due_time?.faDigits(),
                                    if (task.deleted_at != null) tr("In Trash", "در سطل") else if (task.is_completed) tr("Completed", "تکمیل‌شده") else if (task.status == "ARCHIVED") tr("Archived", "بایگانی") else null,
                                ).joinToString(" · "))
                            },trailingContent = {
                                if (command.intent != "query_tasks") TextButton({
                                    if (!busy && input == sourceText && !speech.listening) {
                                        if ((command.intent == "delete_task" || command.intent == "purge_task") && deleting != task) {
                                            deleting = task
                                            return@TextButton
                                        }
                                        deleting = null
                                        busy = true
                                        scope.launch {
                                            runCatching {
                                                val draft = pendingDraft()
                                                db.withTransaction {
                                                    if (command.isTrashCommand) db.confirmTrashCommand(command, task)
                                                    else db.confirmCommand(command, task)
                                                    if (draft != null) dao.consumeDraft(draft.value,draft.updated_at)
                                                }
                                                ctx.refreshAlerts()
                                                val targetPid = command.destinationProjectId ?: task.project_id
                                                if (!targetPid.isNullOrBlank()) {
                                                    val updatedProj = AdaptiveMemory.learnProjectKeywords(prefs[AdaptiveMemory.KEY_PROJECTS], task.title, targetPid)
                                                    if (updatedProj != prefs[AdaptiveMemory.KEY_PROJECTS].orEmpty()) {
                                                        dao.storeSettings(listOf(Setting(AdaptiveMemory.KEY_PROJECTS, updatedProj)))
                                                    }
                                                }
                                            }.onSuccess { close() }
                                                .onFailure { busy = false; failure = tr("This task changed or the edit is invalid.", "کار تغییر کرده یا این تغییر قابل ثبت نیست.") }
                                        }
                                    }
                                },enabled = !busy,modifier = Modifier.testTag("confirmCommand")) {
                                    Text(when(command.intent) {
                                        "delete_task" -> if (deleting == task) tr("Confirm trash", "تأیید حذف") else tr("Trash…", "حذف…")
                                        "restore_task" -> tr("Restore", "بازیابی")
                                        "purge_task" -> if (deleting == task) tr("Delete forever", "حذف همیشگی") else tr("Purge…", "حذف دائم…")
                                        "update_priority" -> tr("Set priority", "تغییر اولویت")
                                        "complete_task" -> tr("Complete", "تکمیل")
                                        "reopen_task" -> tr("Reopen", "باز کردن")
                                        "copy_task" -> tr("Copy", "کپی")
                                        "update_task" -> if (command.date != null && command.newTitle == null && command.destinationProject == null && command.destinationSection == null && !command.clearProject && command.newDescription == null && command.priority == null && !command.clearDate && !command.clearTime && command.newStatus == null && command.newRepeat == null && !command.clearRepeat && command.addTags.isEmpty() && command.addSubtasks.isEmpty() && command.snoozeMinutes == null) tr("Reschedule", "تغییر موعد") else tr("Apply edit", "اعمال ویرایش")
                                        else -> tr("Apply", "اعمال")
                                    })
                                }
                            })
                        }
                    }
                }
            }
            if (preview == null && !speech.listening) {
                Text(tr("Checking text…", "در حال بررسی متن…"),Modifier.testTag("checkingText"))
            } else if (command == null && rows.isEmpty() && !speech.listening) {
                Text(if (initial != null) tr("Section: ${sections.find { it.id == initial }?.name.orEmpty()}", "سکشن: ${sections.find { it.id == initial }?.name.orEmpty()}") else tr("Persian voice example: پروژه کاری فردا گزارش بفرستم و با علی تماس بگیرم", "مثلاً: پروژه کاری فردا گزارش بفرستم و با علی تماس بگیرم"),color = colors.onSurfaceVariant,style = MaterialTheme.typography.bodyMedium)
                if (current != null) Text("# " + projects.find { it.id == current }?.displayName.orEmpty(),color = colors.primary)
            }
            if (rows.isNotEmpty()) {
                HorizontalDivider(color = colors.outlineVariant)
                val destinations = rows.mapNotNull { it.second.project ?: it.second.newProject }.distinct().size
                val summary = if (destinations > 1) tr("${rows.size} tasks across $destinations projects", "${rows.size} کار در $destinations پروژه") else tr("Tasks: ${rows.size}", "${rows.size} کار")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("$summary • Tap to edit", "$summary • برای ویرایش لمس کنید").faDigits(),Modifier.weight(1f).padding(top = 10.dp),style = MaterialTheme.typography.bodySmall,color = colors.onSurfaceVariant)
                    if (!speech.listening && !busy) {
                        val combined = if (rows.size == 2) rows[0].second.joinWith(rows[1].second) else null
                        if (combined != null) TextButton({
                            beforeJoin = changes
                            changes = changes + (rows[0].first to combined) + (rows[1].first to null)
                            manualEdit = true
                        },Modifier.testTag("joinSuggestions")) { Text(tr("Merge into one", "یک کار است")) }
                        else if (beforeJoin != null) TextButton({
                            changes = beforeJoin.orEmpty(); beforeJoin = null
                        },Modifier.testTag("undoJoin")) { Text(tr("Split", "جدا کردن")) }
                    }
                }
                val repeated = remember(rows,openKeys) {
                    val batch = DuplicateIndex(emptyList())
                    rows.filter { (_,row) ->
                        val destination = row.project ?: row.newProject?.let(Persian::key)
                        val day = row.date?.toString()
                        !batch.addIfDistinct(destination,day,row.title) || openKeys.value.contains(destination,day,row.title)
                    }.map { it.first }.toSet()
                }
                LazyColumn(Modifier.weight(1f,fill = false)) {
                    itemsIndexed(rows,key = { _,pair -> pair.first }) { _,(i,row) ->
                        val p = projects.find { it.id == row.project }
                        Row(Modifier.fillMaxWidth().clickable(enabled = !speech.listening && !busy) { editing = i }.padding(vertical = 10.dp),verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(row.title,fontWeight = FontWeight.Medium,maxLines = if (rows.size == 1) Int.MAX_VALUE else 3,overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(p?.let { "# ${it.displayName}" } ?: row.newProject?.let { tr("New project: $it", "پروژهٔ جدید: $it") } ?: tr("Inbox", "ورودی"),sections.find { it.id == row.section }?.let { "/ ${it.name}" },row.date?.let { shortDate(it,today) },
                                    row.time?.toString()?.faDigits()?.takeIf { row.ambiguousHour == null },priorities[row.priority]?.takeIf { row.priority != "none" },
                                    if (row.defaultedTime) tr("Suggested time", "ساعت پیشنهادی") else null,row.reminderPreview(zone),row.repeat?.let { Recurrence.describe(it) },row.tags.joinToString(" ") { "@$it" }.ifEmpty { null },
                                    row.subtasks.takeIf { it.isNotEmpty() }?.let { subs -> tr("${subs.size} subtask(s)", "${subs.size} زیرکار").faDigits() },
                                    row.projectHint?.let { localizedWarnings(it) }).joinToString("  ·  "),
                                    style = MaterialTheme.typography.bodyMedium,color = colors.primary)
                                if (row.subtasks.isNotEmpty()) {
                                    Text(row.subtasks.joinToString("  •  "), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (row.hasPastAlert(zone)) Text(tr("A reminder time has passed. Change it to receive an alert.", "زمان یکی از هشدارها گذشته است؛ برای دریافت آن، زمان را تغییر دهید."),color = colors.error,style = MaterialTheme.typography.bodySmall)
                                if (row.note.isNotEmpty()) Text(localizedWarnings(row.note),color = colors.error,style = MaterialTheme.typography.bodySmall)
                                if (row.ambiguousHour != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (h in listOf(row.ambiguousHour%12,row.ambiguousHour%12+12)) {
                                        val t = LocalTime.of(h,row.time?.minute ?: 0)
                                        OutlinedButton({ changes = changes + (i to row.copy(time = t,ambiguousHour = null,defaultedTime = false)) }) { Text(t.toString().faDigits()) }
                                    }
                                }
                                if (i in repeated) {
                                    Text(tr("A similar task exists. Saving will create another copy.", "کار مشابهی دارید؛ ثبت، نسخهٔ دیگری می‌سازد."),color = colors.error,style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            IconButton({ beforeJoin = null; changes = changes + (i to null) },enabled = !speech.listening && !busy) { Icon(Icons.Rounded.Close,tr("Remove suggestion", "حذف پیشنهاد"),tint = colors.onSurfaceVariant) }
                        }
                        HorizontalDivider(color = colors.outlineVariant)
                    }
                }
            }
            if (rows.any { it.second.needsReview }) Text(tr("Tap marked cards to review their time or destination.", "برای بررسی زمان یا مقصد، کارت‌های علامت‌دار را لمس کنید."),color = colors.error)
            if (rows.size > 30) Text(tr("Enter up to 30 tasks at once.", "حداکثر ۳۰ کار را یکجا وارد کنید."),color = colors.error)
            if (!speech.listening && rows.any { it.second.reminder != null }) {
                Column(Modifier.heightIn(max = 105.dp).verticalScroll(rememberScrollState())) { ReminderAccess() }
            }
            if (failure.isNotEmpty()) Text(failure,color = colors.error)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FilledTonalIconButton(onClick = { if (speech.listening) speech.finish() else speech.start() },enabled = !busy,modifier = Modifier.size(52.dp)) {
                    Icon(if (speech.listening) Icons.Rounded.Stop else Icons.Rounded.Mic,if (speech.listening) tr("Finish dictation", "پایان گفتار") else tr("Persian voice", "گفتار فارسی"))
                }
                if (command != null && !speech.listening) TextButton(close,enabled = !busy) { Text(tr("Close", "بستن")) }
                else Button(onClick = {
                    if (busy) return@Button
                    if (speech.listening) { speech.finish(); return@Button }
                    submit()
                },enabled = !busy && (speech.listening || ready),modifier = Modifier.weight(1f).height(50.dp).testTag("confirmQuick"),shape = RoundedCornerShape(15.dp)) {
                    Text(when { busy -> tr("Saving…", "در حال ثبت…"); speech.listening -> tr("Finish dictation", "پایان گفتار"); rows.size > 1 -> tr("Add ${rows.size} tasks", "ثبت ${rows.size} کار").faDigits(); else -> tr("Add task", "ثبت کار") },fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    rows.firstOrNull { it.first == editing }?.let { (index,value) ->
        SuggestionEditor(value,projects,sections,today,zone,schedulePrefs,{ editing = -1 }) { beforeJoin = null; changes = changes + (index to it); editing = -1 }
    }
}

@Composable
private fun SuggestionEditor(value: Suggestion,projects: List<Project>,sections: List<Section>,today: LocalDate,zone: ZoneId,prefs: Map<String,String>,close: () -> Unit,save: (Suggestion) -> Unit) {
    var row by remember { mutableStateOf(value) }
    var labels by remember { mutableStateOf(row.tags.joinToString(tr(", ", "، "))) }
    var stepsText by remember { mutableStateOf(row.subtasks.joinToString("\n")) }
    var date by remember { mutableStateOf(row.date?.let { SolarDate.from(it).numeric().faDigits() }.orEmpty()) }
    var hour by remember { mutableStateOf(row.time?.toString()?.faDigits().orEmpty()) }
    val initialHour = remember { hour }
    var reminderChosen by remember { mutableStateOf(false) }
    val day = SolarDate.parse(date)
    LaunchedEffect(hour) {
        if (hour.isBlank()) {
            row = row.copy(reminder = null,extraReminders = emptyList())
        } else if (hour != initialHour && row.reminder == null && !reminderChosen) {
            val defaults = DayParts.offsets(prefs,emptyList())
            row = row.copy(reminder = defaults.firstOrNull(),extraReminders = defaults.drop(1))
        }
    }
    val time = runCatching { LocalTime.parse(Persian.normalize(hour)) }.getOrNull()
    val valid = row.title.isNotBlank() && row.newProject?.isBlank() != true && (row.repeat == null || day != null) && (date.isBlank() || day != null) && (hour.isBlank() || (time != null && day != null)) && (row.reminder == null || time != null)
    AlertDialog(onDismissRequest = close, title = { ExcludeWindowScrollCapture(); Text(tr("Edit task", "ویرایش کار")) },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Field(tr("Title", "عنوان"),row.title) { row = row.copy(title = it) }
            if (row.newProject != null) Field(tr("New project name", "نام پروژهٔ جدید"),row.newProject.orEmpty()) { row = row.copy(newProject = it.take(80)) }
            val choices = mapOf("" to tr("Inbox", "ورودی")) + projects.associate { it.id to it.displayName } + if (row.newProject != null) mapOf("new" to tr("Create project", "ساخت پروژه")) else emptyMap()
            Choice(tr("Project", "پروژه"),if (row.newProject != null) "new" else row.project.orEmpty(),choices) {
                if (it != "new") row = row.copy(project = it.ifEmpty { null },section = null,newProject = null)
            }
            SectionChoice(sections,row.project,row.section) { row = row.copy(section = it) }
            if (row.detail.isNotBlank()) Text(tr("Original: ${row.detail}", "عبارت اولیه: ${row.detail}"),style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(today,today.plusDays(1),null).forEach { d -> TextButton({ if (d == null) { hour = ""; row = row.copy(reminder = null,extraReminders = emptyList()) }; date = d?.let { SolarDate.from(it).numeric().faDigits() }.orEmpty() }) { Text(d?.let { shortDate(it,today) } ?: tr("No date", "بدون تاریخ")) } }
            }
            Field(tr("Solar Hijri date", "تاریخ شمسی"),date) { date = it }
            Field(tr("24-hour time, e.g. 18:30", "ساعت ۲۴ ساعته، مثلاً ۱۸:۳۰"),hour) { hour = it }
            Choice(tr("Priority", "اولویت"),row.priority,priorities) { row = row.copy(priority = it) }
            Field(tr("Tags, separated by commas", "برچسب‌ها با ویرگول"),labels) { labels = it }
            Field(tr("Subtasks (one per line)", "زیرکارها (هر مورد در یک خط)"),stepsText, single = false) { stepsText = it }
            val repeats = linkedMapOf("" to tr("None", "ندارد"), "FREQ=DAILY" to tr("Every day", "هر روز"))
            day?.let {
                val solar = SolarDate.from(it)
                repeats["FREQ=WEEKLY;BYDAY=${Recurrence.weekday(it)}"] = tr("Every week", "هر هفته")
                repeats["FREQ=MONTHLY;BYMONTHDAY=${solar.day};X-CAL=SOLAR"] = tr("Every Solar month (day ${solar.day})", "هر ماه شمسی (روز ${solar.day})").faDigits()
                repeats["FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR"] = tr("Last day of every Solar month", "آخر هر ماه شمسی")
                repeats["FREQ=YEARLY;X-CAL=SOLAR"] = tr("Every Solar year", "هر سال شمسی")
            }
            repeats["FREQ=YEARLY"] = tr("Every year (Gregorian)", "هر سال (میلادی)")
            row.repeat?.let { repeats.putIfAbsent(it, Recurrence.describe(it)) }
            Choice(tr("Repeat", "تکرار"),row.repeat.orEmpty(),repeats) { row = row.copy(repeat = it.ifEmpty { null }) }
            val options = linkedMapOf("" to tr("None", "ندارد"),"0" to tr("At due time", "سر موعد"),"-10" to tr("10 minutes before", "۱۰ دقیقه قبل"),"-30" to tr("30 minutes before", "نیم ساعت قبل"),"-60" to tr("1 hour before", "یک ساعت قبل"))
            row.reminder?.let { options.putIfAbsent(it.toString(),tr("${-it} min before", "${-it} دقیقه قبل").faDigits()) }
            if (row.extraReminders.isNotEmpty()) options["multiple"] = row.offsets.joinToString(tr(" and ", " و ")) {
                if (it == 0) tr("At due time", "سر موعد") else tr("${-it} min before", "${-it} دقیقه قبل").faDigits()
            }
            Choice(tr("Reminder", "یادآور"),if (row.extraReminders.isNotEmpty()) "multiple" else row.reminder?.toString().orEmpty(),options) {
                reminderChosen = true
                if (it != "multiple") row = row.copy(reminder = it.toIntOrNull(),extraReminders = emptyList())
            }
            if (!valid) Text(tr("Check the title and date. Reminders require a date and time.", "عنوان و تاریخ را بررسی کنید. یادآور به تاریخ و ساعت نیاز دارد."))
        }
    },confirmButton = { Button({ save(row.copy(tags = labels.split('،',',').map { it.trim().removePrefix("@") }.filter { it.isNotBlank() }, subtasks = stepsText.lines().map { it.trim() }.filter { it.isNotBlank() }.distinct(), date = day,time = time,defaultedTime = false,repeat = row.repeatFor(day),ambiguousHour = null,note = "",projectHint = null,needsReview = false)) }, enabled = valid) { Text(tr("Confirm", "تأیید")) } },
    dismissButton = { TextButton(close) { Text(tr("Cancel", "لغو")) } })
}

@Composable
internal fun Alternatives(phrases: List<SpeechPhrase>, showAll: Boolean = false, choose: (Int,String) -> Unit) {
    val positions = phrases.indices.filter { showAll || phrases[it].needsReview }
    if (positions.isEmpty()) return
    var current by remember(positions) { mutableIntStateOf(0) }
    val index = positions[current]
    val item = phrases[index]
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        TextButton({ current = (current+1) % positions.size },enabled=positions.size > 1) {
            Text(tr("Review", "مرور") + " ${(current+1).toString().faDigits()}/${positions.size.toString().faDigits()}")
        }
        key(index,item) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                var editing by remember { mutableStateOf(false) }
                val marked = remember(item) { buildAnnotatedString {
                    append(item.text)
                    for (range in item.markedRanges()) addStyle(SpanStyle(fontWeight=FontWeight.Bold,
                        textDecoration=TextDecoration.Underline),range.first,range.last+1)
                } }
                FilterChip(selected=true,onClick={ editing = true },modifier=Modifier.testTag("editSpeech"),
                    leadingIcon={ Icon(Icons.Rounded.Edit,tr("Edit phrase", "ویرایش عبارت")) },label={ Text(marked) })
                if (editing) {
                    var draft by remember { mutableStateOf(item.text) }
                    AlertDialog(onDismissRequest={ editing=false },title={ ExcludeWindowScrollCapture(); Text(tr("Edit phrase", "ویرایش عبارت")) },text={
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            EditorOutline(draft,{ if (it.length <= maxOf(2000,item.text.length)) draft=it.replace('\n',' ').replace('\r',' ') },
                                modifier=Modifier.fillMaxWidth().testTag("speechCorrection"),limit=maxOf(2000,item.text.length),onePhrase=true,minLines=2,maxLines=6)
                            val choices = remember(item) { item.wordChoices() }
                            if (draft == item.text && choices.isNotEmpty()) {
                                Text(tr("Replace just one word", "فقط همین واژه را عوض کنید"),style=MaterialTheme.typography.labelLarge)
                                for ((range,options) in choices) {
                                    Row(Modifier.horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,
                                        horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                        Text(item.text.substring(range)+" :")
                                        for (choice in options) AssistChip(onClick={ draft=item.text.replaceRange(range,choice) },
                                            label={ Text(choice) })
                                    }
                                }
                            }
                        }
                    },confirmButton={
                        TextButton({ editing=false; choose(index,draft.trim()) },enabled=draft.isNotBlank() && draft.trim()!=item.text,
                            modifier=Modifier.testTag("applySpeech")) { Text(tr("Apply", "اعمال")) }
                    },dismissButton={ TextButton({ editing=false }) { Text(tr("Cancel", "انصراف")) } })
                }
                for (phrase in item.others) AssistChip(onClick={ choose(index,phrase) },label={ Text(phrase) })
            }
        }
    }
}

@Composable
private fun CaptureTitle(speech: Dictation, fromVoice: Boolean, modifier: Modifier = Modifier) {
    val cloudActive = speech.activeEngine == "online_cloud"
    Text(
        when {
            speech.preparing && cloudActive -> tr("Connecting online speech…", "اتصال به گفتار آنلاین…")
            speech.preparing -> tr("Preparing offline speech…", "آماده‌سازی گفتار آفلاین…")
            speech.listening && cloudActive -> tr("Listening (Online)…  ${speech.elapsed} s", "گوش می‌دهم (آنلاین)…  ${speech.elapsed} ثانیه").faDigits()
            speech.listening -> tr("Listening (Offline)…  ${speech.elapsed} s", "گوش می‌دهم (آفلاین)…  ${speech.elapsed} ثانیه").faDigits()
            fromVoice -> tr("Voice capture", "ثبت با صدا")
            else -> tr("Quick add", "افزودن سریع")
        },
        modifier,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp
    )
}

@Composable
private fun VoiceWaveform(level: () -> Float, color: Color) {
    Canvas(Modifier.fillMaxWidth().height(38.dp)) {
        val current = level()
        val count = 34
        val barWidth = 3.dp.toPx()
        val gap = 4.dp.toPx()
        val step = barWidth + gap
        val startX = (size.width - count * step + gap) / 2f
        val radius = barWidth / 2f
        for (i in 0 until count) {
            val h = (4 + (i * 17 % 13 + 2) * (0.45f + current * 1.8f)).dp.toPx().coerceAtMost(size.height)
            val top = (size.height - h) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(startX + i * step, top),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}
