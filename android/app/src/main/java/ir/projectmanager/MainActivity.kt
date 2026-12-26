package ir.projectmanager

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import java.time.temporal.TemporalAdjusters
import java.time.DayOfWeek
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dagger.hilt.android.AndroidEntryPoint
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(UiLanguage.localized(base))
    }
    // The dashboard owns its options. Do not create a second PhoneWindow
    // options panel (TYPE_APPLICATION_ATTACHED_DIALOG) for a hardware MENU.
    private var menuRequest by mutableIntStateOf(0)
    override fun onCreatePanelMenu(featureId: Int, menu: android.view.Menu): Boolean =
        featureId != android.view.Window.FEATURE_OPTIONS_PANEL && super.onCreatePanelMenu(featureId,menu)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_MENU) return super.onKeyUp(keyCode,event)
        if (!event.isCanceled) menuRequest++
        return true
    }

    // Coalesce rapid relative motion before running Compose focus searches.
    // Keep buttons, keyboard events and touch input on their normal paths.
    private var horizontal = 0f
    private var vertical = 0f
    private var focusManager: androidx.compose.ui.focus.FocusManager? = null
    private var pendingMove = false
    private var lastMoveAt = 0L
    private val navigate = Runnable {
        if (!pendingMove) return@Runnable
        pendingMove = false
        val x = horizontal
        val y = vertical
        horizontal = 0f
        vertical = 0f
        if (!canNavigate()) return@Runnable
        // Move spatial focus directly. Sending a delayed DPAD key to an
        // editor can move a cursor after its text has already changed.
        val direction = when {
            kotlin.math.abs(x) > kotlin.math.abs(y) -> if (x > 0) FocusDirection.Right else FocusDirection.Left
            y > 0 -> FocusDirection.Down
            y < 0 -> FocusDirection.Up
            else -> return@Runnable
        }
        lastMoveAt = android.os.SystemClock.uptimeMillis()
        focusManager?.moveFocus(direction)
    }
    private fun canNavigate() = hasWindowFocus() && !isFinishing && !isDestroyed &&
        lifecycle.currentState == androidx.lifecycle.Lifecycle.State.RESUMED

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) cancelNavigation()
    }
    override fun onPause() {
        cancelNavigation()
        super.onPause()
    }
    private fun cancelNavigation() {
        if (pendingMove) {
            window.decorView.removeCallbacks(navigate)
            pendingMove = false
            horizontal = 0f
            vertical = 0f
        }
    }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // A direct touch supersedes a queued relative focus change. In
        // particular, don't reopen the IME over the newly tapped control.
        if (pendingMove && event.actionMasked == MotionEvent.ACTION_DOWN) cancelNavigation()
        return super.dispatchTouchEvent(event)
    }
    override fun dispatchTrackballEvent(event: MotionEvent): Boolean {
        if (!event.isFromSource(InputDevice.SOURCE_TRACKBALL) || event.actionMasked != MotionEvent.ACTION_MOVE) {
            return super.dispatchTrackballEvent(event)
        }
        // Focus loss can trail onPause; a callback posted during that gap
        // must not be replayed in a different editor on the next resume.
        if (!canNavigate()) return true
        horizontal += event.x
        vertical += event.y
        if (!pendingMove) {
            pendingMove = true
            // Avoid repeating focus/layout work faster than a directional
            // key can repeat. A single move still runs on the next frame.
            val delay = (lastMoveAt + android.view.ViewConfiguration.getKeyRepeatDelay() -
                android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L)
            window.decorView.postOnAnimationDelayed(navigate,delay)
        }
        return true
    }
    private var notificationTask by mutableStateOf<String?>(null)
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        val target = intent.getStringExtra("openNote")?.let { "note:$it" } ?: intent.getStringExtra("openTask")
        // A launcher tap carries no navigation request. Keep any pending
        // notification until the active capture has finished.
        if (target != null) notificationTask = target
    }
    override fun onResume() {
        super.onResume()
        PersianModel.noteForeground()
        (application as ProjectManagerApp).requestAlertRefresh()
    }
    @Inject lateinit var store: Store
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) notificationTask = intent.getStringExtra("openNote")?.let { "note:$it" } ?: intent.getStringExtra("openTask")
        // Android 13 and 15 raced ScrollCaptureConnection.close against its
        // posted start callback during window changes. Exclude this subtree
        // from long screenshots on 12–15; normal screenshots still work.
        if (android.os.Build.VERSION.SDK_INT in 31..35) {
            window.decorView.scrollCaptureHint = android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE or
                android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS
        }
        val font = FontFamily(Font("fonts/Vazirmatn-Regular.ttf", assets))
        setContent {
            val manager = androidx.compose.ui.platform.LocalFocusManager.current
            DisposableEffect(manager) {
                focusManager = manager
                onDispose { focusManager = null }
            }
            val rows by remember { store.records().preferences() }.collectAsState(emptyList())
            val prefs = rows.associate { it.key to it.value }
            val dark = when (prefs["theme"]) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            val colors = if (dark) darkColorScheme(
                primary = Color(0xFFFF9787), onPrimary = Color(0xFF541611), primaryContainer = Color(0xFF492525),
                secondary = Color(0xFF9DD6C1), secondaryContainer = Color(0xFF3C2B2B), onSecondaryContainer = Color(0xFFFFAC9C),
                surface = Color(0xFF201F21),background = Color(0xFF201F21),onSurfaceVariant = Color(0xFFBEB7B5),outlineVariant = Color(0xFF393739))
            else lightColorScheme(primary = Color(0xFFC13729), onPrimary = Color.White, primaryContainer = Color(0xFFFFEAE6),
                secondary = Color(0xFF20745A), secondaryContainer = Color(0xFFFFEEE9), onSecondaryContainer = Color(0xFFB63829),
                background = Color.White,surface = Color.White,onBackground = Color(0xFF252326), onSurface = Color(0xFF252326),
                onSurfaceVariant = Color(0xFF726D70),outlineVariant = Color(0xFFEDEBED),outline = Color(0xFFB6B1B1))
            val t = Typography()
            val type = Typography(bodyLarge = t.bodyLarge.copy(fontFamily = font), bodyMedium = t.bodyMedium.copy(fontFamily = font),
                bodySmall = t.bodySmall.copy(fontFamily = font), labelLarge = t.labelLarge.copy(fontFamily = font),
                labelMedium = t.labelMedium.copy(fontFamily = font), labelSmall = t.labelSmall.copy(fontFamily = font),
                titleMedium = t.titleMedium.copy(fontFamily = font), titleLarge = t.titleLarge.copy(fontFamily = font),
                headlineSmall = t.headlineSmall.copy(fontFamily = font))
            CompositionLocalProvider(LocalLayoutDirection provides if (UiLanguage.persian) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                MaterialTheme(colorScheme = colors, typography = type) { Dashboard(store.records(), prefs,notificationTask,menuRequest) { notificationTask = null } }
            }
        }
    }
}

