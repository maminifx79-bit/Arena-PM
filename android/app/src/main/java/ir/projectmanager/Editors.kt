package ir.projectmanager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private class TrackballThrottledCallback(
    private val delegate: android.view.Window.Callback,
) : android.view.Window.Callback by delegate {
    private var lastTrackballAt = 0L

    override fun dispatchTrackballEvent(event: android.view.MotionEvent): Boolean {
        if (event.isFromSource(android.view.InputDevice.SOURCE_TRACKBALL) &&
            event.actionMasked == android.view.MotionEvent.ACTION_MOVE
        ) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastTrackballAt < android.view.ViewConfiguration.getKeyRepeatDelay()) {
                return true
            }
            lastTrackballAt = now
        }
        return delegate.dispatchTrackballEvent(event)
    }
}

@Composable
internal fun ExcludeWindowScrollCapture() {
    val view = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        var current: android.view.View? = view
        while (current != null) {
            if (android.os.Build.VERSION.SDK_INT in 31..35) {
                val hint = android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE or
                    android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS
                if (current.scrollCaptureHint != hint) current.scrollCaptureHint = hint
            }
            val p = current.parent
            if (p is androidx.compose.ui.window.DialogWindowProvider) {
                val w = p.window
                if (android.os.Build.VERSION.SDK_INT in 31..35) {
                    val hint = android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE or
                        android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS
                    if (w.decorView.scrollCaptureHint != hint) w.decorView.scrollCaptureHint = hint
                }
                val cb = w.callback
                if (cb != null && cb !is TrackballThrottledCallback) {
                    w.callback = TrackballThrottledCallback(cb)
                }
            }
            current = p as? android.view.View
        }
        if (android.os.Build.VERSION.SDK_INT in 31..35) {
            val hint = android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE or
                android.view.View.SCROLL_CAPTURE_HINT_EXCLUDE_DESCENDANTS
            if (view.rootView.scrollCaptureHint != hint) view.rootView.scrollCaptureHint = hint
        }
    }
}

