package ir.avayekar

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dagger.hilt.android.AndroidEntryPoint
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var store: Store
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val font = FontFamily(Font("fonts/Vazirmatn-Regular.ttf", assets))
        setContent {
            val rows by remember { store.records().preferences() }.collectAsState(emptyList())
            val prefs = rows.associate { it.key to it.value }
            val dark = when (prefs["theme"]) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
            val colors = if (dark) darkColorScheme(primary = Color(0xFF8FE4CD), background = Color(0xFF111B1C), surface = Color(0xFF1C292A))
                else lightColorScheme(primary = Color(0xFF006956), onPrimary = Color.White, primaryContainer = Color(0xFFD9F4EC),
                    secondaryContainer = Color(0xFFC9F3E7), onSecondaryContainer = Color(0xFF00493D),
                    background = Color(0xFFF4F7F6), surface = Color.White, onSurface = Color(0xFF172F32))
            val t = Typography()
            val type = Typography(bodyLarge = t.bodyLarge.copy(fontFamily = font), bodyMedium = t.bodyMedium.copy(fontFamily = font),
                bodySmall = t.bodySmall.copy(fontFamily = font), labelLarge = t.labelLarge.copy(fontFamily = font),
                labelMedium = t.labelMedium.copy(fontFamily = font), labelSmall = t.labelSmall.copy(fontFamily = font),
                titleMedium = t.titleMedium.copy(fontFamily = font), titleLarge = t.titleLarge.copy(fontFamily = font),
                headlineSmall = t.headlineSmall.copy(fontFamily = font))
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = colors, typography = type) { Dashboard(store.records(), prefs) }
            }
        }
    }
}

val palette = listOf(0xFF00866C, 0xFF7563BB, 0xFFD47545, 0xFF3678BA, 0xFFC04D75).map { Color(it) }
val priorities = linkedMapOf("none" to "بدون اولویت", "low" to "پایین", "normal" to "عادی", "high" to "بالا", "urgent" to "فوری")
private val tabs = listOf("خانه", "امروز", "ورودی", "پروژه‌ها")
private val symbols = listOf(Icons.Default.Home, Icons.Default.DateRange, Icons.Default.List, Icons.Default.Star)

