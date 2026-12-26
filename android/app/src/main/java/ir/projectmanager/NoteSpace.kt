package ir.projectmanager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal fun noteTime(stamp: Long,zone: ZoneId): String {
    val date = Instant.ofEpochMilli(stamp).atZone(zone)
    return shortDate(date.toLocalDate(),LocalDate.now(zone)) + tr(", ", "، ") + date.format(DateTimeFormatter.ofPattern("HH:mm")).faDigits()
}

@Composable
fun NoteSpace(
    db: Store,
    prefs: Map<String,String>,
    zone: ZoneId,
    link: String?,
    onlineEnabled: Boolean = false,
    onToggleOnline: () -> Unit = {},
    onEditingChange: (Boolean) -> Unit = {},
    consumed: () -> Unit,
) {
    val dao = db.notes()
    val books by remember(dao) { dao.books() }.collectAsState(emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var searchTerm by remember { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (query.isNotBlank()) delay(200)
        searchTerm = query
    }
    val rows by remember(dao,searchTerm) { dao.list(searchTerm) }.collectAsState(emptyList())
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var reminders by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var startMic by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf<Notebook?>(null) }
    var settings by remember { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val current = books.find { it.id == selected }
    val bookNames = remember(books) { books.associate { it.id to it.name } }
    val visible = rows.filter { (current == null || it.book == selected) && (!reminders || it.remind != null) }
        .let { if (reminders) it.sortedBy { row -> row.remind } else it }
    LaunchedEffect(link,editing) {
        if (link != null && editing == null) { editing = link; startMic = false; consumed() }
    }
    LaunchedEffect(editing != null) { onEditingChange(editing != null) }
    DisposableEffect(Unit) { onDispose { onEditingChange(false) } }
    var creating by remember { mutableStateOf(false) }
    fun create(voice: Boolean) {
        if (creating || editing != null) return
        creating = true
        val note = Note(book = current?.id)
        scope.launch {
            try { dao.save(note); startMic = voice; editing = note.id }
            finally { creating = false }
        }
    }
    val notesList = rememberLazyListState()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .skipMeasureWhen(editing != null)
                .then(if (editing != null) Modifier.focusProperties { canFocus = false } else Modifier)
        ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.padding(start = 20.dp,end = 6.dp,top = 12.dp),verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Notes", "یادداشت"),Modifier.weight(1f),fontSize = 28.sp,fontWeight = FontWeight.Bold)
                OnlineSwitchPill(
                    enabled = onlineEnabled,
                    onToggle = onToggleOnline,
                    modifier = Modifier.padding(end = 4.dp),
                )
                IconButton({ search = !search; query = "" }) { Icon(Icons.Rounded.Search,tr("Search notes", "جست‌وجوی یادداشت")) }
                IconButton({ reminders = !reminders }) { Icon(if (reminders) Icons.Rounded.NotificationsActive else Icons.Rounded.NotificationsNone,tr("Note reminders", "یادآورهای یادداشت"),tint = if (reminders) colors.primary else colors.onSurface) }
                IconButton({ settings = true }) { Icon(Icons.Rounded.Tune,tr("Note settings", "تنظیمات یادداشت")) }
            }
            if (search) EditorOutline(query,{ query = it },Modifier.fillMaxWidth().padding(horizontal = 18.dp),singleLine = true,placeholder = { Text(tr("Search titles and text", "جست‌وجو در عنوان و متن")) })
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp,vertical = 8.dp),horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(current == null,{ selected = null },label = { Text(tr("All", "همه")) }) }
                item { AssistChip({ folder = Notebook(name = "") },label = { Text(tr("New project", "پروژهٔ جدید")) },leadingIcon = { Icon(Icons.Rounded.Add,null) },modifier = Modifier.testTag("newBook")) }
                items(books,key = { it.id }) { book -> FilterChip(selected == book.id,{ selected = book.id },label = { Text(book.name) }) }
            }
            Row(Modifier.padding(horizontal = 18.dp).heightIn(min = 44.dp),verticalAlignment = Alignment.CenterVertically) {
                Text(if (reminders) tr("Reminders", "یادآورها") else current?.name ?: tr("All notes", "همهٔ یادداشت‌ها"),Modifier.weight(1f),fontWeight = FontWeight.Bold,maxLines = 1,overflow = TextOverflow.Ellipsis)
                Text(visible.size.toString().faDigits(),color = colors.onSurfaceVariant)
                if (current != null) IconButton({ folder = current }) { Icon(Icons.Rounded.MoreHoriz,tr("Manage note project", "مدیریت پروژهٔ یادداشت")) }
            }
            if (visible.isEmpty()) Column(Modifier.fillMaxWidth().padding(top = 50.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(shape = CircleShape,color = colors.primaryContainer) { Icon(Icons.Rounded.EditNote,null,Modifier.padding(22.dp).size(48.dp),tint = colors.primary) }
                Text(if (reminders) tr("No reminders in this list", "یادآوری در این فهرست نیست") else if (query.isNotEmpty()) tr("No matches", "چیزی پیدا نشد") else tr("Type or dictate a note", "بنویسید یا بلند بگویید"),Modifier.padding(top = 18.dp),fontWeight = FontWeight.Bold,fontSize = 19.sp)
                if (query.isEmpty() && !reminders) Text(tr("Long dictation with autosave", "دیکتهٔ بلند با ذخیرهٔ خودکار"),color = colors.onSurfaceVariant)
            }
            LazyColumn(state = notesList,contentPadding = PaddingValues(start = 16.dp,end = 16.dp,bottom = 106.dp),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(visible,key = { it.id }) { row ->
                    Surface(onClick = { startMic = false; editing = row.id },shape = RoundedCornerShape(16.dp),border = BorderStroke(1.dp,colors.outlineVariant),color = colors.surface) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (row.pinned) Icon(Icons.Rounded.PushPin,tr("Pinned", "سنجاق‌شده"),Modifier.size(18.dp),tint = colors.primary)
                                Text(row.label(),Modifier.weight(1f),maxLines = 1,overflow = TextOverflow.Ellipsis,fontWeight = FontWeight.Bold,fontSize = 17.sp)
                            }
                            if (row.body.isNotBlank() && row.body != row.label()) Text(row.body,Modifier.padding(top = 6.dp),maxLines = 3,overflow = TextOverflow.Ellipsis,color = colors.onSurfaceVariant)
                            Text(listOfNotNull(bookNames[row.book],row.remind?.let { tr("Reminder: ${noteTime(it,zone)}", "یادآور: ${noteTime(it,zone)}") } ?: noteTime(row.updated_at,zone)).joinToString("   ·   "),Modifier.padding(top = 10.dp),style = MaterialTheme.typography.bodySmall,color = if (row.remind != null) colors.primary else colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Row(Modifier.align(Alignment.BottomEnd).padding(18.dp),horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FloatingActionButton({ create(true) },shape = CircleShape,containerColor = colors.primaryContainer,contentColor = colors.primary) { Icon(Icons.Rounded.GraphicEq,tr("Dictate a note", "دیکتهٔ یادداشت")) }
            FloatingActionButton({ create(false) },Modifier.testTag("newNote"),shape = CircleShape,containerColor = colors.primary,contentColor = colors.onPrimary) { Icon(Icons.Rounded.Add,tr("New note", "یادداشت جدید")) }
        }
        }
    }
    folder?.let { book ->
        var name by remember { mutableStateOf(book.name) }
        var confirm by remember { mutableStateOf(false) }
        val valid = Persian.key(name).isNotBlank() && books.none { it.id != book.id && Persian.key(name) == Persian.key(it.name) }
        AlertDialog(onDismissRequest = { folder = null },title = { ExcludeWindowScrollCapture(); Text(tr("Note project", "پروژهٔ یادداشت")) },text = {
            Column {
                Field(tr("Project name", "نام پروژه"),name) { name = it.take(70) }
                if (book.name.isNotBlank()) TextButton({
                    if (!confirm) confirm = true else scope.launch { dao.removeBook(book.id); selected = null; folder = null }
                }) { Text(if (confirm) tr("Confirm deletion and keep notes", "تأیید حذف پروژه و حفظ یادداشت‌ها") else tr("Delete project", "حذف پروژه")) }
            }
        },confirmButton = { Button({ scope.launch {
            dao.saveBook(book.copy(name = name.trim(),updated_at = System.currentTimeMillis())); selected = book.id; folder = null
        } },enabled = valid) { Text(tr("Save", "ذخیره")) } },dismissButton = { TextButton({ folder = null }) { Text(tr("Cancel", "انصراف")) } })
    }
    if (settings) NoteOptions(db.records(),prefs) { settings = false }
    editing?.let { id -> key(id) {
        val note by produceState<Note?>(null,id) { value = dao.get(id); if (value == null) editing = null }
        note?.let { NoteEditor(it,books,dao,prefs,zone,startMic) { next -> editing = next; startMic = false } }
    } }
}