@Composable
private fun Form(title: String, enabled: Boolean, close: (Boolean) -> Unit, persist: suspend (Boolean) -> Unit,
                 deletion: (@Composable () -> Unit)?, fields: @Composable ColumnScope.() -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    fun submit(remove: Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                persist(remove)
                (ctx.applicationContext as? ProjectManagerApp)?.requestAlertRefresh()
                close(remove)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: StaleTask) {
                error = tr("This task has changed. Close and reopen it to see the latest version.", "کار تغییر کرده است. برای دیدن تازه‌ترین وضعیت، آن را ببندید و دوباره باز کنید.")
            } catch (_: Exception) {
                error = tr("Could not save. Check your entries.", "ذخیره نشد. داده‌ها را بررسی کنید.")
            } finally {
                saving = false
                confirming = false
            }
        }
    }
    BackHandler(enabled = !saving && !confirming) { close(false) }
    FullscreenOverlay {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
                Row(Modifier.height(66.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ close(false) }, enabled = !saving) { Icon(Icons.Default.Close, tr("Cancel", "لغو")) }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Button({ submit(false) }, enabled = enabled && !saving) { Text(tr("Save", "ذخیره")) }
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    fields()
                    if (deletion != null) TextButton({ confirming = true }, enabled = !saving) {
                        Text(tr("Delete", "حذف"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if (confirming && deletion != null) AlertDialog(onDismissRequest = { confirming = false },
            title = { ExcludeWindowScrollCapture(); Text(tr("Delete this item?", "حذف را تأیید می‌کنید؟")) }, text = deletion,
            confirmButton = { TextButton({ submit(true) }, enabled = !saving) { Text(tr("Confirm deletion", "تأیید حذف")) } },
            dismissButton = { TextButton({ confirming = false }) { Text(tr("Cancel", "انصراف")) } })
    }
}

@Composable
fun Field(label: String, value: String, single: Boolean = true, change: (String) -> Unit) {
    EditorOutline(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = single)
}

@Composable
fun Choice(label: String, value: String, options: Map<String, String>, choose: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val inlineMenu = android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.R
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box {
            OutlinedButton(onClick = { visible = if (inlineMenu) !visible else true }, modifier = Modifier.fillMaxWidth()) {
                Text("$label: ${options[value].orEmpty()}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ArrowDropDown, label)
            }
            if (!inlineMenu) {
                DropdownMenu(visible, { visible = false }) {
                    options.forEach { (id, name) ->
                        DropdownMenuItem(text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = { choose(id); visible = false })
                    }
                }
            }
        }
        if (inlineMenu && visible) {
            Surface(
                Modifier.fillMaxWidth(),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    options.forEach { (id, name) ->
                        DropdownMenuItem(text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            onClick = { choose(id); visible = false })
                    }
                }
            }
        }
    }
}

private fun split(value: String) = value.split('،', ',', '\n').map(String::trim).filter(String::isNotBlank)

@Composable
fun ProjectEditor(original: Project, projects: List<Project>, dao: Records, close: (Boolean) -> Unit) {
    val existing = projects.any { it.id == original.id }
    var p by remember { mutableStateOf(original) }
    var names by remember { mutableStateOf("") }
    var keywords by remember { mutableStateOf("") }
    var destination by remember { mutableStateOf("") }
    var ready by remember { mutableStateOf(!existing) }
    LaunchedEffect(original.id) {
        val aliases = dao.aliases(original.id)
        names = aliases.filter { it.kind == "alias" }.joinToString(tr(", ", "، ")) { it.alias }
        keywords = aliases.filter { it.kind == "keyword" }.joinToString(tr(", ", "، ")) { it.alias }
        ready = true
    }
    Form(if (existing) tr("Edit project", "ویرایش پروژه") else tr("New project", "پروژهٔ جدید"), ready && p.name.isNotBlank(), close, persist = { remove ->
        if (remove) dao.removeProject(p.id, destination.ifEmpty { null }) else {
            fun aliases(value: String, kind: String) = split(value).map {
                Alias(project_id = p.id, alias = it, normalized_key = Persian.key(it), kind = kind)
            }
            dao.saveProject(p, aliases(names, "alias") + aliases(keywords, "keyword"))
        }
    }, deletion = if (!existing) null else ({
        val others = projects.filter { it.id != p.id && !it.is_archived }
        Column {
            Text(tr("What should happen to this project’s tasks?", "پس از حذف پروژه با کارهای آن چه کنیم؟"))
            Choice(tr("Tasks", "کارها"), destination, mapOf("" to tr("Move to trash", "انتقال به سطل بازیابی")) + others.associate { it.id to tr("Move to ${it.displayName}", "انتقال به ${it.name}") }) { destination = it }
        }
    })) {
        Field(tr("Project name", "نام پروژه"), p.displayName) { p = p.copy(name = it, icon = if (p.icon == "starter") "folder" else p.icon) }
        Field(tr("Description", "توضیحات"), p.description, false) { p = p.copy(description = it) }
        Text(tr("Project color", "رنگ پروژه"))
        Row {
            palette.forEachIndexed { i, color ->
                IconButton({ p = p.copy(color = i) }) {
                    Box(Modifier.size(32.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                        if (p.color == i) Icon(Icons.Default.Check, tr("Selected color", "رنگ انتخاب‌شده"), tint = Color.White)
                    }
                }
            }
        }
        if (ready) {
            Field(tr("Other names, separated by commas", "نام‌های دیگر با ویرگول"), names) { names = it }
            Field(tr("Keywords, separated by commas", "کلمات کلیدی با ویرگول"), keywords) { keywords = it }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(p.is_default && !p.is_archived, { p = p.copy(is_default = it) }, enabled = !p.is_archived)
            Text(tr("Default project", "پروژهٔ پیش‌فرض"))
        }
        if (existing) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(p.is_archived, { p = p.copy(is_archived = it) })
            Text(tr("Archive project", "بایگانی پروژه"))
        }
    }
}

@Composable
fun TaskEditor(original: Task, projects: List<Project>, dao: Records, close: () -> Unit) {
    var t by remember { mutableStateOf(original) }
    val sections by remember(dao) { dao.sections() }.collectAsState(emptyList())
    var fallback by remember { mutableStateOf(LocalTime.of(9,0)) }
    var defaultOffset by remember { mutableStateOf("") }
    var offsetText by remember { mutableStateOf("") }
    val offsets = offsetText.replace('-', '−').let(Persian::normalize).replace('−','-').split(' ', ',').filter { it.isNotBlank() }
    var repeat by remember { mutableStateOf(original.recurrence_rule.orEmpty()) }
    var tags by remember { mutableStateOf("") }
    var children by remember { mutableStateOf(listOf<Subtask>()) }
    var existing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(t.due_date?.let { SolarDate.from(java.time.LocalDate.parse(it)).numeric().faDigits() }.orEmpty()) }
    var time by remember { mutableStateOf(t.due_time.orEmpty().faDigits()) }
    val day = SolarDate.parse(date)
    val hour = runCatching { LocalTime.parse(Persian.normalize(time)) }.getOrNull()
    val dateError = date.isNotBlank() && day == null
    val timeError = time.isNotBlank() && (day == null || hour == null || time.trim().length != 5)
    LaunchedEffect(original.id) {
        existing = dao.task(original.id) != null
        val prefs = listOf("clock.default","automatic","alsoDue").associateWith { dao.setting(it).orEmpty() }.filterValues(String::isNotBlank)
        fallback = DayParts.clock(prefs,"default")
        defaultOffset = DayParts.offsets(prefs,emptyList()).joinToString(",")
        children = dao.steps(original.id)
        offsetText = dao.reminders(original.id).mapNotNull { it.offset_minutes }.joinToString(",")
        tags = dao.labels(original.id).joinToString(tr(", ", "، "))
        ready = true
    }
    LaunchedEffect(day,ready) {
        if (ready && day != null && day.toString() != original.due_date && time.isBlank()) {
            val now = java.time.ZonedDateTime.now(ZoneId.of(t.timezone))
            time = DayParts.fallback(day,now.toLocalDate(),now.toLocalTime(),fallback).toString().faDigits()
            offsetText = defaultOffset
        }
    }
    Form(if (existing) tr("Edit task", "ویرایش کار") else tr("New task", "کار جدید"), ready && t.title.isNotBlank() && !dateError && !timeError && (repeat.isBlank() || day != null) &&
            (offsets.isEmpty() || (hour != null && offsets.all { (it.toIntOrNull() ?: Int.MAX_VALUE) in -525600..525600 })),
        { close() }, persist = { remove ->
            if (remove) dao.commitEditor(original,null,emptyList(),emptyList(),emptyList()) else {
                val utc = if (day != null && hour != null) day.atTime(hour).atZone(ZoneId.of(t.timezone)).toInstant().toEpochMilli() else null
                dao.commitEditor(original,t.copy(due_date = day?.toString(), due_time = hour?.toString(), due_at_utc = utc,
                    recurrence_rule = repeat.ifBlank { null }, series_id = if (repeat.isBlank()) null else t.series_id ?: newId(),
                    occurrence_date = if (repeat.isBlank()) null else day.toString()), children, split(tags), offsets.map { it.toInt() })
                if (!t.project_id.isNullOrBlank() && (t.project_id != original.project_id || t.title != original.title)) {
                    runCatching {
                        val existingProj = dao.setting(AdaptiveMemory.KEY_PROJECTS).orEmpty()
                        val updatedProj = AdaptiveMemory.learnProjectKeywords(existingProj, t.title, t.project_id)
                        if (updatedProj != existingProj) dao.storeSettings(listOf(Setting(AdaptiveMemory.KEY_PROJECTS, updatedProj)))
                    }
                }
            }
        }, deletion = if (!existing) null else ({ Text(tr("This task will be moved to trash.", "این کار به سطل بازیابی منتقل می‌شود.")) })) {
        Field(tr("Task title", "عنوان کار"), t.title) { t = t.copy(title = it) }
        Field(tr("Description", "توضیحات"), t.description, false) { t = t.copy(description = it) }
        val available = projects.filter { !it.is_archived || it.id == original.project_id }
        Choice(tr("Project", "پروژه"), t.project_id.orEmpty(), mapOf("" to tr("No project", "بدون پروژه")) + available.associate { it.id to it.displayName }) {
            t = t.copy(project_id = it.ifEmpty { null },section_id = null)
        }
        SectionChoice(sections,t.project_id,t.section_id) { t = t.copy(section_id = it) }
        Field(tr("Solar Hijri date, e.g. 1405/09/22", "تاریخ شمسی، مانند ۱۴۰۵/۰۹/۲۲"), date) { date = it }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((delta,label) in listOf(0L to tr("Today", "امروز"),1L to tr("Tomorrow", "فردا"),7L to tr("In one week", "یک هفته بعد"))) {
                TextButton({
                    val target = java.time.LocalDate.now(ZoneId.of(t.timezone)).plusDays(delta)
                    date = SolarDate.from(target).numeric().faDigits()
                },Modifier.testTag("shiftDay$delta")) { Text(label) }
            }
        }
        if (dateError) Text(tr("Enter a valid Solar Hijri date.", "تاریخ شمسی معتبر وارد کنید."), color = MaterialTheme.colorScheme.error)
        Field(tr("Time, e.g. 16:30", "ساعت، مانند ۱۶:۳۰"), time) {
            if (time.isBlank() && it.isNotBlank() && offsetText.isBlank()) offsetText = defaultOffset
            if (it.isBlank()) offsetText = ""
            time = it
        }
        if (timeError) Text(tr("Enter a date and time in 24-hour format.", "تاریخ و ساعت ۲۴ ساعته لازم است."), color = MaterialTheme.colorScheme.error)
        if (ready && hour != null) {
            val presets = linkedMapOf("" to tr("Off", "خاموش"),"0" to tr("At due time", "سر موعد"),"-10" to tr("10 minutes before", "۱۰ دقیقه قبل"),"-30" to tr("30 minutes before", "نیم ساعت قبل"),"-60" to tr("1 hour before", "یک ساعت قبل"),"-1440" to tr("1 day before", "یک روز قبل"),"-30,0" to tr("30 minutes before and at due time", "نیم ساعت قبل و سر موعد"))
            var custom by remember { mutableStateOf(offsetText !in presets) }
            Choice(tr("Reminder", "یادآور"),if (custom) "custom" else offsetText,presets + ("custom" to tr("Custom times", "زمان‌های دلخواه"))) {
                custom = it == "custom"
                if (!custom) offsetText = it
            }
            if (custom) Field(tr("Reminder offsets in minutes, e.g. -30,0", "یادآوری به دقیقه، مثلاً ‎-۳۰,۰"), offsetText) { offsetText = it }
        }
        if (offsetText.isNotBlank()) {
            if (offsetText.contains(',')) Text(tr("Negative values mean before the due time. Separate multiple reminders with commas. A date and time are required.", "عدد منفی یعنی پیش از موعد. برای چند یادآور از ویرگول استفاده کنید. تاریخ و ساعت الزامی است."))
            ReminderAccess()
        }
        if (day != null) {
            val byDay = Recurrence.weekday(day)
            val solar = SolarDate.from(day)
            val options = linkedMapOf(
                "" to tr("Never", "بدون تکرار"),
                "FREQ=DAILY" to tr("Daily", "روزانه"),
                "FREQ=WEEKLY;BYDAY=$byDay" to tr("Every week", "هر هفته"),
                "FREQ=WEEKLY;INTERVAL=2;BYDAY=$byDay" to tr("Every two weeks", "هر دو هفته"),
                "FREQ=MONTHLY;BYMONTHDAY=${solar.day};X-CAL=SOLAR" to tr("Monthly (Solar)", "ماهانه (شمسی)"),
                "FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR" to tr("Last day of Solar month", "آخر هر ماه (شمسی)"),
                "FREQ=YEARLY;X-CAL=SOLAR" to tr("Yearly (Solar)", "سالانه (شمسی)"),
                "FREQ=MONTHLY;BYMONTHDAY=${day.dayOfMonth}" to tr("Monthly (Gregorian)", "ماهانه (میلادی)"),
                "FREQ=YEARLY" to tr("Yearly (Gregorian)", "سالانه (میلادی)"),
            )
            if (repeat.isNotBlank()) options.putIfAbsent(repeat, Recurrence.describe(repeat))
            Choice(tr("Repeat", "تکرار"), repeat, options) { repeat = it }
        } else if (repeat.isNotEmpty()) TextButton({ repeat = "" }) { Text(tr("Stop repeating", "حذف تکرار")) }
        Choice(tr("Priority", "اولویت"), t.priority, priorities) { t = t.copy(priority = it) }
        val states = mapOf("INBOX" to tr("Automatic", "خودکار"), "NEXT" to tr("Next", "بعدی"), "IN_PROGRESS" to tr("In progress", "در حال انجام"), "WAITING" to tr("Waiting", "در انتظار"), "COMPLETED" to tr("Completed", "تکمیل‌شده"), "ARCHIVED" to tr("Archived", "بایگانی‌شده"))
        Choice(tr("Status", "وضعیت"), t.status, states) { t = t.copy(status = it, is_completed = it == "COMPLETED") }
        if (ready) {
            Field(tr("Tags, separated by commas", "برچسب‌ها با ویرگول"), tags) { tags = it }
            children.forEachIndexed { index, child ->
                key(child.id) {
                    fun update(item: Subtask) { children = children.toMutableList().apply { set(index, item) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(child.is_completed, { update(child.copy(is_completed = it)) })
                        EditorOutline(child.title, { update(child.copy(title = it)) }, Modifier.weight(1f), label = { Text(tr("Subtask", "زیرکار")) })
                        IconButton({ children = children - child }) { Icon(Icons.Default.Delete, tr("Delete subtask", "حذف زیرکار")) }
                    }
                }
            }
            TextButton({ children = children + Subtask(task_id = t.id, title = "", position = children.size) }) { Text(tr("Add subtask", "افزودن زیرکار")) }
            if (children.isNotEmpty() && children.all { it.is_completed } && !t.is_completed) {
                TextButton({ t = t.copy(status = "COMPLETED", is_completed = true) }) { Text(tr("All subtasks are done. Complete this task too?", "همهٔ زیرکارها انجام شدند؛ کار هم تکمیل شود؟")) }
            }
        }
    }
}

