package ir.avayekar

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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
private fun Form(title: String, enabled: Boolean, close: (Boolean) -> Unit, persist: suspend (Boolean) -> Unit,
                 deletion: (@Composable () -> Unit)?, fields: @Composable ColumnScope.() -> Unit) {
    var confirming by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun submit(remove: Boolean) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                persist(remove)
                close(remove)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: StaleTask) {
                error = "کار تغییر کرده است. برای دیدن تازه‌ترین وضعیت، آن را ببندید و دوباره باز کنید."
            } catch (_: Exception) {
                error = "ذخیره نشد. داده‌ها را بررسی کنید."
            } finally {
                saving = false
                confirming = false
            }
        }
    }
    Dialog(onDismissRequest = { if (!saving) close(false) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
                Row(Modifier.height(66.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ close(false) }, enabled = !saving) { Icon(Icons.Default.Close, "لغو") }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Button({ submit(false) }, enabled = enabled && !saving) { Text("ذخیره") }
                }
                if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    fields()
                    if (deletion != null) TextButton({ confirming = true }, enabled = !saving) {
                        Text("حذف", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        if (confirming && deletion != null) AlertDialog(onDismissRequest = { confirming = false },
            title = { Text("حذف را تأیید می‌کنید؟") }, text = deletion,
            confirmButton = { TextButton({ submit(true) }, enabled = !saving) { Text("تأیید حذف") } },
            dismissButton = { TextButton({ confirming = false }) { Text("انصراف") } })
    }
}

@Composable
fun Field(label: String, value: String, single: Boolean = true, change: (String) -> Unit) {
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = single)
}