@Composable
private fun NoteEditor(original: Note,books: List<Notebook>,dao: Notes,prefs: Map<String,String>,zone: ZoneId,startMic: Boolean,close: (String?) -> Unit) {
    var row by remember { mutableStateOf(original) }
    var alarm by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var conflict by remember { mutableStateOf(false) }
    var last by remember { mutableStateOf(original) }
    val lock = remember { kotlinx.coroutines.sync.Mutex() }
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    suspend fun persist(exit: Boolean = false,remove: Boolean = false) {
        lock.lock()
        try {
            if (!exit && (busy || row == last)) return
            if (remove || (exit && row.body.isBlank() && row.title.isBlank() && row.remind == null)) {
                dao.removeDraft(last)
                if (last.remind != null) (ctx.applicationContext as? ProjectManagerApp)?.requestAlertRefresh()
            } else if (row != last) {
                val snapshot = row
                val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { dao.saveDraft(last,snapshot) }
                if (saved.remind != last.remind || saved.remind != null) {
                    (ctx.applicationContext as? ProjectManagerApp)?.requestAlertRefresh()
                }
                last = saved
                row = row.copy(
                    book = if (row.book == snapshot.book) saved.book else row.book,
                    pinned = if (row.pinned == snapshot.pinned) saved.pinned else row.pinned,
                    remind = if (row.remind == snapshot.remind) saved.remind else row.remind,
                    updated_at = saved.updated_at
                )
            }
            if (exit) close(null)
        } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
        catch (_: StaleNote) { delete = false; conflict = true; busy = false }
        catch (e: Exception) { error = tr("Could not save. Try again.", "ذخیره نشد؛ دوباره تلاش کنید."); busy = false }
        finally { lock.unlock() }
    }
    fun leave(remove: Boolean = false) {
        if (busy) return
        busy = true
        scope.launch { persist(true,remove) }
    }
    var sessionStart by remember { mutableIntStateOf(row.body.length) }
    var reviewable by remember { mutableStateOf(false) }
    var learn by remember { mutableStateOf<Pair<String,String>?>(null) }
    var allPhrases by remember { mutableStateOf(false) }
    var smartPreview by remember { mutableStateOf(false) }
    var undoSmart by remember { mutableStateOf<String?>(null) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val onlineNotes = remember(prefs["online.assist"]) { CloudVault.activeForNotes(ctx, prefs) }
    val onlineConfig = remember(onlineNotes) {
        if (onlineNotes) CloudVault.load(ctx).takeIf { it.isValid() } else null
    }
    var onlineNoteAnalyzing by remember { mutableStateOf(false) }
    var onlineNoteJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var onlineNoteActiveMode by remember { mutableStateOf("") }
    var onlineNoteActiveSessionOnly by remember { mutableStateOf(false) }
    var onlineNoteNotice by remember { mutableStateOf("") }
    var onlineOutcome by remember { mutableStateOf<OnlineNoteOutcome?>(null) }
    var onlineOutcomeIsCloud by remember { mutableStateOf(false) }
    var onlineTargetSession by remember { mutableStateOf(false) }
    var onlineReviewOpen by remember { mutableStateOf(false) }
    var undoOnlineBody by remember { mutableStateOf<String?>(null) }
    var undoOnlineTitle by remember { mutableStateOf<String?>(null) }
    var wasNoteListening by remember { mutableStateOf(false) }
    fun setBody(text: String) {
        row = row.copy(body=text)
        scope.launch { persist() }
    }
    fun rendered(base: String, words: String) = NoteText.render(base,words,sessionStart,prefs)
    val noteWordHints = remember(books, row.title) {
        (books.map { it.name } + row.title.split(Regex("\\s+")))
            .map { it.trim() }
            .filter { it.length >= 2 }
            .toSet()
    }
    val speech = rememberDictation(
        true,
        notes = true,
        noteDictionary = prefs["note.words"].orEmpty(),
        dictionary = prefs["speech.dictionary"].orEmpty(),
        enhanced = prefs["speech.enhanced"] == "true",
        recordAudio = onlineNotes && (onlineConfig?.sendAudio == true),
        onlineAssist = onlineNotes,
        adaptiveWords = prefs[AdaptiveMemory.KEY_WORDS].orEmpty(),
        wordHints = noteWordHints,
        maxSeconds = (prefs["note.minutes"]?.toIntOrNull() ?: 60) * 60
    ) { words ->
        val text = rendered(row.body,words)
        if (text.length <= NoteText.LIMIT) {
            reviewable = true
            row = row.copy(body = text)
        } else if (!busy) {
            // Keep the whole final phrase together, without splitting Unicode or overwriting the original.
            busy = true
            scope.launch {
                lock.lock()
                try {
                    val next = dao.continueDraft(last,row,rendered("",words))
                    android.widget.Toast.makeText(ctx,tr("Dictation continued in a new note", "ادامهٔ دیکته در یادداشت تازه ذخیره شد"),android.widget.Toast.LENGTH_LONG).show()
                    close(next.id)
                } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (_: Exception) { error = tr("Could not save the continuation. Last segment: $words", "ذخیرهٔ ادامه ممکن نشد. قطعهٔ پایانی: $words"); busy = false }
                finally { lock.unlock() }
            }
        }
    }
    fun triggerOfflineNote(mode: String, sessionOnly: Boolean) {
        val targetText = if (sessionOnly) row.body.drop(sessionStart) else row.body
        if (targetText.isBlank() || onlineNoteAnalyzing) return
        onlineNoteAnalyzing = true
        onlineNoteNotice = ""
        scope.launch {
            runCatching {
                val records = ctx.db().records()
                val projects = records.projects().first()
                val aliases = records.vocabulary().first()
                val sections = records.sections().first()
                val prefixText = if (sessionOnly) row.body.take(sessionStart).takeLast(3500) else ""
                val notebookName = books.find { it.id == row.book }?.name.orEmpty()
                val schedulePrefs = prefs.filterKeys { it.startsWith("clock.") || it in setOf("automatic", "undated", "alsoDue") }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val analysis = NoteIntelligence.analyze(
                        rawBody = targetText,
                        title = row.title,
                        notebookName = notebookName,
                        today = LocalDate.now(zone),
                        projects = projects,
                        aliases = aliases,
                        sections = sections,
                        prefs = prefs + schedulePrefs,
                        prefix = prefixText,
                    )
                    OnlineNoteOutcome(
                        correctedTranscript = analysis.correctedTranscript,
                        suggestedTitle = analysis.suggestedTitle,
                        formattedBody = analysis.formattedBody,
                        summary = if (mode == "summarize" || (mode != "extract_tasks" && analysis.formattedBody.length >= 160)) analysis.summary else null,
                        extractedTasks = if (mode == "extract_tasks" || mode == "smart_format") analysis.extractedTasks else emptyList(),
                        usedAudioStt = false,
                    )
                }
            }.onSuccess { outcome ->
                focusManager.clearFocus()
                onlineNoteAnalyzing = false
                onlineOutcome = outcome
                onlineOutcomeIsCloud = false
                onlineTargetSession = sessionOnly
                onlineReviewOpen = true
            }.onFailure {
                onlineNoteAnalyzing = false
                error = tr("Could not analyze note.", "تحلیل یادداشت انجام نشد.")
            }
        }
    }
    fun triggerOnlineNote(mode: String, wav: ByteArray?, sessionOnly: Boolean, wavChunks: List<ByteArray> = listOfNotNull(wav)) {
        if (!onlineNotes) {
            triggerOfflineNote(mode, sessionOnly)
            return
        }
        val targetText = if (sessionOnly) row.body.drop(sessionStart) else row.body
        if (targetText.isBlank() || onlineNoteAnalyzing) return
        if (!CloudVault.hasNetwork(ctx)) {
            onlineNoteNotice = tr("Offline — using local smart analysis", "بدون اینترنت — تحلیل هوشمند آفلاین انجام شد")
            triggerOfflineNote(mode, sessionOnly)
            return
        }
        onlineNoteAnalyzing = true
        onlineNoteActiveMode = mode
        onlineNoteActiveSessionOnly = sessionOnly
        onlineNoteNotice = ""
        val cloudAlts = speech.cloudAlternatives.distinct().take(8)
        val wordsPref = prefs[AdaptiveMemory.KEY_WORDS].orEmpty()
        onlineNoteJob = scope.launch {
            runCatching {
                val records = ctx.db().records()
                val projects = records.projects().first()
                val aliases = records.vocabulary().first()
                val sections = records.sections().first()
                val dictLines = (prefs["speech.dictionary"].orEmpty() + "\n" + prefs["note.words"].orEmpty())
                    .lines().mapNotNull { line ->
                        val parts = line.split('=', limit = 2)
                        if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) parts[0].trim() to parts[1].trim() else null
                    }.toMap()
                val activeProjectIds = projects.filterNot { it.is_archived }.map { it.id }.toSet()
                val adaptiveProjects = AdaptiveMemory.projectKeywords(prefs, activeProjectIds)
                val req = OnlineNoteRequest(
                    now = ZonedDateTime.now(zone),
                    zone = zone,
                    mode = mode,
                    transcript = targetText,
                    offlineTranscript = targetText,
                    title = row.title,
                    notebook = books.find { it.id == row.book }?.name.orEmpty(),
                    precedingContext = if (sessionOnly) row.body.take(sessionStart).takeLast(3500) else "",
                    dictionary = dictLines,
                    projects = projects,
                    sections = sections,
                    prefs = prefs,
                    aliases = aliases,
                )
                OnlineClient().enhanceNoteAuto(
                    config = onlineConfig,
                    req = req,
                    wav = wav,
                    cloudAlternatives = cloudAlts,
                    usedCloudMic = speech.activeEngine == "online_cloud",
                    adaptiveWords = wordsPref,
                    adaptiveProjects = adaptiveProjects,
                    wavChunks = wavChunks,
                )
            }.onSuccess { outcome ->
                focusManager.clearFocus()
                onlineNoteAnalyzing = false
                onlineNoteJob = null
                onlineOutcome = outcome
                onlineOutcomeIsCloud = true
                onlineTargetSession = sessionOnly
                onlineReviewOpen = true
            }.onFailure { e ->
                onlineNoteAnalyzing = false
                onlineNoteJob = null
                if (e !is kotlinx.coroutines.CancellationException) {
                    if (mode != "dictation") {
                        onlineNoteNotice = tr("Online unavailable — analyzed offline", "ارتباط آنلاین برقرار نشد — تحلیل آفلاین انجام شد")
                        triggerOfflineNote(mode, sessionOnly)
                    } else {
                        onlineNoteNotice = tr("Online unavailable — keeping offline note", "ارتباط آنلاین برقرار نشد — متن آفلاین حفظ شد")
                    }
                }
            }
        }
    }
    LaunchedEffect(onlineNoteAnalyzing) {
        while (onlineNoteAnalyzing) {
            delay(250)
            if (onlineNoteAnalyzing && !CloudVault.hasNetwork(ctx)) {
                onlineNoteJob?.cancel()
                onlineNoteJob = null
                onlineNoteAnalyzing = false
                val activeMode = onlineNoteActiveMode
                val activeSession = onlineNoteActiveSessionOnly
                if (activeMode != "dictation" && activeMode.isNotBlank()) {
                    onlineNoteNotice = tr("Connection lost — analyzed offline", "اینترنت قطع شد — تحلیل آفلاین انجام شد")
                    triggerOfflineNote(activeMode, activeSession)
                } else {
                    onlineNoteNotice = tr("Connection lost — keeping offline note", "اینترنت قطع شد — متن آفلاین حفظ شد")
                }
                break
            }
        }
    }
    // Only the just-finished dictation can request a preview. No implicit writes.
    LaunchedEffect(speech.listening) {
        if (speech.listening) {
            wasNoteListening = true
            onlineNoteNotice = ""
            onlineReviewOpen = false
            onlineOutcome = null
            learn = null; allPhrases = false
        } else {
            val finished = wasNoteListening
            wasNoteListening = false
            if (finished) {
                if (row != last && !busy) persist()
                if (onlineNotes && onlineConfig != null && reviewable && speech.error.isBlank() && row.body.drop(sessionStart).isNotBlank()) {
                    triggerOnlineNote("dictation", speech.recordedWav, sessionOnly = true, wavChunks = speech.recordedWavChunks)
                } else if (reviewable && prefs["note.preview"] == "true" && speech.error.isBlank()) {
                    smartPreview = true
                }
            }
        }
    }
    LaunchedEffect(error,conflict) { if ((conflict || error.isNotEmpty()) && speech.listening) speech.finish() }
    LaunchedEffect(row) { if (row != last) { delay(450); persist() } }
    DisposableEffect(Unit) {
        val activity = ctx as? androidx.activity.ComponentActivity
        val observer = androidx.lifecycle.LifecycleEventObserver { _,event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE && !busy && row != last) {
                // Finish this one Room write even when rotation disposes the editor.
                scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { persist() }
                }
            }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    val export = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val text = row.title + "\n\n" + row.body
            runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(text) }
            } }.onFailure { error = tr("Could not save file.", "فایل ذخیره نشد.") }
        }
    }
    BackHandler(enabled = !alarm && !picking && !conflict && !delete && !(smartPreview && reviewable)) {
        when {
            onlineReviewOpen -> onlineReviewOpen = false
            speech.listening -> speech.finish()
            !busy -> leave()
        }
    }
    FullscreenOverlay {
        val view = LocalView.current
        DisposableEffect(view,speech.listening) {
            val old = view.keepScreenOn
            view.keepScreenOn = speech.listening
            onDispose { view.keepScreenOn = old }
        }
        val activeOutcome = onlineOutcome
        if (onlineReviewOpen && activeOutcome != null && !conflict && !busy && !speech.listening) {
            Surface(Modifier.fillMaxSize()) {
                OnlineNoteReviewPanel(
                    outcome = activeOutcome,
                    isCloudResult = onlineOutcomeIsCloud,
                    currentTitle = row.title,
                    currentBody = if (onlineTargetSession) row.body.drop(sessionStart) else row.body,
                    available = NoteText.LIMIT - (if (onlineTargetSession) row.body.take(sessionStart).length else 0),
                    onDismiss = { onlineReviewOpen = false },
                    onApplyBody = { applyTitle, prependSummary ->
                        val prefix = if (onlineTargetSession) row.body.take(sessionStart) else ""
                        val sep = if (onlineTargetSession) row.body.drop(sessionStart).takeWhile(Char::isWhitespace) else ""
                        val previousSection = if (onlineTargetSession) row.body.drop(sessionStart) else row.body
                        val summaryBlock = if (prependSummary && !activeOutcome.summary.isNullOrBlank()) {
                            tr("Summary:", "خلاصه:") + "\n" + activeOutcome.summary + "\n\n"
                        } else ""
                        val nextBody = prefix + sep + summaryBlock + activeOutcome.formattedBody.trimStart()
                        if (nextBody.length <= NoteText.LIMIT) {
                            undoOnlineBody = row.body
                            undoOnlineTitle = row.title
                            val nextTitle = if (applyTitle && !activeOutcome.suggestedTitle.isNullOrBlank()) activeOutcome.suggestedTitle else row.title
                            row = row.copy(body = nextBody, title = nextTitle)
                            onlineReviewOpen = false
                            scope.launch {
                                persist()
                                runCatching {
                                    val records = ctx.db().records()
                                    val currentWords = records.setting(AdaptiveMemory.KEY_WORDS).orEmpty()
                                    val (learnedWords, pairs) = AdaptiveMemory.learnFromAlignment(currentWords, previousSection, activeOutcome.correctedTranscript)
                                    if (pairs.isNotEmpty()) records.storeSettings(listOf(Setting(AdaptiveMemory.KEY_WORDS, learnedWords)))
                                }
                            }
                        } else {
                            error = tr("Up to 250,000 characters per note", "حداکثر ۲۵۰ هزار نویسه در هر یادداشت")
                        }
                    },
                    onAddTasks = { tasksToSave ->
                        scope.launch {
                            runCatching {
                                ctx.db().saveSuggestions(tasksToSave, zone, spoken = true, batch = newId())
                            }.onSuccess { receipt ->
                                android.widget.Toast.makeText(
                                    ctx,
                                    tr("Added ${receipt.rows.size} task(s) from note", "${receipt.rows.size} کار از یادداشت اضافه شد").faDigits(),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }.onFailure {
                                error = tr("Could not add extracted tasks.", "افزودن کارهای استخراج‌شده ممکن نشد.")
                            }
                        }
                    },
                )
            }
        } else Surface(Modifier.fillMaxSize()) {
            val inlineMenu = android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.R
            val noteMenuItems: @Composable () -> Unit = {
                if (!onlineNotes && row.body.isNotBlank()) {
                    DropdownMenuItem(
                        text = { Text(tr("Smart edit", "ویرایش هوشمند")) },
                        onClick = { menu = false; triggerOfflineNote("smart_format", sessionOnly = false) },
                    )
                    DropdownMenuItem(
                        text = { Text(tr("Summarize note", "خلاصهٔ هوشمند")) },
                        onClick = { menu = false; triggerOfflineNote("summarize", sessionOnly = false) },
                    )
                    DropdownMenuItem(
                        text = { Text(tr("Extract tasks", "استخراج کارها")) },
                        onClick = { menu = false; triggerOfflineNote("extract_tasks", sessionOnly = false) },
                    )
                }
                if (onlineOutcome != null) {
                    DropdownMenuItem(
                        text = { Text(if (onlineOutcomeIsCloud) tr("View AI result", "نمایش نتیجهٔ آنلاین") else tr("View analysis", "نمایش تحلیل")) },
                        onClick = { menu = false; focusManager.clearFocus(); onlineReviewOpen = true },
                    )
                }
                val priorMenuBody = undoOnlineBody
                if (priorMenuBody != null) {
                    DropdownMenuItem(
                        text = { Text(tr("Undo smart edit", "بازگرداندن متن قبلی")) },
                        onClick = {
                            menu = false
                            row = row.copy(body = priorMenuBody, title = undoOnlineTitle ?: row.title)
                            undoOnlineBody = null
                            undoOnlineTitle = null
                            scope.launch { persist() }
                        },
                    )
                }
                DropdownMenuItem(text = { Text(tr("Export text", "خروجی متن")) },onClick = { menu = false; export.launch("Project-Manager-${LocalDate.now(zone)}.txt") })
                DropdownMenuItem(text = { Text(tr("Delete note", "حذف یادداشت"),color = colors.error) },onClick = { menu = false; delete = true })
            }
            Box(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .safeDrawingPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp)
                    .then(if (inlineMenu && menu) Modifier.focusProperties { canFocus = false } else Modifier)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ leave() },enabled = !busy && !speech.listening,modifier = Modifier.testTag("saveNote")) { Icon(Icons.Rounded.Check,tr("Save and close", "ذخیره و بستن"),tint = colors.primary) }
                    TextButton({ picking = true },Modifier.weight(1f),enabled = !speech.listening) {
                        Text(books.find { it.id == row.book }?.name ?: tr("No project", "بدون پروژه"),maxLines = 1,overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Rounded.ExpandMore,null)
                    }
                    IconButton({ row = row.copy(pinned = !row.pinned) }) { Icon(Icons.Rounded.PushPin,tr("Pin", "سنجاق"),tint = if (row.pinned) colors.primary else colors.outline) }
                    IconButton({ alarm = true },enabled = !speech.listening) { Icon(Icons.Rounded.NotificationsNone,tr("Note reminder", "یادآور یادداشت"),tint = if (row.remind != null) colors.primary else colors.onSurface) }
                    Box {
                        IconButton({ menu = if (inlineMenu) !menu else true },enabled = !speech.listening) { Icon(Icons.Rounded.MoreHoriz,tr("Note options", "گزینه‌های یادداشت")) }
                        if (!inlineMenu) DropdownMenu(menu,{ menu = false }) { noteMenuItems() }
                    }
                }
                row.remind?.let { time -> Text(tr("Reminder • ${noteTime(time,zone)}", "یادآور • ${noteTime(time,zone)}"),Modifier.clickable(enabled = !speech.listening) { alarm = true },color = colors.primary) }
                EditorInput(row.title,{ row = row.copy(title = it.take(200)) },Modifier.fillMaxWidth().padding(vertical = 12.dp).testTag("noteTitle"),limit=200,singleLine = true,
                    textStyle = MaterialTheme.typography.titleLarge.copy(color = colors.onSurface,fontWeight = FontWeight.Bold),cursorBrush = SolidColor(colors.primary),decorationBox = { field ->
                        Box(Modifier.fillMaxWidth()) { if (row.title.isEmpty()) Text(tr("Title", "عنوان"),style = MaterialTheme.typography.titleLarge,color = colors.outline); field() }
                    })
                EditorInput(row.body,{ reviewable = false; undoSmart = null; row = row.copy(body = it) },
                    Modifier.fillMaxWidth().weight(1f).testTag("noteBody"),readOnly = speech.listening || busy,
                    limit = NoteText.LIMIT, onOverflow = { error = tr("Up to 250,000 characters per note", "حداکثر ۲۵۰ هزار نویسه در هر یادداشت") },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface,lineHeight = 32.sp,fontSize = (prefs["note.font"]?.toIntOrNull() ?: 17).sp),
                    cursorBrush = SolidColor(colors.primary),decorationBox = { field ->
                        Box(Modifier.fillMaxSize()) {
                            if (row.body.isEmpty()) Text(tr("Start typing or tap the microphone…", "شروع به نوشتن کنید یا میکروفون را بزنید…"),color = colors.onSurfaceVariant)
                            field()
                        }
                    })
                if (!busy && !speech.listening && !conflict && reviewable) {
                    val prior = undoSmart
                    if (prior == null) TextButton({ smartPreview = true },Modifier.testTag("smartNote")) {
                        Icon(Icons.Rounded.AutoFixHigh,null)
                        Text(tr("Preview smart formatting", "پیش‌نمایش ویرایش هوشمند"))
                    } else TextButton({ undoSmart = null; setBody(prior) },Modifier.testTag("undoSmartNote")) {
                        Text(tr("Undo smart formatting", "بازگرداندن متن دیکته"))
                    }
                    if (prior == null) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            TextButton({ allPhrases = !allPhrases }) {
                                Text(if (allPhrases) tr("Only uncertain phrases","فقط عبارت‌های نامطمئن") else tr("Review all phrases","مرور همهٔ عبارت‌ها"))
                            }
                            learn?.let { pair ->
                                TextButton({
                                    learn = null
                                    scope.launch {
                                        val records = ctx.db().records()
                                        val message = try {
                                            val updated = NoteCorrection.store(records.setting("note.words").orEmpty(),pair)
                                            val adaptive = AdaptiveMemory.learnPair(records.setting(AdaptiveMemory.KEY_WORDS), pair.first, pair.second)
                                            if (updated == null) tr("Dictionary is full", "واژه‌نامه پر است") else {
                                                records.storeSettings(listOf(Setting("note.words",updated), Setting(AdaptiveMemory.KEY_WORDS, adaptive)))
                                                tr("Remembered for future notes", "برای دیکته‌های بعدی یادداشت ذخیره شد")
                                            }
                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (_: Exception) { tr("Could not save.","ذخیره ممکن نشد.") }
                                        android.widget.Toast.makeText(ctx,message,android.widget.Toast.LENGTH_LONG).show()
                                    }
                                },Modifier.testTag("learnNoteWord")) {
                                    Text(tr("Remember: ${pair.first} → ${pair.second}","یاد بگیر: ${pair.first} ← ${pair.second}"))
                                }
                            }
                        }
                    }
                    if (prior == null) Alternatives(speech.phrases,showAll=allPhrases) { index,phrase ->
                        val selected = speech.phrases[index].edit(phrase)
                        val updated = speech.phrases.toMutableList().also { it[index] = selected }
                        val text = NoteText.replay(row.body.take(sessionStart),updated,prefs)
                        if (text.length <= NoteText.LIMIT) {
                            learn = NoteCorrection.difference(speech.phrases[index].text,phrase)
                            speech.phrases[index] = selected
                            setBody(text)
                        } else error = tr("Up to 250,000 characters per note", "حداکثر ۲۵۰ هزار نویسه در هر یادداشت")
                    }
                }
                NoteDictationStatus(speech)
                if (error.isNotBlank()) Text(error,color = colors.error)
                if (!speech.listening && !busy && !conflict) {
                    if (onlineNoteAnalyzing) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                if (onlineNotes) tr("Refining note with online + offline AI…", "در حال پالایش آنلاین + آفلاین یادداشت…")
                                else tr("Analyzing note offline…", "در حال تحلیل هوشمند آفلاین یادداشت…"),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.primary,
                            )
                        }
                    } else if (onlineNotes) {
                        if (onlineNoteNotice.isNotBlank()) {
                            Text(onlineNoteNotice, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                        val hasBody = row.body.isNotBlank()
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = { triggerOnlineNote("smart_format", null, sessionOnly = false) },
                                enabled = hasBody,
                                modifier = Modifier.testTag("onlineNoteFormat"),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("Online edit", "ویرایش آنلاین"), style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = { triggerOnlineNote("summarize", null, sessionOnly = false) },
                                enabled = hasBody,
                                modifier = Modifier.testTag("onlineNoteSummary"),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(tr("Summarize", "خلاصه"), style = MaterialTheme.typography.labelMedium)
                            }
                            OutlinedButton(
                                onClick = { triggerOnlineNote("extract_tasks", null, sessionOnly = false) },
                                enabled = hasBody,
                                modifier = Modifier.testTag("onlineNoteTasks"),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(tr("Extract tasks", "استخراج کار"), style = MaterialTheme.typography.labelMedium)
                            }
                            if (onlineOutcome != null) {
                                TextButton({ focusManager.clearFocus(); onlineReviewOpen = true }) {
                                    Text(
                                        if (onlineOutcomeIsCloud) tr("View AI result", "نمایش نتیجهٔ آنلاین")
                                        else tr("View analysis", "نمایش تحلیل"),
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                            val priorBody = undoOnlineBody
                            if (priorBody != null) {
                                TextButton({
                                    row = row.copy(body = priorBody, title = undoOnlineTitle ?: row.title)
                                    undoOnlineBody = null
                                    undoOnlineTitle = null
                                    scope.launch { persist() }
                                }, Modifier.testTag("undoOnlineNote")) {
                                    Text(tr("Undo online edit", "بازگرداندن متن قبلی"), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    } else if (onlineNoteNotice.isNotBlank()) {
                        Text(onlineNoteNotice, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
                Row(Modifier.padding(vertical = 10.dp),verticalAlignment = Alignment.CenterVertically) {
                    NoteDictationButton(
                        speech = speech,
                        hasBody = row.body.isNotBlank(),
                        enabled = !busy && !onlineNoteAnalyzing,
                        onStart = { sessionStart = row.body.length; reviewable = false; undoSmart = null; speech.start() },
                    )
                    Spacer(Modifier.weight(1f))
                    Text("${row.body.length} ${tr("characters", "نویسه")}  ·  ${if (row == last) tr("Saved", "ذخیره شد") else tr("Saving", "در حال ذخیره")}".faDigits(),style = MaterialTheme.typography.bodySmall,color = colors.onSurfaceVariant)
                }
            }
            if (inlineMenu && menu) {
                androidx.activity.compose.BackHandler { menu = false }
                Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Box(Modifier.matchParentSize().focusProperties { canFocus = false }.clickable(interactionSource = null, indication = null,
                        onClickLabel = tr("Dismiss menu", "بستن فهرست")) { menu = false })
                    Surface(Modifier.align(Alignment.TopEnd).padding(top = 56.dp, end = 12.dp).widthIn(max = 264.dp),
                        shape = RoundedCornerShape(16.dp), shadowElevation = 8.dp, tonalElevation = 3.dp) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp)) {
                            noteMenuItems()
                        }
                    }
                }
            }
            }
        }
        if (smartPreview && reviewable && !conflict && !busy && !speech.listening) {
            val base = row.body.take(sessionStart)
            val originalTail = row.body.drop(sessionStart)
            SmartReview(originalTail,speech.phrases.toList(),prefs,NoteText.LIMIT-base.length,prefix = base.takeLast(12000),
                dismiss = { smartPreview = false }) { replacement ->
                smartPreview = false
                undoSmart = row.body
                setBody(base+replacement)
            }
        }
        LaunchedEffect(Unit) { if (startMic) speech.start() }
        if (alarm) NoteReminder(row.remind,zone,{ alarm = false }) { row = row.copy(remind = it); alarm = false }
        if (picking) AlertDialog(onDismissRequest = { picking = false },title = { ExcludeWindowScrollCapture(); Text(tr("Note project", "پروژهٔ یادداشت")) },text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextButton({ row = row.copy(book = null); picking = false }) { Text(tr("No project", "بدون پروژه")) }
                books.forEach { b -> TextButton({ row = row.copy(book = b.id); picking = false }) { Text(b.name) } }
            }
        },confirmButton = { TextButton({ picking = false }) { Text(tr("Close", "بستن")) } })
        if (conflict) AlertDialog(onDismissRequest = {},title = { ExcludeWindowScrollCapture(); Text(tr("This note changed", "یادداشت تغییر کرده است")) },
            text = { Text(tr("Keep the latest version and save your edits separately without a project or reminder?", "نسخهٔ تازه دست‌نخورده می‌ماند. متن شما در یادداشتی جدا، بدون پروژه و یادآور ذخیره شود؟")) },
            confirmButton = { TextButton({
                busy = true
                scope.launch {
                    runCatching { dao.recoverCopy(row) }.onSuccess { close(it.id) }
                        .onFailure { busy = false; conflict = false; error = tr("Could not save a copy.", "ذخیرهٔ کپی ممکن نشد.") }
                }
            },enabled = !busy && !speech.listening) { Text(tr("Save a copy", "ذخیرهٔ کپی")) } },
            dismissButton = { TextButton({ close(null) },enabled = !busy) { Text(tr("Discard my changes", "صرف‌نظر از تغییرات من")) } })
        if (delete) AlertDialog(onDismissRequest = { delete = false },title = { ExcludeWindowScrollCapture(); Text(tr("Delete this note and its reminder?", "یادداشت و یادآور آن حذف شوند؟")) },
            confirmButton = { TextButton({ leave(true) }) { Text(tr("Delete permanently", "حذف دائمی")) } },dismissButton = { TextButton({ delete = false }) { Text(tr("Cancel", "لغو")) } })
    }
}