val palette = listOf(0xFF00866C, 0xFF7563BB, 0xFFD47545, 0xFF3678BA, 0xFFC04D75).map { Color(it) }
val priorities get() = linkedMapOf("none" to tr("No priority", "بدون اولویت"), "low" to tr("Low", "پایین"), "normal" to tr("Normal", "عادی"), "high" to tr("High", "بالا"), "urgent" to tr("Urgent", "فوری"))
private fun priorityRank(priority: String): Int = when (priority) {
    "low" -> 1
    "normal" -> 2
    "high" -> 3
    "urgent" -> 4
    else -> 0
}
private enum class Page(private val en: String, private val fa: String,val glyph: ImageVector) {
    TODAY("Today", "امروز",Icons.Rounded.Today), FUTURE("Upcoming", "پیش رو",Icons.Rounded.DateRange), INBOX("Inbox", "ورودی",Icons.Rounded.Inbox),
    SEARCH("Search", "جست‌وجو",Icons.Rounded.Search), PROJECTS("Projects", "پروژه‌ها",Icons.Rounded.GridView),
    NOTES("Notes", "یادداشت",Icons.Rounded.EditNote), ALL("All tasks", "همهٔ کارها",Icons.Rounded.List), FINISHED("Completed", "انجام‌شده‌ها",Icons.Rounded.CheckCircleOutline), TRASH("Trash", "سطل بازیابی",Icons.Rounded.DeleteOutline);
    val label get() = tr(en, fa)
}

fun shortDate(day: LocalDate,today: LocalDate) = when (day) {
    today -> tr("Today", "امروز")
    today.plusDays(1) -> tr("Tomorrow", "فردا")
    today.minusDays(1) -> tr("Yesterday", "دیروز")
    else -> if (!SolarDate.supports(day)) day.toString() else SolarDate.from(day).let { "${it.day} ${it.monthLabel()}".faDigits() }
}