@Composable
fun Choice(label: String, value: String, options: Map<String, String>, choose: (String) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { visible = true }, modifier = Modifier.fillMaxWidth()) {
            Text("$label: ${options[value].orEmpty()}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Default.ArrowDropDown, label)
        }
        DropdownMenu(visible, { visible = false }) {
            options.forEach { (id, name) ->
                DropdownMenuItem(text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = { choose(id); visible = false })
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
        names = aliases.filter { it.kind == "alias" }.joinToString("، ") { it.alias }
        keywords = aliases.filter { it.kind == "keyword" }.joinToString("، ") { it.alias }
        ready = true
    }
    Form(if (existing) "ویرایش پروژه" else "پروژهٔ جدید", ready && p.name.isNotBlank(), close, persist = { remove ->
        if (remove) dao.removeProject(p.id, destination.ifEmpty { null }) else {
            fun aliases(value: String, kind: String) = split(value).map {
                Alias(project_id = p.id, alias = it, normalized_key = Persian.key(it), kind = kind)
            }
            dao.saveProject(p, aliases(names, "alias") + aliases(keywords, "keyword"))
        }
    }, deletion = if (!existing) null else ({
        val others = projects.filter { it.id != p.id && !it.is_archived }
        Column {
            Text("پس از حذف پروژه با کارهای آن چه کنیم؟")
            Choice("کارها", destination, mapOf("" to "انتقال به سطل بازیابی") + others.associate { it.id to "انتقال به ${it.name}" }) { destination = it }
        }
    })) {
        Field("نام پروژه", p.name) { p = p.copy(name = it) }
        Field("توضیحات", p.description, false) { p = p.copy(description = it) }
        Text("رنگ پروژه")
        Row {
            palette.forEachIndexed { i, color ->
                IconButton({ p = p.copy(color = i) }) {
                    Box(Modifier.size(32.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                        if (p.color == i) Icon(Icons.Default.Check, "رنگ انتخاب‌شده", tint = Color.White)
                    }
                }
            }
        }
        if (ready) {
            Field("نام‌های دیگر با ویرگول", names) { names = it }
            Field("کلمات کلیدی با ویرگول", keywords) { keywords = it }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(p.is_default && !p.is_archived, { p = p.copy(is_default = it) }, enabled = !p.is_archived)
            Text("پروژهٔ پیش‌فرض")
        }
        if (existing) Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(p.is_archived, { p = p.copy(is_archived = it) })
            Text("بایگانی پروژه")
        }
    }
}

@Composable
fun TaskEditor(original: Task, projects: List<Project>, dao: Records, close: () -> Unit) {
    var t by remember { mutableStateOf(original) }
    val sections by remember(dao) { dao.sections() }.collectAsState(emptyList())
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
        defaultOffset = (dao.setting("automatic") ?: "0").toIntOrNull()?.toString().orEmpty()
        children = dao.steps(original.id)
        offsetText = dao.reminders(original.id).mapNotNull { it.offset_minutes }.joinToString(",")
        tags = dao.labels(original.id).joinToString("، ")
        ready = true
    }
    Form(if (existing) "ویرایش کار" else "کار جدید", ready && t.title.isNotBlank() && !dateError && !timeError && (repeat.isBlank() || day != null) &&
            (offsets.isEmpty() || (hour != null && offsets.all { (it.toIntOrNull() ?: Int.MAX_VALUE) in -525600..525600 })),
        { close() }, persist = { remove ->
            if (remove) dao.commitEditor(original,null,emptyList(),emptyList(),emptyList()) else {
                val utc = if (day != null && hour != null) day.atTime(hour).atZone(ZoneId.of(t.timezone)).toInstant().toEpochMilli() else null
                dao.commitEditor(original,t.copy(due_date = day?.toString(), due_time = hour?.toString(), due_at_utc = utc,
                    recurrence_rule = repeat.ifBlank { null }, series_id = if (repeat.isBlank()) null else t.series_id ?: newId(),
                    occurrence_date = if (repeat.isBlank()) null else day.toString()), children, split(tags), offsets.map { it.toInt() })
            }
        }, deletion = if (!existing) null else ({ Text("این کار به سطل بازیابی منتقل می‌شود.") })) {
        Field("عنوان کار", t.title) { t = t.copy(title = it) }
        Field("توضیحات", t.description, false) { t = t.copy(description = it) }
        val available = projects.filter { !it.is_archived || it.id == original.project_id }
        Choice("پروژه", t.project_id.orEmpty(), mapOf("" to "بدون پروژه") + available.associate { it.id to it.name }) {
            t = t.copy(project_id = it.ifEmpty { null },section_id = null)
        }
        SectionChoice(sections,t.project_id,t.section_id) { t = t.copy(section_id = it) }
        Field("تاریخ شمسی، مانند ۱۴۰۵/۰۹/۲۲", date) { date = it }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((delta,label) in listOf(0L to "امروز",1L to "فردا",7L to "یک هفته بعد")) {
                TextButton({
                    val target = java.time.LocalDate.now(ZoneId.of(t.timezone)).plusDays(delta)
                    date = SolarDate.from(target).numeric().faDigits()
                },Modifier.testTag("shiftDay$delta")) { Text(label) }
            }
        }
        if (dateError) Text("تاریخ شمسی معتبر وارد کنید.", color = MaterialTheme.colorScheme.error)
        Field("ساعت، مانند ۱۶:۳۰", time) {
            if (time.isBlank() && it.isNotBlank() && offsetText.isBlank()) offsetText = defaultOffset
            if (it.isBlank()) offsetText = ""
            time = it
        }
        if (timeError) Text("تاریخ و ساعت ۲۴ ساعته لازم است.", color = MaterialTheme.colorScheme.error)
        if (ready && hour != null) {
            val presets = linkedMapOf("" to "خاموش","0" to "سر موعد","-10" to "۱۰ دقیقه قبل","-30" to "نیم ساعت قبل","-60" to "یک ساعت قبل","-1440" to "یک روز قبل","-30,0" to "نیم ساعت قبل و سر موعد")
            var custom by remember { mutableStateOf(offsetText !in presets) }
            Choice("یادآور",if (custom) "custom" else offsetText,presets + ("custom" to "زمان‌های دلخواه")) {
                custom = it == "custom"
                if (!custom) offsetText = it
            }
            if (custom) Field("یادآوری به دقیقه، مثلاً ‎-۳۰,۰", offsetText) { offsetText = it }
        }
        if (offsetText.isNotBlank()) {
            if (offsetText.contains(',')) Text("عدد منفی یعنی پیش از موعد. برای چند یادآور از ویرگول استفاده کنید. تاریخ و ساعت الزامی است.")
            ReminderAccess()
        }
        if (day != null) {
            val byDay = Recurrence.weekday(day)
            Choice("تکرار",repeat,mapOf("" to "بدون تکرار", "FREQ=DAILY" to "روزانه",
                "FREQ=WEEKLY;BYDAY=$byDay" to "هر هفته", "FREQ=WEEKLY;INTERVAL=2;BYDAY=$byDay" to "هر دو هفته",
                "FREQ=MONTHLY;BYMONTHDAY=${day.dayOfMonth}" to "ماهانه (میلادی)", "FREQ=YEARLY" to "سالانه (میلادی)")) { repeat = it }
        } else if (repeat.isNotEmpty()) TextButton({ repeat = "" }) { Text("حذف تکرار") }
        Choice("اولویت", t.priority, priorities) { t = t.copy(priority = it) }
        val states = mapOf("INBOX" to "خودکار", "NEXT" to "بعدی", "IN_PROGRESS" to "در حال انجام", "WAITING" to "در انتظار", "COMPLETED" to "تکمیل‌شده", "ARCHIVED" to "بایگانی‌شده")
        Choice("وضعیت", t.status, states) { t = t.copy(status = it, is_completed = it == "COMPLETED") }
        if (ready) {
            Field("برچسب‌ها با ویرگول", tags) { tags = it }
            children.forEachIndexed { index, child ->
                key(child.id) {
                    fun update(item: Subtask) { children = children.toMutableList().apply { set(index, item) } }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(child.is_completed, { update(child.copy(is_completed = it)) })
                        OutlinedTextField(child.title, { update(child.copy(title = it)) }, Modifier.weight(1f), label = { Text("زیرکار") })
                        IconButton({ children = children - child }) { Icon(Icons.Default.Delete, "حذف زیرکار") }
                    }
                }
            }
            TextButton({ children = children + Subtask(task_id = t.id, title = "", position = children.size) }) { Text("افزودن زیرکار") }
            if (children.isNotEmpty() && children.all { it.is_completed } && !t.is_completed) {
                TextButton({ t = t.copy(status = "COMPLETED", is_completed = true) }) { Text("همهٔ زیرکارها انجام شدند؛ کار هم تکمیل شود؟") }
            }
        }
    }
}