@Composable
private fun NoteReminder(value: Long?,zone: ZoneId,close: () -> Unit,set: (Long?) -> Unit) {
    val first = remember { value?.let { Instant.ofEpochMilli(it).atZone(zone) } ?: ZonedDateTime.now(zone).plusHours(1) }
    var day by remember { mutableStateOf(first.toLocalDate().takeIf { SolarDate.supports(it) }?.let { SolarDate.from(it).numeric().faDigits() }.orEmpty()) }
    var time by remember { mutableStateOf(first.format(DateTimeFormatter.ofPattern("HH:mm")).faDigits()) }
    val at = runCatching { SolarDate.parse(day)?.atTime(LocalTime.parse(Persian.normalize(time)))?.atZone(zone)?.toInstant()?.toEpochMilli() }.getOrNull()
    AlertDialog(onDismissRequest = close,title = { ExcludeWindowScrollCapture(); Text(tr("Note reminder", "یادآور یادداشت")) },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row { for (minutes in listOf(15,60,1440)) TextButton({ set(ZonedDateTime.now(zone).let { if (minutes == 1440) it.plusDays(1) else it.plusMinutes(minutes.toLong()) }.toInstant().toEpochMilli()) }) {
                Text(when (minutes) { 15 -> tr("15 minutes", "۱۵ دقیقه"); 60 -> tr("1 hour", "یک ساعت"); else -> tr("Tomorrow", "فردا") })
            } }
            Field(tr("Solar Hijri date", "تاریخ شمسی"),day) { day = it }
            Field(tr("24-hour time", "ساعت ۲۴ ساعته"),time) { time = it }
            if (at == null || at <= System.currentTimeMillis()) Text(tr("Choose a future time.", "یک زمان آینده انتخاب کنید."))
            if (value != null) TextButton({ set(null) }) { Text(tr("Remove reminder", "حذف یادآور")) }
            ReminderAccess()
        }
    },confirmButton = { Button({ set(at) },enabled = at != null && at > System.currentTimeMillis()) { Text(tr("Set", "تنظیم")) } },dismissButton = { TextButton(close) { Text(tr("Close", "بستن")) } })
}