@Composable
fun Dashboard(dao: Records, prefs: Map<String,String>, openTask: String?, menuRequest: Int = 0, consumed: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val database = ctx.db()
    val sections by remember(dao) { dao.sections() }.collectAsState(emptyList())
    var sectionDraft by remember { mutableStateOf<Pair<Section,Boolean>?>(null) }
    var initial by rememberSaveable { mutableStateOf<String?>(null) }
    var folded by remember { mutableStateOf(setOf<String>()) }
    var showArchive by remember { mutableStateOf(false) }
    var alerts by rememberSaveable { mutableStateOf(false) }
    val noteAlarms by remember(database) { database.notes().alarms() }.collectAsState(emptyList())
    val alarms by remember(dao) { dao.alarms() }.collectAsState(emptyList())
    val projects by remember(dao) { dao.projects() }.collectAsState(emptyList())
    val aliases by remember(dao) { dao.vocabulary() }.collectAsState(emptyList())
    val all by remember(dao) { dao.tasksIncludingTrash() }.collectAsState(emptyList())
    val zone = ZoneId.of(prefs["timezone"] ?: "Asia/Tehran")
    val today by produceState(LocalDate.now(zone),zone) {
        while (true) { value = LocalDate.now(zone); delay(30000) }
    }
    val iso = today.toString()
    var page by rememberSaveable { mutableStateOf(Page.TODAY) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var focusDay by rememberSaveable(iso) { mutableStateOf(iso) }
    val day = LocalDate.parse(focusDay)
    var calendarMode by rememberSaveable { mutableIntStateOf(2) }
    var calendar by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var guide by rememberSaveable { mutableStateOf(false) }
    var search by rememberSaveable { mutableStateOf("") }
    var showDone by rememberSaveable { mutableStateOf(false) }
    var prioritySort by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<Task?>(null) }
    var trashItem by remember { mutableStateOf<Task?>(null) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    var projectDraft by remember { mutableStateOf<Project?>(null) }
    var capture by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val project = projects.find { it.id == selected }
    val browse = page == Page.PROJECTS && project == null
    var noteLink by rememberSaveable { mutableStateOf<String?>(null) }
    var noteEditorOpen by rememberSaveable { mutableStateOf(false) }
    var handledMenu by remember { mutableIntStateOf(menuRequest) }
    LaunchedEffect(menuRequest) {
        if (menuRequest != handledMenu) {
            handledMenu = menuRequest
            if (!alerts && capture == null && !settings && draft == null && projectDraft == null &&
                sectionDraft == null && page != Page.NOTES) {
                if (browse) settings = true else menu = !menu
            }
        }
    }
    LaunchedEffect(openTask,draft?.id,capture) {
        if (openTask != null && draft == null && capture == null) {
            alerts = false
            if (openTask.startsWith("note:")) {
                page = Page.NOTES
                selected = null
                noteLink = openTask.removePrefix("note:")
            } else draft = dao.task(openTask)?.takeIf { it.deleted_at == null }
            consumed()
        }
    }
    val bySection = remember(sections) { sections.associateBy { it.id } }
    val sectionsByProject = remember(sections) { sections.groupBy { it.project_id } }
    val withReminder = remember(alarms) { alarms.mapTo(HashSet(alarms.size.coerceAtLeast(4))) { it.task_id } }
    val mySections = remember(sectionsByProject, selected) { selected?.let { sectionsByProject[it] }.orEmpty() }
    val archivesVisible = project != null && showArchive
    val syncIndex = remember(all, sections, archivesVisible) {
        if (all.size <= 400) TaskIndex(all, sections, archivesVisible) else null
    }
    val asyncIndex by produceState<TaskIndex?>(null, all, sections, archivesVisible) {
        if (all.size > 400) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                TaskIndex(all, sections, archivesVisible)
            }
        }
    }
    val index = syncIndex ?: asyncIndex ?: remember { TaskIndex(emptyList(), emptyList(), false) }
    val active = index.active
    val open = index.open
    val late = remember(index,iso) { open.filter { it.due_date != null && it.due_date < iso } }
    val names = remember(projects) { projects.associateBy { it.id } }
    val activeProjects = remember(projects) { projects.filter { !it.is_archived } }
    val archivedProjects = remember(projects) { projects.filter { it.is_archived } }
    var cachedSearch by remember { mutableStateOf<Pair<Triple<TaskIndex, Map<String, Project>, Map<String, Section>>, List<String>>?>(null) }
    LaunchedEffect(index, names, bySection, page) {
        if (page == Page.SEARCH) {
            val keys = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                index.searchKeys(names, bySection)
            }
            cachedSearch = Triple(index, names, bySection) to keys
        }
    }
    val cachedKeys = cachedSearch?.takeIf { (tag, _) ->
        tag.first === index && tag.second === names && tag.third === bySection
    }?.second
    val syncSearchResults = remember(page, search, index, names, bySection, cachedKeys) {
        if (page != Page.SEARCH || search.isBlank()) active
        else if (active.size <= 400) index.search(cachedKeys ?: index.searchKeys(names, bySection), search)
        else null
    }
    val asyncSearchResults by produceState<List<Task>?>(null, page, search, index, cachedKeys) {
        if (page == Page.SEARCH && search.isNotBlank() && active.size > 400) {
            value = if (cachedKeys == null) emptyList()
            else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                index.search(cachedKeys, search)
            }
        }
    }
    val searchResults = syncSearchResults ?: asyncSearchResults ?: emptyList()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val colors = MaterialTheme.colorScheme
    val onlineEnabled = prefs["online.assist"] == "true"
    fun toggleOnline() {
        scope.launch {
            dao.storeSettings(listOf(Setting("online.assist", (!onlineEnabled).toString())))
        }
    }
    fun go(to: Page) {
        if (to != Page.NOTES) noteEditorOpen = false
        initial = null; showArchive = false; page = to; selected = null; calendar = false; focusDay = iso; search = ""; menu = false
    }
    fun back() { go(if (selected != null || page.ordinal > 5) Page.PROJECTS else Page.TODAY) }
    val hasOverlay = guide || settings || draft != null || projectDraft != null || capture != null
    BackHandler(!hasOverlay && !(page == Page.NOTES && noteEditorOpen) && (page != Page.TODAY || focusDay != iso)) { back() }
    val dashboardList = key(page,selected,focusDay) { rememberLazyListState() }
    if (alerts) {
        ReminderCenter(alarms,all,zone,{ alerts = false },{ alerts = false; settings = true },
            { id -> alerts = false; go(Page.NOTES); noteLink = id }) { alerts = false; draft = it }
        return
    }
    val filtered = remember(index,all,page,selected,focusDay,iso,calendar,searchResults) { when (page) {
        Page.TODAY -> active.filter { it.due_date == focusDay }
        Page.FUTURE -> active.filter { t -> t.due_date?.let { if (calendar) it == focusDay else it > iso } == true }
        Page.INBOX -> active.filter { it.project_id == null }
        Page.PROJECTS -> active.filter { it.project_id == selected }
        Page.SEARCH -> searchResults
        Page.TRASH -> all.filter { it.deleted_at != null }
        Page.FINISHED -> active.filter { it.is_completed }.sortedByDescending { it.completed_at }
        Page.NOTES -> emptyList()
        Page.ALL -> active
    } }
    val progress = remember(filtered) { filtered.count { it.is_completed } }
    val visible = remember(filtered,page,showDone) { if (page == Page.TRASH || page == Page.FINISHED || page == Page.SEARCH) filtered else filtered.filter { it.status != "ARCHIVED" && (showDone || !it.is_completed) } }
    val list = remember(visible,page,prioritySort) { if (prioritySort && page != Page.FUTURE) visible.sortedByDescending { priorityRank(it.priority) } else visible }
    val byGroup = remember(list,project) { if (project == null) emptyMap() else list.groupBy { it.section_id } }
    val count = filtered.size - progress
    val title = project?.displayName ?: if (page == Page.TODAY && day != today) shortDate(day,today) else page.label
    val tabs = listOf(Page.TODAY,Page.FUTURE,Page.INBOX,Page.NOTES,Page.SEARCH,Page.PROJECTS)
    fun complete(task: Task) {
        scope.launch {
            dao.setCompleted(task.id,!task.is_completed)
            (ctx.applicationContext as? ProjectManagerApp)?.requestAlertRefresh()
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar(if (task.is_completed) tr("Task reopened", "کار دوباره باز شد") else tr("Task completed", "کار انجام شد"), tr("Undo", "برگردان"),duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                dao.setCompleted(task.id,task.is_completed)
                (ctx.applicationContext as? ProjectManagerApp)?.requestAlertRefresh()
            }
        }
    }
    val inlineMenu = android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.R
    val menuFocus = remember { FocusRequester() }
    val actions: @Composable () -> Unit = {
            if (page == Page.TRASH && filtered.isNotEmpty()) DropdownMenuItem(text = { Text(tr("Empty trash", "خالی کردن سطل"), color = colors.error) },onClick = { menu = false; confirmEmptyTrash = true })
            if (project != null && mySections.any { it.archived }) DropdownMenuItem(text = { Text(if (showArchive) tr("Hide archive", "مخفی کردن بایگانی") else tr("Archived sections", "سکشن‌های بایگانی")) },onClick = { showArchive = !showArchive; menu = false })
            DropdownMenuItem(modifier = if (inlineMenu) Modifier.focusRequester(menuFocus) else Modifier,text = { Text(if (showDone) tr("Hide completed", "پنهان کردن انجام‌شده‌ها") else tr("Show completed", "نمایش انجام‌شده‌ها")) },onClick = { showDone = !showDone; menu = false })
            DropdownMenuItem(text = { Text(if (prioritySort) tr("Sort by time", "مرتب‌سازی زمانی") else tr("Sort by priority", "مرتب‌سازی با اولویت")) },onClick = { prioritySort = !prioritySort; menu = false })
            DropdownMenuItem(text = { Text(tr("All tasks", "همهٔ کارها")) },onClick = { go(Page.ALL) })
            DropdownMenuItem(text = { Text(tr("Settings & backup", "تنظیمات و پشتیبان‌گیری")) },onClick = { menu = false; settings = true })
            DropdownMenuItem(text = { Text(tr("Persian voice guide", "راهنمای فرمان‌های گفتاری")) },onClick = { menu = false; guide = true })
    }
    Box(Modifier.fillMaxSize()) {
    if (capture == null) Scaffold(
        modifier = if (hasOverlay) Modifier.focusProperties { canFocus = false } else Modifier,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
        if (!(page == Page.NOTES && noteEditorOpen)) Column {
            HorizontalDivider(color = colors.outlineVariant)
            Row(Modifier.fillMaxWidth().navigationBarsPadding().height(69.dp),verticalAlignment = Alignment.CenterVertically) {
                tabs.forEach { tab ->
                    val selectedTab = tab == page || (tab == Page.PROJECTS && page.ordinal > 5)
                    val color = if (selectedTab) colors.primary else colors.onSurfaceVariant
                    Column(Modifier.weight(1f).fillMaxHeight().clickable { go(tab) },verticalArrangement = Arrangement.Center,horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(tab.glyph,null,Modifier.size(24.dp),tint = color)
                        Spacer(Modifier.height(3.dp))
                        Text(tab.label,color = color,fontSize = if (UiLanguage.persian) 11.sp else 10.sp,fontWeight = if (selectedTab) FontWeight.Bold else FontWeight.Normal,maxLines = 1)
                    }
                }
            }
        }
    },floatingActionButton = {
        if (page != Page.NOTES && page != Page.TRASH && page != Page.FINISHED) Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!browse) FloatingActionButton({ capture = true },modifier = Modifier.testTag("speak").size(56.dp),containerColor = colors.primaryContainer,
                contentColor = colors.primary,shape = CircleShape,elevation = FloatingActionButtonDefaults.elevation(2.dp)) {
                Icon(Icons.Rounded.GraphicEq,tr("Voice capture", "ثبت با صدا"),Modifier.size(30.dp))
            }
            FloatingActionButton({ if (browse) projectDraft = Project(color = projects.size % palette.size) else capture = false },
                modifier = Modifier.testTag(if (browse) "newProject" else "newTask").size(60.dp),shape = CircleShape,containerColor = colors.primary,contentColor = colors.onPrimary,
                elevation = FloatingActionButtonDefaults.elevation(4.dp)) {
                Icon(Icons.Rounded.Add,if (browse) tr("New project", "پروژهٔ جدید") else tr("New task", "کار جدید"),Modifier.size(32.dp))
            }
        }
    }) { padding ->
        if (page == Page.NOTES) Box(Modifier.padding(padding).consumeWindowInsets(padding).fillMaxSize().skipMeasureWhen(hasOverlay)) {
            NoteSpace(database,prefs,zone,noteLink,onlineEnabled,::toggleOnline, onEditingChange = { noteEditorOpen = it }) { noteLink = null }
        } else Box(Modifier.padding(padding).fillMaxSize().skipMeasureWhen(hasOverlay)) {
            Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp,end = 8.dp,top = 10.dp,bottom = 8.dp),verticalAlignment = Alignment.CenterVertically) {
                if (project != null || page.ordinal > 5) IconButton({ back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack,tr("Back", "بازگشت")) }
                Column(Modifier.weight(1f)) {
                    Text(title,fontWeight = FontWeight.Bold,fontSize = 28.sp,lineHeight = 40.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
                    if (page == Page.TODAY) Text(tr("${weekday(day)}, ${SolarDate.from(day).display()}", "${RelativeDates.days[day.dayOfWeek.value-1]}، ${SolarDate.from(day).display()}"),fontSize = 13.sp,color = colors.onSurfaceVariant,maxLines = 1,overflow = TextOverflow.Ellipsis)
                    else if (project != null) Text(tr("$count open  ·  $progress done", "$count باز  ·  $progress انجام‌شده").faDigits(),color = colors.onSurfaceVariant, fontSize = 13.sp,maxLines = 1,overflow = TextOverflow.Ellipsis)
                }
                OnlineSwitchPill(
                    enabled = onlineEnabled,
                    onToggle = ::toggleOnline,
                    modifier = Modifier.padding(end = 4.dp),
                )
                if (page == Page.TODAY && filtered.isNotEmpty()) {
                    Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { progress.toFloat()/filtered.size },modifier = Modifier.size(38.dp),color = colors.secondary,trackColor = colors.outlineVariant,strokeWidth = 3.dp)
                        Text("$progress/${filtered.size}".faDigits(),fontSize = 11.sp)
                    }
                }
                if (page == Page.FUTURE) IconButton({ calendar = !calendar }) { Icon(if (calendar) Icons.Rounded.List else Icons.Rounded.CalendarMonth,tr("Toggle calendar view", "تغییر نمای تقویم")) }
                if (page == Page.TRASH && filtered.isNotEmpty()) TextButton({ confirmEmptyTrash = true },Modifier.testTag("emptyTrash")) {
                    Text(tr("Empty trash", "خالی کردن سطل"),color = colors.error)
                }
                if (page == Page.TODAY) IconButton({ alerts = true }) {
                    Icon(if (alarms.isEmpty() && noteAlarms.isEmpty()) Icons.Rounded.NotificationsNone else Icons.Rounded.NotificationsActive,tr("Reminders", "یادآورها"))
                }
                if (project != null) IconButton({ projectDraft = project }) { Icon(Icons.Rounded.Edit,tr("Edit project", "ویرایش پروژه")) }
                if (browse) IconButton({ settings = true }) { Icon(Icons.Rounded.Settings,tr("Settings", "تنظیمات")) }
                else Box {
                    IconButton({ menu = true }) { Icon(Icons.Rounded.MoreHoriz,tr("More options", "گزینه‌ها")) }
                    if (!inlineMenu) DropdownMenu(menu,{ menu = false },containerColor = colors.surface) { actions() }
                }
            }
            if (alarms.isNotEmpty() || noteAlarms.isNotEmpty()) {
                val access = reminderPermissions(showChannels = true,revision = if (settings) 1 else 0)
                if (access != null && (!access.allowed || !access.exact || access.blocked.isNotEmpty())) {
                    TextButton({ settings = true },Modifier.fillMaxWidth().testTag("fixAlerts")) {
                        Text(if (!access.allowed || access.blocked.isNotEmpty()) tr("Notifications blocked · Check settings", "اعلان‌ها مسدودند · بررسی تنظیمات")
                            else tr("Allow exact alarms for on-time reminders", "برای هشدار به‌موقع، آلارم دقیق را مجاز کنید"),color = colors.error)
                    }
                }
            }
            if (page == Page.TODAY && today == day) Box(Modifier.padding(horizontal = 16.dp)) { PermissionSetup(firstRun = true) }
            if (page == Page.TODAY) WeekStrip(today,day,index.days) { focusDay = it.toString() }
            if (page == Page.SEARCH) EditorOutline(search,{ search = it },Modifier.fillMaxWidth().padding(horizontal = 18.dp),singleLine = true,
                leadingIcon = { Icon(Icons.Rounded.Search,null) },
                trailingIcon = { if (search.isNotEmpty()) IconButton({ search = "" }) { Icon(Icons.Rounded.Close,tr("Clear search", "پاک کردن جست‌وجو")) } },
                placeholder = { Text(tr("Title, description, project or section", "عنوان، توضیح، پروژه یا سکشن")) },shape = RoundedCornerShape(16.dp))
            key(page,selected,focusDay) {
                LazyColumn(Modifier.fillMaxSize(),state = dashboardList,contentPadding = PaddingValues(start = 20.dp,end = 20.dp,bottom = 116.dp)) {
                    if (browse) {
                        items(listOf(Page.ALL,Page.FINISHED,Page.TRASH)) { section ->
                            Row(Modifier.fillMaxWidth().clickable { go(section) }.height(54.dp),verticalAlignment = Alignment.CenterVertically) {
                                Icon(section.glyph,null,tint = colors.primary)
                                Text(section.label,Modifier.padding(horizontal = 12.dp))
                            }
                        }
                        horizontalDividerItem()
                        listOf(false to activeProjects, true to archivedProjects).forEach { (archive, group) ->
                            if (group.isNotEmpty() || !archive) item { Header(if (archive) tr("Archive", "بایگانی") else tr("My projects", "پروژه‌های من"),group.size) }
                            items(group,key = { it.id }, contentType = { "project" }) { p ->
                                val n = index.counts[p.id] ?: 0
                                Row(Modifier.fillMaxWidth().clickable { selected = p.id }.heightIn(min = 58.dp),verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Tag,null,tint = palette[p.color])
                                    Text(p.displayName,Modifier.weight(1f).padding(horizontal = 12.dp),maxLines = 1,overflow = TextOverflow.Ellipsis)
                                    Text(n.toString().faDigits(),color = colors.onSurfaceVariant)
                                }
                            }
                        }
                        item { TextButton({ projectDraft = Project(color = projects.size % palette.size) }) { Icon(Icons.Rounded.Add,null); Text(tr("Add project", "افزودن پروژه")) } }
                        if (projects.isEmpty()) item { Text(tr("Give each project a name and keywords to help match spoken tasks.", "به هر پروژه نام و چند کلیدواژه بدهید تا کارهای مرتبط هنگام گفتار به‌صورت خودکار پیشنهاد شوند."),color = colors.onSurfaceVariant,style = MaterialTheme.typography.bodyMedium) }
                    } else {
                        if (page == Page.FUTURE && calendar) item { CalendarScreen(day,active,calendarMode,{ calendarMode = it }) { focusDay = it.toString() } }
                        if (project != null && project.description.isNotBlank()) item { Text(project.description,color = colors.onSurfaceVariant) }
                        val displayLate = page == Page.TODAY && today == day && late.isNotEmpty()
                        if (displayLate) {
                            item { Header(tr("Overdue", "عقب‌افتاده"),late.size,true) }
                            items(late,key = { it.id }, contentType = { "task" }) { task -> TaskLine(task,names[task.project_id],bySection[task.section_id]?.name,task.id in withReminder,today,false,{ draft = task },{ complete(task) }) }
                        }
                        if (project != null) {
                            val loose = byGroup[null].orEmpty()
                            if (loose.isNotEmpty()) item { Header(if (mySections.isEmpty()) tr("Tasks", "کارها") else tr("No section", "بدون سکشن"),loose.size) }
                            items(loose,key = { it.id }, contentType = { "task" }) { task -> TaskLine(task,project,null,task.id in withReminder,today,false,{ draft = task },{ complete(task) }) }
                            for (s in mySections.filter { !it.archived || showArchive }) {
                                val rows = byGroup[s.id].orEmpty()
                                item(key = "s:${s.id}") {
                                    SectionTitle(s,rows.size,s.id in folded,{
                                        folded = if (s.id in folded) folded - s.id else folded + s.id
                                    },{ initial = s.id; capture = false },{ sectionDraft = s to it },dao)
                                }
                                if (s.id !in folded) items(rows,key = { it.id }, contentType = { "task" }) { task -> TaskLine(task,project,null,task.id in withReminder,today,false,{ draft = task },{ complete(task) }) }
                            }
                            if (!project.is_archived) item {
                                TextButton({ sectionDraft = Section(project_id = project.id,name = "") to false },Modifier.testTag("addSection")) {
                                    Icon(Icons.Rounded.Add,null); Text(tr("Add section", "افزودن سکشن"))
                                }
                            }
                        } else if (list.isNotEmpty()) {
                            val groups = if (page == Page.FUTURE && !calendar) list.groupBy { it.due_date } else mapOf(null to list)
                            groups.forEach { (group,rows) ->
                                val heading = when {
                                    group != null -> LocalDate.parse(group).let { "${weekday(it)}  ·  ${shortDate(it,today)}" }
                                    page == Page.TODAY -> if (today == day) tr("Today’s tasks", "کارهای امروز") else tr("Daily plan", "برنامهٔ روز")
                                    page == Page.SEARCH -> tr("Results", "نتایج")
                                    else -> tr("Tasks", "کارها")
                                }
                                item { Header(heading, rows.size) }
                                items(rows,key = { it.id }, contentType = { "task" }) { task ->
                                    TaskLine(task,names[task.project_id],bySection[task.section_id]?.name,task.id in withReminder,today,page == Page.TRASH,{ if (page == Page.TRASH) trashItem = task else draft = task },{
                                        if (page == Page.TRASH) scope.launch { dao.trash(task.id,false); ctx.refreshAlerts() } else complete(task)
                                    })
                                }
                            }
                        } else item {
                            val message = when (page) {
                                Page.TRASH -> tr("Trash is empty", "سطل بازیابی خالی است")
                                Page.SEARCH -> tr("No matches", "چیزی پیدا نشد")
                                Page.FUTURE -> tr("Nothing scheduled for this period", "برنامه‌ای برای این بازه ندارید")
                                Page.FINISHED -> tr("No completed tasks yet", "هنوز کاری تکمیل نشده")
                                Page.INBOX -> tr("Inbox is empty", "ورودی خالی است")
                                Page.TODAY -> if (progress > 0) tr("All tasks for this day are done", "همهٔ کارهای این روز انجام شد") else if (today == day) tr("You’re free today", "امروز دستتان باز است") else tr("Nothing scheduled for this day", "برنامه‌ای برای این روز ندارید")
                                else -> tr("No tasks here yet", "هنوز کاری اینجا نیست")
                            }
                            QuietState(message, if (page in listOf(Page.TODAY,Page.INBOX,Page.PROJECTS,Page.ALL)) ({ capture = true }) else null)
                        }
                        if (page == Page.TODAY && today == day && index.unscheduled > 0) item {
                            TextButton({ go(Page.ALL) }) { Text(tr("${index.unscheduled} undated  ·  View all", "${index.unscheduled} کار بدون تاریخ  ·  مشاهدهٔ همه").faDigits()) }
                        }
                    }
                }
            }
            }
        }
    }
    // Keep the Android 11 dashboard menu in the activity window. Switching
    // the focused input channel during rapid navigation can strand events.
    if (inlineMenu && menu && !browse && page != Page.NOTES && !hasOverlay) {
        BackHandler { menu = false }
        LaunchedEffect(Unit) { menuFocus.requestFocus() }
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
            Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null,
                onClickLabel = tr("Dismiss menu", "بستن فهرست")) { menu = false })
            Surface(Modifier.align(Alignment.TopEnd).padding(top=56.dp,end=12.dp).widthIn(max=264.dp),
                shape=RoundedCornerShape(16.dp),shadowElevation=8.dp,tonalElevation=3.dp) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical=6.dp)) {
                    actions()
                }
            }
        }
    }
    if (guide) SpeechGuidePanel { guide = false }
    if (settings) SettingsPanel(dao,prefs) { settings = false }
    capture?.let { spoken ->
        val suggestionDay = when { page == Page.TODAY || (page == Page.FUTURE && calendar) -> day; page == Page.FUTURE -> today.plusDays(1); else -> null }
        QuickAdd(spoken,today,zone,suggestionDay,project?.id ?: projects.find { it.is_default && page != Page.INBOX }?.id,
            projects.filterNot { it.is_archived },aliases,active,sections,initial,prefs,{ capture = null; initial = null }, allProjects = projects, allTasks = all) { receipt ->
            val saved = receipt.rows
            capture = null
            initial = null
            val singleProject = saved.map { it.project }.distinct().singleOrNull()
            if (singleProject != null) { go(Page.PROJECTS); selected = singleProject }
            else if (saved.all { it.date == today }) go(Page.TODAY) else go(Page.ALL)
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                val destinations = saved.mapNotNull { it.project }.distinct().size
                val message = tr("Tasks saved: ${saved.size}", "${saved.size} کار ثبت شد") +
                    (if (destinations > 1) tr("  ·  Projects: $destinations", " · $destinations پروژه") else "") +
                    (if (receipt.created.isEmpty()) "" else tr("  ·  New: ${receipt.created.size}", " · ${receipt.created.size} پروژه ساخته شد"))
                if (snack.showSnackbar(message.faDigits(),tr("Undo", "برگردان"),duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                    database.undoCapture(receipt)
                    if (receipt.created.any { it.id == selected }) go(Page.TODAY)
                }
            }
        }
    }
    if (confirmEmptyTrash) {
        val trashedCount = filtered.size
        AlertDialog(
            onDismissRequest = { confirmEmptyTrash = false },
            title = { ExcludeWindowScrollCapture(); Text(tr("Empty trash?", "خالی کردن سطل بازیابی؟")) },
            text = { Text(tr("Permanently delete $trashedCount trashed task(s)? This cannot be undone.", "همهٔ $trashedCount کار داخل سطل بازیابی برای همیشه حذف شوند؟ این کار قابل بازگشت نیست.").faDigits()) },
            confirmButton = {
                TextButton({
                    confirmEmptyTrash = false
                    scope.launch {
                        dao.emptyTrash()
                        (ctx.applicationContext as? ProjectManagerApp)?.store?.compactStorage()
                        ctx.refreshAlerts()
                        snack.currentSnackbarData?.dismiss()
                        snack.showSnackbar(tr("Trash emptied", "سطل بازیابی خالی شد"),duration = SnackbarDuration.Short)
                    }
                },Modifier.testTag("confirmEmptyTrash")) { Text(tr("Delete permanently", "حذف دائمی"),color = colors.error) }
            },
            dismissButton = { TextButton({ confirmEmptyTrash = false }) { Text(tr("Cancel", "انصراف")) } }
        )
    }
    trashItem?.let { item ->
        AlertDialog(
            onDismissRequest = { trashItem = null },
            title = { ExcludeWindowScrollCapture(); Text(item.title,maxLines = 2,overflow = TextOverflow.Ellipsis) },
            text = { Text(tr("Restore this task or delete it permanently?", "این کار بازیابی شود یا برای همیشه حذف شود؟")) },
            confirmButton = {
                TextButton({
                    trashItem = null
                    scope.launch {
                        dao.deleteFromTrash(item.id)
                        ctx.refreshAlerts()
                        snack.currentSnackbarData?.dismiss()
                        snack.showSnackbar(tr("Task deleted permanently", "کار برای همیشه حذف شد"),duration = SnackbarDuration.Short)
                    }
                },Modifier.testTag("deleteTrashItem")) { Text(tr("Delete permanently", "حذف دائمی"),color = colors.error) }
            },
            dismissButton = {
                Row {
                    TextButton({ trashItem = null }) { Text(tr("Cancel", "انصراف")) }
                    TextButton({
                        trashItem = null
                        scope.launch { dao.trash(item.id,false); ctx.refreshAlerts() }
                    }) { Text(tr("Restore", "بازیابی")) }
                }
            }
        )
    }
    sectionDraft?.let { (row,copy) -> SectionDialog(row,copy,projects,dao) { sectionDraft = null } }
    draft?.let { key(it.id) { TaskEditor(it,projects,dao) { draft = null } } }
    projectDraft?.let { p -> ProjectEditor(p,projects,dao) { if (it) selected = null; projectDraft = null } }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.horizontalDividerItem() {
    item { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
}

@Composable
private fun Header(text: String,n: Int,late: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(top = 23.dp,bottom = 12.dp),verticalAlignment = Alignment.CenterVertically) {
        Text(text,fontWeight = FontWeight.Bold,color = if (late) MaterialTheme.colorScheme.primary else LocalContentColor.current)
        Text(n.toString().faDigits(),Modifier.padding(horizontal = 10.dp),fontSize = 13.sp,color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun TaskLine(task: Task,owner: Project?,section: String?,alarm: Boolean,today: LocalDate,restore: Boolean,edit: () -> Unit,toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ink = when (task.priority) { "urgent" -> colors.primary; "high" -> Color(0xFFD48026); "normal" -> Color(0xFF4482CE); else -> colors.outline }
    Row(Modifier.fillMaxWidth().clickable(onClick = edit).heightIn(min = 66.dp),verticalAlignment = Alignment.CenterVertically) {
        IconButton(toggle) {
            if (restore) Icon(Icons.Rounded.Restore,tr("Restore", "بازیابی"))
            else if (task.is_completed) Icon(Icons.Rounded.CheckCircle,tr("Reopen", "بازگشایی"),tint = colors.secondary)
            else Icon(Icons.Rounded.RadioButtonUnchecked,tr("Complete", "تکمیل"),tint = ink)
        }
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(task.title, textDecoration = if (task.is_completed) TextDecoration.LineThrough else null,color = if (task.is_completed) colors.onSurfaceVariant else colors.onSurface)
            if (task.description.isNotBlank() && task.source_type != "voice") Text(task.description, maxLines = 1,overflow = TextOverflow.Ellipsis,fontSize = 13.sp,color = colors.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                task.due_date?.let { date ->
                    val day = LocalDate.parse(date)
                    val tint = when { day < today && !task.is_completed -> colors.primary; day == today -> colors.secondary; else -> colors.onSurfaceVariant }
                    Icon(Icons.Rounded.CalendarToday,null,Modifier.size(13.dp),tint = tint)
                    Text(shortDate(day,today) + (task.due_time?.let { tr(", ${it.faDigits()}", "، ${it.faDigits()}") } ?: ""),color = tint,fontSize = 12.sp)
                }
                if (alarm) Icon(Icons.Rounded.NotificationsNone,tr("Has reminder", "دارای یادآور"),Modifier.size(15.dp),tint = colors.onSurfaceVariant)
                if (task.recurrence_rule != null) Icon(Icons.Rounded.Repeat,tr("Repeats", "تکرارشونده"),Modifier.size(15.dp),tint = colors.secondary)
                Spacer(Modifier.weight(1f))
                Text(listOfNotNull(owner?.displayName ?: tr("Inbox", "ورودی"),section).joinToString(" / "),Modifier.widthIn(max = 140.dp),overflow = TextOverflow.Ellipsis,maxLines = 1,fontSize = 12.sp,color = colors.onSurfaceVariant)
                Icon(if (owner != null) Icons.Rounded.Tag else Icons.Rounded.Inbox,null,Modifier.size(15.dp),tint = if (owner != null) palette[owner.color] else colors.onSurfaceVariant)
            }
        }
    }
    HorizontalDivider(Modifier.padding(start = 48.dp),color = colors.outlineVariant)
}

@Composable
private fun WeekStrip(today: LocalDate,selected: LocalDate,days: Set<String?>,onClick: (LocalDate)->Unit) {
    val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.SATURDAY))
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp,vertical = 10.dp)) {
        listOf(tr("Sa", "ش"),tr("Su", "ی"),tr("Mo", "د"),tr("Tu", "س"),tr("We", "چ"),tr("Th", "پ"),tr("Fr", "ج")).forEachIndexed { i,label ->
            val date = start.plusDays(i.toLong())
            val chosen = date == selected
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable { onClick(date) }.padding(vertical = 4.dp),horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label,fontSize = 12.sp,color = if (date == today) colors.primary else colors.onSurfaceVariant)
                Box(Modifier.size(36.dp).background(if (chosen) colors.primary else Color.Transparent,CircleShape),contentAlignment = Alignment.Center) {
                    Text(SolarDate.from(date).day.toString().faDigits(),fontWeight = FontWeight.Bold,color = if (chosen) colors.onPrimary else if (date == today) colors.primary else colors.onSurface)
                }
                Spacer(Modifier.height(3.dp))
                Box(Modifier.size(5.dp).background(if (date.toString() in days) colors.primary else Color.Transparent,CircleShape))
            }
        }
    }
    HorizontalDivider(color = colors.outlineVariant)
}