@Composable
fun Dashboard(dao: Records, prefs: Map<String,String>) {
    val projects by remember(dao) { dao.projects() }.collectAsState(emptyList())
    val all by remember(dao) { dao.tasksIncludingTrash() }.collectAsState(emptyList())
    val zone = ZoneId.of(prefs["timezone"] ?: "Asia/Tehran")
    val today by produceState(LocalDate.now(zone),zone) {
        value = LocalDate.now(zone)
        while (true) { delay(30_000); value = LocalDate.now(zone) }
    }
    val iso = today.toString()
    var calendar by rememberSaveable { mutableStateOf(iso) }
    val active = all.filter { it.deleted_at == null }
    val due = active.filter { it.due_date == iso }
    val late = active.filter { !it.is_completed && it.due_date != null && it.due_date < iso }
    var backupOpen by rememberSaveable { mutableStateOf(false) }
    var voiceOpen by rememberSaveable { mutableStateOf(false) }
    var screen by rememberSaveable { mutableIntStateOf(0) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var projectDraft by remember { mutableStateOf<Project?>(null) }
    var draft by remember { mutableStateOf<Task?>(null) }
    val project = projects.find { it.id == selected }
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    fun write(action: suspend () -> Unit) {
        scope.launch {
            try { action() } catch (_: android.database.SQLException) { snack.showSnackbar("تغییر ذخیره نشد. دوباره تلاش کنید.") }
        }
    }
    fun go(page: Int) { screen = page; selected = null; search = ""; searching = false }
    BackHandler(screen != 0 || searching) {
        when { searching -> { searching = false; search = "" }; selected != null -> selected = null; else -> go(0) }
    }
    val title = project?.name ?: tabs.getOrNull(screen) ?: if (screen == 5) "تقویم" else "سطل بازیابی"
    val tasks = when (screen) {
        1 -> late + due
        2 -> active.filter { it.project_id == null || it.due_date == null }
        3 -> active.filter { it.project_id == selected }
        5 -> active.filter { it.due_date == calendar }
        4 -> all.filter { it.deleted_at != null }
        else -> active
    }.filter { Persian.key(it.title + " " + it.description).contains(Persian.key(search)) }
    val colors = MaterialTheme.colorScheme
    Scaffold(snackbarHost = { SnackbarHost(snack) }, bottomBar = {
        NavigationBar(containerColor = colors.surface) {
            tabs.forEachIndexed { index, name ->
                if (index == 2) FilledIconButton(onClick = { voiceOpen = true }, modifier = Modifier.size(58.dp)) {
                    Mic(Modifier.size(30.dp), colors.onPrimary)
                }
                NavigationBarItem(selected = index == screen, onClick = { go(index) },
                    icon = { Icon(symbols[index], name) }, label = { Text(name) })
            }
        }
    }, floatingActionButton = {
        if (screen != 4) {
            val createProject = screen == 3 && project == null
            ExtendedFloatingActionButton(modifier = Modifier.testTag(if (createProject) "newProject" else "newTask"), containerColor = colors.primary, contentColor = colors.onPrimary,
                text = { Text(if (createProject) "پروژهٔ جدید" else "کار جدید") },
                icon = { Icon(Icons.Default.Add, null) }, onClick = {
                    if (createProject) projectDraft = Project() else draft = Task(
                        timezone = zone.id, project_id = selected ?: projects.find { it.is_default && screen != 2 }?.id,
                        due_date = when (screen) { 1 -> iso; 5 -> calendar; else -> null })
                })
        }
    }) { insets ->
        Column(Modifier.padding(insets).fillMaxSize().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().height(72.dp), verticalAlignment = Alignment.CenterVertically) {
                if (screen == 0) {
                    val ink = colors.primary
                    Canvas(Modifier.size(36.dp)) {
                        listOf(0.26f, 0.58f, 0.94f, 0.44f, 0.7f, 0.28f).forEachIndexed { i, h ->
                            val x = size.width * (i + 0.5f) / 6
                            drawLine(ink, Offset(x, center.y * (1-h)), Offset(x, center.y * (1+h)), 3.dp.toPx(), StrokeCap.Round)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                } else if (selected != null || screen >= 4) {
                    IconButton(onClick = { go(if (selected == null) 0 else 3) }) { Icon(Icons.Default.Close, "بازگشت") }
                }
                Text(if (screen == 0) "آوای کار" else title, Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (project != null) IconButton(onClick = { projectDraft = project }) { Icon(Icons.Default.Edit, "ویرایش پروژه") }
                if (screen != 3 || project != null) IconButton(onClick = { searching = !searching; search = "" }) {
                    Icon(if (searching) Icons.Default.Close else Icons.Default.Search, "جست‌وجو")
                }
                if (screen == 0) IconButton(onClick = { calendar = iso; go(5) }) { Icon(Icons.Default.DateRange, "تقویم شمسی") }
                if (screen == 0) IconButton(onClick = { backupOpen = true }) { Icon(Icons.Default.Settings, "تنظیمات و پشتیبان‌گیری") }
                if (screen == 0) IconButton(onClick = { go(4) }) { Icon(Icons.Default.Delete, "سطل بازیابی") }
            }
            if (searching) OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), label = { Text("جست‌وجوی کارها") }, singleLine = true)
            key(screen, selected) {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(top = 8.dp, bottom = 100.dp)) {
                    if (screen == 5) item { CalendarScreen(LocalDate.parse(calendar), active) { calendar = it.toString() } }
                    if (screen == 0 && !searching) {
                        if (!prefs["name"].isNullOrBlank()) item { Text("سلام، ${prefs["name"]}",fontSize = 18.sp) }
                        item { Overview(today, due, late.size, projects.count { !it.is_archived }) { go(1) } }
                        item { Heading("همهٔ کارها", active.size) }
                    }
                    if (screen == 3 && project == null) {
                        if (projects.isEmpty()) item { Empty("اولین پروژه را با دکمهٔ «پروژهٔ جدید» بسازید.") }
                        listOf(false, true).forEach { archive ->
                            val group = projects.filter { it.is_archived == archive }
                            if (group.isNotEmpty()) item { Heading(if (archive) "بایگانی" else "پروژه‌های فعال", group.size) }
                            items(group, key = { it.id }) { p ->
                                ProjectCard(p, active.filter { it.project_id == p.id }) { selected = p.id }
                            }
                        }
                    } else {
                        if (project != null) item { ProjectCard(project, active.filter { it.project_id == project.id }) { projectDraft = project } }
                        if (tasks.isEmpty()) item { Empty(if (search.isNotBlank()) "کاری با این عبارت پیدا نشد." else when (screen) {
                            4 -> "سطل بازیابی خالی است."
                            1 -> "برای امروز کاری باقی نمانده است."
                            else -> "برای شروع، «کار جدید» را بزنید."
                        }) }
                        items(tasks, key = { it.id }) { task ->
                            if (screen == 1 && task == tasks.firstOrNull { (it.due_date == iso) == (task.due_date == iso) }) {
                                Heading(if (task.due_date == iso) "امروز" else "عقب‌افتاده", if (task.due_date == iso) due.size else late.size)
                            }
                            val owner = projects.find { it.id == task.project_id }
                            Surface(onClick = { if (screen != 4) draft = task }, shape = RoundedCornerShape(18.dp)) {
                                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (screen == 4) TextButton(onClick = { write { dao.trash(task.id, false) } }) { Text("بازیابی") }
                                    else Checkbox(task.is_completed, { write { dao.setCompleted(task.id, it) } })
                                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                        Text(task.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                            color = if (task.is_completed) colors.onSurfaceVariant else colors.onSurface)
                                        val line = listOfNotNull(owner?.name, task.due_date?.let { SolarDate.from(LocalDate.parse(it)).display() },
                                            task.due_time?.faDigits(), priorities[task.priority]?.takeUnless { task.priority == "none" }).joinToString("  ·  ")
                                        if (line.isNotEmpty()) Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp,
                                            color = if (task in late) colors.error else colors.onSurfaceVariant)
                                    }
                                    owner?.let { Box(Modifier.padding(8.dp).size(10.dp).background(palette[it.color], CircleShape)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (backupOpen) SettingsPanel(dao,prefs) { backupOpen = false }
    if (voiceOpen) VoicePanel { voiceOpen = false }
    draft?.let { item -> TaskEditor(item, projects, dao) { draft = null } }
    projectDraft?.let { p -> ProjectEditor(p, projects, dao) { if (it) selected = null; projectDraft = null } }
}

@Composable
private fun Heading(text: String, count: Int) {
    Text("$text   ${count.toString().faDigits()}", Modifier.padding(top = 10.dp, bottom = 4.dp), fontWeight = FontWeight.Bold)
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 46.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Overview(today: LocalDate, due: List<Task>, overdue: Int, projects: Int, open: () -> Unit) {
    val done = due.count { it.is_completed }
    val mint = Color(0xFFACF4D2)
    Surface(onClick = open, color = Color(0xFF103F40), contentColor = Color.White, shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.fillMaxWidth().padding(22.dp)) {
            Text("${RelativeDates.days[today.dayOfWeek.value - 1]}، ${SolarDate.from(today).display()}", color = mint, fontSize = 14.sp)
            Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("کارهای امروز", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                    Text("${due.size - done} کار باقی مانده".faDigits(), fontSize = 14.sp)
                }
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(progress = { if (due.isEmpty()) 0f else done.toFloat()/due.size },
                        modifier = Modifier.size(76.dp), color = mint, trackColor = Color(0xFF3A6260), strokeWidth = 7.dp)
                    Text("$done از ${due.size}".faDigits())
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = 0.18f))
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("$overdue عقب‌افتاده".faDigits(), color = if (overdue > 0) Color(0xFFFFC6A9) else mint)
                Text("$projects پروژهٔ فعال".faDigits())
            }
        }
    }
}

@Composable
private fun ProjectCard(project: Project, tasks: List<Task>, click: () -> Unit) {
    val done = tasks.count { it.is_completed }
    val fraction = if (tasks.isEmpty()) 0f else done.toFloat()/tasks.size
    val color = palette[project.color]
    Surface(onClick = click, shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp).background(color, CircleShape))
                Text(project.name, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
                Text("${(fraction * 100).toInt()}٪".faDigits())
            }
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = color)
            Text("${tasks.size - done} باز  ·  $done تکمیل‌شده".faDigits(), fontSize = 13.sp)
            if (project.description.isNotBlank()) Text(project.description, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