@Composable
private fun NoteOptions(dao: Records,prefs: Map<String,String>,close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var values by remember { mutableStateOf(prefs.filterKeys { it.startsWith("note.") }) }
    val dictionary = values["note.words"].orEmpty()
    val valid = remember(dictionary) { SpeechDictionary(dictionary).valid }
    AlertDialog(onDismissRequest = close,title = { ExcludeWindowScrollCapture(); Text(tr("Note settings", "تنظیمات یادداشت")) },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key,label) in mapOf("note.preview" to tr("Open smart preview after dictation", "باز کردن پیش‌نمایش هوشمند پس از دیکته"), "note.context" to tr("Use earlier phrases in this note for suggestions", "پیشنهاد واژه با توجه به عبارت‌های قبلی همین یادداشت"),"note.clean" to tr("Remove filler words", "حذف مکث‌های نوشتاری"),"note.commands" to tr("Punctuation commands", "فرمان‌های نگارشی"),"note.spacing" to tr("Persian half-spaces (می‌روم، کتاب‌ها)", "نیم‌فاصلهٔ فارسی (می‌روم، کتاب‌ها)"),"note.paragraph" to tr("New paragraph after a pause", "پاراگراف بعد از مکث"),"note.private" to tr("Hide title in notifications", "پنهان کردن عنوان اعلان"))) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label,Modifier.weight(1f))
                    Switch(values[key]?.toBoolean() ?: (key in listOf("note.clean","note.commands","note.context")),{ values = values + (key to it.toString()) })
                }
            }
            EditorOutline(dictionary,{ values = values + ("note.words" to it) },Modifier.fillMaxWidth().testTag("noteWords"),
                minLines=2,maxLines=5,limit=4000,isError=!valid,
                label={ Text(tr("Learned corrections • notes only", "اصلاحات یادگرفته‌شده • فقط یادداشت")) },
                supportingText={ Text(if (valid) tr("One heard=corrected pair per line. Delete a line to forget it.","هر سطر: شنیده‌شده=درست. برای فراموش کردن، سطر را پاک کنید.")
                    else tr("Use up to 80 unique pairs.","حداکثر ۸۰ جفت بدون تکرار وارد کنید.")) })
            Text(tr("Say “ویرگول” (comma), “علامت سوال” (question mark), “خط جدید” (new line), “پاراگراف جدید” (new paragraph) or “پایان جمله” (period). Keep the editor open for continuous Persian dictation.", "مثلاً بگویید «ویرگول»، «علامت سوال»، «خط جدید»، «پاراگراف جدید»، «دو نقطه»، «مورد بعدی»، «گیومه باز»، «گیومه بسته» یا «پایان جمله». برای دیکتهٔ ممتد، ویرایشگر را باز نگه دارید."),style = MaterialTheme.typography.bodySmall)
            Choice(tr("Dictation limit", "سقف دیکته"),values["note.minutes"] ?: "60",listOf(15,30,60,120).associate { it.toString() to tr("$it min", "$it دقیقه").faDigits() }) { values = values + ("note.minutes" to it) }
            Choice(tr("Text size", "اندازهٔ متن"),values["note.font"] ?: "17",listOf(15,17,20,23).associate { it.toString() to it.toString().faDigits() }) { values = values + ("note.font" to it) }
            Choice(tr("Snooze reminder", "تعویق یادآور"),values["note.delay"] ?: "15",listOf(5,15,30,60).associate { it.toString() to tr("$it min", "$it دقیقه").faDigits() }) { values = values + ("note.delay" to it) }
            ReminderAccess()
        }
    },confirmButton = { Button({ scope.launch { dao.storeSettings(values.map { Setting(it.key,it.value) }); close() } },enabled=valid) { Text(tr("Save", "ذخیره")) } },dismissButton = { TextButton(close) { Text(tr("Cancel", "انصراف")) } })
}