@Composable
private fun QuietState(message: String,speak: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(top = 42.dp,bottom = 18.dp),horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(202.dp,126.dp)) {
            val u = size.width/202
            fun pt(x: Int,y: Int) = Offset(x*u,y*u)
            drawCircle(Color(0xFFFFE2CB),40*u,pt(106,66))
            drawCircle(Color(0xFFFF946D),19*u,pt(116,61))
            drawPath(Path().apply { moveTo(13*u,96*u); cubicTo(58*u,48*u,78*u,68*u,157*u,103*u); close() },Color(0xFFB1D8C9))
            drawPath(Path().apply { moveTo(39*u,104*u); cubicTo(133*u,106*u,120*u,54*u,194*u,96*u); quadraticBezierTo(140*u,115*u,39*u,104*u) },Color(0xFF4D9989))
            drawPath(Path().apply { moveTo(25*u,60*u); cubicTo(2*u,4*u,92*u,55*u,61*u,60*u); cubicTo(39*u,63*u,49*u,30*u,127*u,31*u) },Color(0xFFA77667),style = Stroke(1.5f*u,pathEffect = PathEffect.dashPathEffect(floatArrayOf(4*u,4*u))))
            drawPath(Path().apply { moveTo(111*u,24*u);lineTo(167*u,8*u);lineTo(143*u,45*u);lineTo(135*u,31*u);close() },Color(0xFFEA5844))
            drawPath(Path().apply { moveTo(135*u,31*u);lineTo(167*u,8*u);lineTo(130*u,29*u);lineTo(130*u,41*u);close() },Color(0xFFA23C30))
        }
        Text(message,fontWeight = FontWeight.Bold,fontSize = 18.sp,textAlign = TextAlign.Center)
        if (speak != null) {
            Text(tr("Speak your tasks or type with +", "کارها را بگویید یا با + بنویسید"),Modifier.padding(top = 6.dp),color = MaterialTheme.colorScheme.onSurfaceVariant,fontSize = 14.sp)
            TextButton(speak) { Icon(Icons.Rounded.MicNone,null,Modifier.size(21.dp)); Spacer(Modifier.width(5.dp)); Text(tr("Start with voice", "شروع با صدا")) }
        }
    }
}