internal data class ReminderPermissions(
    val allowed: Boolean,
    val exact: Boolean,
    val blocked: List<android.app.NotificationChannel>,
    val hasMic: Boolean,
    val missing: List<String>,
    val ignoringBattery: Boolean = true,
)

@Composable
internal fun reminderResumeRevision(): Int {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var resume by remember(ctx) { mutableIntStateOf(0) }
    DisposableEffect(ctx) {
        val lifecycle = (ctx as? androidx.activity.ComponentActivity)?.lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _,event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resume++
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    return resume
}

// Binder queries may stall under load. Do not perform them in composition,
// lazy-list measurement, or a synchronous lifecycle callback.
@Composable
internal fun reminderPermissions(showChannels: Boolean = false, revision: Int = 0): ReminderPermissions? {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val resume = reminderResumeRevision()
    val permissions by produceState<ReminderPermissions?>(null,ctx,showChannels,revision,resume) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val allowed = ctx.notificationsAllowed()
            val blocked = if (showChannels && allowed) {
                val profile = ctx.alertProfile()
                val active = alertKinds.keys.map(profile::channel)
                val manager = ctx.getSystemService(android.app.NotificationManager::class.java)
                manager.notificationChannels.filter {
                    it.id in active && (
                        it.importance == android.app.NotificationManager.IMPORTANCE_NONE ||
                            (android.os.Build.VERSION.SDK_INT >= 28 && it.group?.let { gid -> manager.getNotificationChannelGroup(gid)?.isBlocked == true } == true)
                        )
                }
            } else emptyList()
            val hasMic = showChannels && ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_MICROPHONE)
            fun granted(permission: String) = ctx.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val missing = runtimeAccess(android.os.Build.VERSION.SDK_INT,hasMic,
                hasMic && granted(android.Manifest.permission.RECORD_AUDIO),
                android.os.Build.VERSION.SDK_INT < 33 || granted(android.Manifest.permission.POST_NOTIFICATIONS))
            val ignoringBattery = runCatching {
                ctx.getSystemService(android.os.PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) ?: true
            }.getOrDefault(true)
            ReminderPermissions(allowed,ctx.exactAllowed(),blocked,hasMic,missing,ignoringBattery)
        }
    }
    return permissions
}