/** Preview and compare without writing until the user explicitly accepts. */
@Composable
internal fun SmartReview(original: String,phrases: List<SpeechPhrase>,prefs: Map<String,String>,available: Int,
                         dismiss: () -> Unit,prefix: String = "",apply: (String) -> Unit) {
    var raw by remember { mutableStateOf(false) }
    val suggestion by produceState<String?>(null,original,phrases,prefs,prefix) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val text = SmartNote.draft(phrases,prefs,prefix)
            // Preserve the separator between older writing and this session.
            original.takeWhile(Char::isWhitespace) + text.trimStart()
        }
    }
    val candidate = suggestion
    val valid = candidate != null && candidate.isNotBlank() && candidate != original && candidate.length <= available
    AlertDialog(onDismissRequest=dismiss,title={ ExcludeWindowScrollCapture(); Text(tr("Smart formatting", "ویرایش هوشمند")) },text={
        Column {
            Text(tr("Only this dictation. Check numbers and times before applying.",
                "فقط دیکتهٔ اخیر تغییر می‌کند. مبلغ‌ها و ساعت‌ها را بررسی کنید."),style=MaterialTheme.typography.bodySmall)
            when {
                candidate == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                candidate.length > available -> Text(tr("Not enough space in this note.","ظرفیت یادداشت کافی نیست."))
                !valid -> Text(tr("No changes suggested.","تغییری پیشنهاد نشد."))
                else -> {
                    TextButton({ raw = !raw },Modifier.testTag("compareNote")) {
                        Text(if (raw) tr("Show suggestion", "نمایش پیشنهاد") else tr("Show original", "نمایش متن اولیه"))
                    }
                    val text = if (raw) original else candidate
                    val paragraphs = remember(text) { text.lines().flatMap { it.chunked(1500).ifEmpty { listOf("") } } }
                    key(raw) { LazyColumn(Modifier.fillMaxWidth().heightIn(max=320.dp)) {
                        items(paragraphs) { Text(it,style=MaterialTheme.typography.bodyLarge) }
                    } }
                }
            }
        }
    },confirmButton={ TextButton({ candidate?.let(apply) },Modifier.testTag("applyNote"),enabled=valid && !raw) {
        Text(tr("Apply", "اعمال"))
    } },dismissButton={ TextButton(dismiss) { Text(tr("Cancel", "انصراف")) } })
}