@Composable
fun ReminderAccess(showChannels: Boolean = false) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var allowed by remember { mutableStateOf(ctx.notificationsAllowed()) }
    var exact by remember { mutableStateOf(ctx.exactAllowed()) }
    val manager = remember(ctx) { ctx.getSystemService(android.app.NotificationManager::class.java) }
    var blocked by remember { mutableStateOf(emptyList<android.app.NotificationChannel>()) }
    fun update() {
        allowed = ctx.notificationsAllowed()
        exact = ctx.exactAllowed()
        blocked = manager.notificationChannels.filter { it.importance == android.app.NotificationManager.IMPORTANCE_NONE }
    }
    DisposableEffect(ctx) {
        val lifecycle = (ctx as? androidx.activity.ComponentActivity)?.lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _,e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) update() }
        lifecycle?.addObserver(observer)
        update()
        onDispose { lifecycle?.removeObserver(observer) }
    }
    val request = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { update() }
    if (!allowed) {
        Text("اعلان‌ها خاموش‌اند. برای دریافت یادآور اجازه دهید.")
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            TextButton({ request.launch(android.Manifest.permission.POST_NOTIFICATIONS) }) { Text("اجازهٔ اعلان") }
        }
        TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)) } }) { Text("تنظیمات اعلان") }
    } else if (showChannels) {
        Text(if (blocked.isEmpty()) "اعلان‌ها فعال‌اند" else "کانال‌های خاموش را برای فعال‌سازی لمس کنید:")
        for (channel in blocked) {
            TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)
                .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,channel.id)) } }) { Text("${channel.name} • خاموش") }
        }
        if (exact) Text("زمان‌بندی دقیق فعال است")
    }
    if (android.os.Build.VERSION.SDK_INT >= 31 && !exact) {
        Text("بدون اجازهٔ آلارم دقیق، اعلان ممکن است دیرتر برسد.")
        TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            android.net.Uri.parse("package:${ctx.packageName}"))) } }) { Text("اجازهٔ آلارم دقیق") }
    }
}