@Composable
fun ReminderAccess(showChannels: Boolean = false) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var revision by remember(ctx) { mutableIntStateOf(0) }
    val request = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { revision++; (ctx.applicationContext as ProjectManagerApp).requestAlertRefresh() }
    val access = reminderPermissions(showChannels,revision) ?: return
    ReminderControls(access,showChannels) { request.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
}

@Composable
internal fun ReminderControls(access: ReminderPermissions, showChannels: Boolean = true, requestNotifications: (() -> Unit)?) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val (allowed,exact,blocked) = access
    if (!allowed) {
        Text(tr("Notifications are off. Allow notifications to receive reminders.", "اعلان‌ها خاموش‌اند. برای دریافت یادآور اجازه دهید."))
        if (android.os.Build.VERSION.SDK_INT >= 33 && requestNotifications != null) {
            TextButton(requestNotifications) { Text(tr("Allow notifications", "اجازهٔ اعلان")) }
        }
        TextButton({ ctx.openAccessSettings(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)) }) { Text(tr("Notification settings", "تنظیمات اعلان")) }
    } else if (showChannels) {
        Text(if (blocked.isEmpty()) tr("Notifications are on", "اعلان‌ها فعال‌اند") else tr("Tap a muted channel to enable it:", "کانال‌های خاموش را برای فعال‌سازی لمس کنید:"))
        for (channel in blocked) {
            TextButton({ ctx.openAccessSettings(android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,channel.id)) }) { Text(tr("${channel.name} • Off", "${channel.name} • خاموش")) }
        }
        if (exact) Text(tr("Exact alarms are enabled", "زمان‌بندی دقیق فعال است"))
        if (!access.ignoringBattery) {
            Text(tr("Battery optimization may delay reminders while the phone is locked.", "بهینه‌سازی باتری ممکن است یادآورها را در حالت قفل گوشی به تأخیر بیندازد."))
            TextButton({
                val direct = android.content.Intent(
                    android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:${ctx.packageName}")
                )
                if (runCatching { ctx.startActivity(direct) }.isFailure) {
                    ctx.openAccessSettings(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }) { Text(tr("Allow unrestricted background reminders", "آزادسازی باتری برای یادآوری روی قفل گوشی")) }
        }
    }
    if (android.os.Build.VERSION.SDK_INT >= 31 && !exact) {
        Text(tr("Without exact alarm access, notifications may arrive late.", "بدون اجازهٔ آلارم دقیق، اعلان ممکن است دیرتر برسد."))
        TextButton({ ctx.openAccessSettings(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            android.net.Uri.parse("package:${ctx.packageName}"))) }) { Text(tr("Allow exact alarms", "اجازهٔ آلارم دقیق")) }
    }
}