@Composable
private fun OnlineNoteReviewPanel(
    outcome: OnlineNoteOutcome,
    isCloudResult: Boolean,
    currentTitle: String,
    currentBody: String,
    available: Int,
    onDismiss: () -> Unit,
    onApplyBody: (applyTitle: Boolean, prependSummary: Boolean) -> Unit,
    onAddTasks: (List<Suggestion>) -> Unit,
) {
    var showOriginal by remember { mutableStateOf(false) }
    var applyTitle by remember { mutableStateOf(currentTitle.isBlank() && !outcome.suggestedTitle.isNullOrBlank()) }
    var prependSummary by remember { mutableStateOf(false) }
    var tasksAdded by remember { mutableStateOf(false) }
    val summaryPrefixLen = if (prependSummary && !outcome.summary.isNullOrBlank()) outcome.summary.length + 12 else 0
    val fits = outcome.formattedBody.length + summaryPrefixLen <= available
    val changed = outcome.formattedBody != currentBody || (applyTitle && !outcome.suggestedTitle.isNullOrBlank()) || prependSummary
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, tr("Close", "بستن")) }
            Text(
                when {
                    outcome.usedAudioStt -> tr("Online Voice + AI Note", "پالایش صوتی و متنی آنلاین")
                    isCloudResult -> tr("Online AI Note Review", "نتیجهٔ تحلیل آنلاین یادداشت")
                    else -> tr("Offline Smart Note Analysis", "تحلیل هوشمند آفلاین یادداشت")
                },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider()
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!outcome.suggestedTitle.isNullOrBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = applyTitle, onCheckedChange = { applyTitle = it })
                    Text(
                        tr("Use title: ${outcome.suggestedTitle}", "عنوان پیشنهادی: ${outcome.suggestedTitle}"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (!outcome.summary.isNullOrBlank()) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text(tr("Summary", "خلاصهٔ هوشمند"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(outcome.summary, style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = prependSummary, onCheckedChange = { prependSummary = it })
                            Text(tr("Insert summary at top", "افزودن خلاصه در بالای یادداشت"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            if (outcome.extractedTasks.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            tr("Extracted tasks (${outcome.extractedTasks.size})", "کارهای استخراج‌شده (${outcome.extractedTasks.size})").faDigits(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        outcome.extractedTasks.forEach { task ->
                            Text(
                                "• ${task.title}" + (task.date?.let { " (${SolarDate.from(it).display()})" }.orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Button(
                            onClick = { tasksAdded = true; onAddTasks(outcome.extractedTasks) },
                            enabled = !tasksAdded,
                            modifier = Modifier.padding(top = 4.dp).testTag("addNoteExtractedTasks"),
                        ) {
                            Text(
                                if (tasksAdded) tr("Added to Tasks", "به کارها اضافه شد")
                                else tr("Add ${outcome.extractedTasks.size} to Tasks", "افزودن ${outcome.extractedTasks.size} کار به لیست").faDigits()
                            )
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (showOriginal) tr("Original text", "متن اولیه")
                    else if (isCloudResult) tr("Online refined text", "متن پالایش‌شدهٔ آنلاین")
                    else tr("Smart edited text", "متن پالایش‌شدهٔ هوشمند"),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                )
                TextButton({ showOriginal = !showOriginal }) {
                    Text(if (showOriginal) tr("Show suggestion", "نمایش پیشنهاد") else tr("Compare original", "مقایسه با قبلی"))
                }
            }
            if (!fits) {
                Text(tr("Not enough space in this note.", "ظرفیت یادداشت کافی نیست."), color = MaterialTheme.colorScheme.error)
            } else {
                val previewText = if (showOriginal) currentBody else outcome.formattedBody
                Text(
                    if (previewText.length > 6000) previewText.take(6000) + "\n…" else previewText,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            TextButton(onClick = onDismiss) { Text(tr("Close", "بستن")) }
            Button(
                onClick = { onApplyBody(applyTitle, prependSummary) },
                enabled = fits && changed && !showOriginal,
                modifier = Modifier.testTag("applyOnlineNote"),
            ) {
                Text(tr("Apply to note", "اعمال در یادداشت"))
            }
        }
    }
}

@Composable
private fun NoteDictationStatus(speech: Dictation) {
    val colors = MaterialTheme.colorScheme
    if (speech.preparing) {
        Text(
            if (speech.activeEngine == "online_cloud") tr("Connecting online speech…", "اتصال به گفتار آنلاین…")
            else tr("Preparing offline speech…", "آماده‌سازی گفتار آفلاین…"),
            color = colors.primary,
        )
    } else if (speech.listening && speech.activeEngine == "online_cloud") {
        Text(
            tr("Listening with online speech…", "گوش می‌دهم (گفتار آنلاین)…"),
            style = MaterialTheme.typography.labelSmall,
            color = colors.primary,
        )
    }
    if (speech.statusHint.isNotBlank()) {
        Text(speech.statusHint, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    if (speech.partial.isNotBlank()) {
        Text(speech.partial.takeLast(180), color = colors.primary, maxLines = 4)
    }
    if (speech.error.isNotEmpty()) {
        Text(speech.error, color = colors.error)
    }
    if (speech.uncertain) {
        Text(
            tr("Parts of your dictation are uncertain. Review the text.", "بخشی از دیکته نامطمئن است؛ متن را مرور کنید."),
            color = colors.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun NoteDictationButton(
    speech: Dictation,
    hasBody: Boolean,
    enabled: Boolean,
    onStart: () -> Unit,
) {
    FilledTonalButton(
        onClick = { if (speech.listening) speech.finish() else onStart() },
        enabled = enabled,
    ) {
        Icon(if (speech.listening) Icons.Rounded.Stop else Icons.Rounded.Mic, null)
        Text(
            if (speech.listening) {
                tr(
                    "Stop  ${speech.elapsed / 60}:${(speech.elapsed % 60).toString().padStart(2, '0')}",
                    "توقف  ${speech.elapsed / 60}:${(speech.elapsed % 60).toString().padStart(2, '0')}",
                ).faDigits()
            } else if (!hasBody) {
                tr("Dictate", "دیکته")
            } else {
                tr("Resume dictation", "ادامهٔ دیکته")
            }
        )
    }
}
