package ir.avayekar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.room.withTransaction
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject

private fun JSONArray?.texts(): List<String> = if (this == null) emptyList() else List(length()) { getString(it) }
private fun JSONObject.text(name: String) = if (isNull(name)) "" else getString(name)
private val clock = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
private val repeatRule = Regex("FREQ=(?:DAILY|YEARLY|WEEKLY;(?:INTERVAL=2;)?BYDAY=(?:MO|TU|WE|TH|FR|SA|SU)|MONTHLY;BYMONTHDAY=(?:[1-9]|[12][0-9]|3[01]))(?:;COUNT=[1-9][0-9]*|;UNTIL=[0-9]{8})?")

private data class Proposal(
    val temp: String, val title: String, val project: String, val date: String, val time: String,
    val priority: String, val notes: String, val children: List<String>, val tags: List<String>,
    val offsets: String, val recurrence: String, val warnings: List<String>, val source: String,
    val confidence: Double, val decision: String = "",
) {
    val day get() = SolarDate.parse(date)
    val minutes get() = Persian.normalize(offsets.replace('-', '−')).replace('−','-').split(' ', ',').filter { it.isNotBlank() }
    fun valid() = title.isNotBlank() && (date.isBlank() || day != null) &&
        (time.isBlank() || (day != null && clock.matches(Persian.normalize(time)))) &&
        (minutes.isEmpty() || (time.isNotBlank() && minutes.all { (it.toIntOrNull() ?: Int.MAX_VALUE) in -525600..525600 })) &&
        (recurrence.isBlank() || (day != null && repeatRule.matches(recurrence)))
    fun task(request: String, zone: String): Task {
        require(valid())
        val hour = Persian.normalize(time).ifBlank { null }
        val utc = if (hour != null) day!!.atTime(LocalTime.parse(hour)).atZone(ZoneId.of(zone)).toInstant().toEpochMilli() else null
        return Task(timezone = zone, title = title.trim(), project_id = project.ifBlank { null }, description = notes,
            due_date = day?.toString(), due_time = hour, due_at_utc = utc, priority = priority,
            source_type = "voice", source_request_id = request, dedupe_key = "$request:$temp".toByteArray().sha256(),
            confidence = confidence, recurrence_rule = recurrence.ifBlank { null }, series_id = if (recurrence.isBlank()) null else newId(),
            occurrence_date = if (recurrence.isBlank()) null else day?.toString())
    }
    fun duplicate(all: List<Task>): Task? {
        val a = Persian.normalize(title).split(' ').toSet()
        return all.firstOrNull {
            val b = Persian.normalize(it.title).split(' ').toSet()
            it.project_id.orEmpty() == project && it.due_date == day?.toString() &&
                a.intersect(b).size >= 0.8 * a.union(b).size
        }
    }
}

private fun proposals(json: JSONObject, transcript: String, projects: List<Project>): List<Proposal> {
    require(json.getString("schema_version") == "2.0")
    val tasks = json.getJSONArray("tasks")
    require(tasks.length() in 1..30)
    val ids = mutableSetOf<String>()
    val words = Persian.normalize(transcript).split(' ').toSet()
    return List(tasks.length()) { index ->
        val item = tasks.getJSONObject(index)
        val id = item.getString("client_temp_id")
        require(id.isNotBlank() && ids.add(id))
        val warnings = mutableListOf<String>()
        val ambiguities = item.optJSONArray("ambiguities")
        repeat(ambiguities?.length() ?: 0) { warnings += ambiguities!!.getJSONObject(it).getString("reason") }
        val pid = item.optJSONObject("project")?.text("project_id").orEmpty()
        val project = projects.find { it.id == pid && !it.is_archived }?.id.orEmpty()
        if (project.isBlank()) warnings += "پروژه مشخص نیست."
        val date = item.text("due_date").let { raw ->
            runCatching { SolarDate.from(LocalDate.parse(raw)).numeric().faDigits() }.getOrElse {
                if (raw.isNotBlank()) warnings += "تاریخ نامعتبر است."
                ""
            }
        }
        val time = item.text("due_time").takeIf { clock.matches(it) }.orEmpty()
        val rule = item.text("recurrence_rule")
        if (rule.isNotBlank() && !repeatRule.matches(rule)) warnings += "تکرار معتبر نیست."
        val title = item.getString("title")
        val source = item.getString("source_span")
        fun overlap(s: String): Double {
            val tokens = Persian.normalize(s).split(' ').toSet()
            return tokens.intersect(words).size.toDouble() / tokens.size
        }
        var score = item.getDouble("confidence")
        if (score !in 0.0..1.0) { score = 0.5; warnings += "اطمینان پایین" }
        if (source.isBlank() || (!Persian.normalize(transcript).contains(Persian.normalize(source)) && overlap(source) < 0.8)) {
            warnings += "منبع نامشخص"; score *= 0.5
        }
        if (overlap(title) < 0.5) warnings += "عنوان را بررسی کنید."
        val offsets = item.optJSONArray("reminder_offsets_minutes")
        Proposal(id,title,project,date,time,item.text("priority").takeIf { it in priorities } ?: "none",
            item.text("description"),item.optJSONArray("subtasks").texts(),item.optJSONArray("tags").texts(),
            List(offsets?.length() ?: 0) { offsets!!.getInt(it) }.joinToString(","),rule.takeIf { repeatRule.matches(it) }.orEmpty(),warnings,source,score)
    }.filter { it.title.isNotBlank() }
}

@Composable
fun ReviewPanel(request: VoiceRequest, close: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val db = remember { ctx.db() }
    val dao = db.records()
    val projects by remember { dao.projects() }.collectAsState(emptyList())
    val all by remember { dao.tasksIncludingTrash() }.collectAsState(emptyList())
    val open = all.filter { !it.is_completed && it.deleted_at == null && it.status != "ARCHIVED" }
    var extraction by remember { mutableStateOf<Extraction?>(null) }
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var rows by remember { mutableStateOf(listOf<Proposal>()) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(request.id) {
        runCatching {
            val entry = requireNotNull(db.voice().review(request.id))
            val json = JSONObject(entry.validated_json)
            val questions = json.optJSONArray("clarification_questions")
            message = List(questions?.length() ?: 0) { questions!!.getJSONObject(it).getString("question") }.joinToString("\n")
            if (json.getString("intent") == "create_tasks") rows = proposals(json,request.transcript.orEmpty(),dao.projects().first())
            extraction = entry
            data = json
        }.onFailure { message = "نتیجه قابل ثبت نیست. متن را بررسی کنید و در صورت نیاز گفتار را کوتاه‌تر کنید." }
    }
    fun commit(change: suspend () -> Unit) {
        if (busy) return
        val entry = extraction ?: return
        busy = true
        scope.launch {
            runCatching {
                db.withTransaction {
                    check(db.voice().commit(entry.id,System.currentTimeMillis()) == 1)
                    change()
                    check(db.voice().status(request.id,"COMMITTED") == 1)
                }
            }.onSuccess { close(true) }.onFailure { busy = false; message = "ذخیره انجام نشد. هیچ تغییری ثبت نشد." }
        }
    }
    Dialog({ if (!busy) close(false) },properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(),color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(16.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("بررسی گفتار",Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                    TextButton({ close(false) },enabled = !busy) { Text("بازگشت به صف") }
                }
                if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.error)
                LazyColumn(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    item { Text(request.transcript.orEmpty()) }
                    items(rows,key = { it.temp }) { row ->
                        val duplicate = row.duplicate(open)
                        fun edit(next: Proposal) { rows = rows.map { if (it.temp == row.temp) next else it } }
                        Surface(shape = RoundedCornerShape(20.dp)) {
                            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(row.source,style = MaterialTheme.typography.bodySmall)
                                row.warnings.distinct().forEach { Text(it,color = MaterialTheme.colorScheme.error) }
                                Field("عنوان",row.title) { edit(row.copy(title = it,decision = "")) }
                                Choice("پروژه",row.project,mapOf("" to "بدون پروژه") + projects.filterNot { it.is_archived }.associate { it.id to it.name }) { edit(row.copy(project = it,decision = "")) }
                                Field("تاریخ شمسی",row.date) { edit(row.copy(date = it,decision = "")) }
                                Field("ساعت",row.time) { edit(row.copy(time = it)) }
                                Choice("اولویت",row.priority,priorities) { edit(row.copy(priority = it)) }
                                Field("یادآور، دقیقه نسبت به موعد (مثلاً ‎-۳۰)",row.offsets) { edit(row.copy(offsets = it)) }
                                if (row.offsets.isNotBlank()) ReminderAccess()
                                if (row.recurrence.isNotEmpty()) Field("تکرار",row.recurrence) { edit(row.copy(recurrence = it)) }
                                Field("توضیح",row.notes,false) { edit(row.copy(notes = it)) }
                                Field("زیرکارها با ویرگول",row.children.joinToString("،")) { edit(row.copy(children = it.split('،'))) }
                                Field("برچسب‌ها با ویرگول",row.tags.joinToString("،")) { edit(row.copy(tags = it.split('،'))) }
                                if (!row.valid()) Text("عنوان، تاریخ و ساعت را بررسی کنید. یادآور به تاریخ و ساعت نیاز دارد.", color = MaterialTheme.colorScheme.error)
                                if (duplicate != null) {
                                    Text("کار مشابه: ${duplicate.title}")
                                    Choice("تصمیم",row.decision,mapOf("" to "انتخاب کنید", "new" to "ثبت به‌عنوان جدید",duplicate.id to "اتصال به صورت یادداشت")) { edit(row.copy(decision = it)) }
                                }
                                TextButton({ rows = rows - row }) { Text("حذف این مورد") }
                            }
                        }
                    }
                    if (rows.isEmpty()) item {
                        data?.let { json -> CommandReview(json,open,busy) { action,task ->
                            commit {
                                val fresh = requireNotNull(dao.task(task.id))
                                require(fresh.updated_at == task.updated_at && !fresh.is_completed && fresh.deleted_at == null)
                                when (action) {
                                    "delete" -> dao.trash(task.id,true)
                                    "complete" -> dao.setCompleted(task.id,true)
                                    "update" -> dao.save(task,dao.steps(task.id),dao.labels(task.id))
                                    else -> error("unsupported")
                                }
                            }
                        } }
                    }
                }
                if (rows.isNotEmpty()) Button(modifier = Modifier.fillMaxWidth(),enabled = !busy && rows.all { row ->
                    row.valid() && (row.duplicate(open)?.let { row.decision in listOf("new",it.id) } ?: true)
                }, onClick = {
                    val batch = rows
                    commit {
                        for (row in batch) {
                            if (row.decision !in listOf("", "new")) {
                                val prior = requireNotNull(dao.task(row.decision))
                                require(prior.deleted_at == null && !prior.is_completed)
                                dao.save(prior.copy(description = (prior.description+"\n"+row.source).trim()),dao.steps(prior.id),dao.labels(prior.id))
                            } else {
                                val task = row.task(request.id,dao.setting("timezone") ?: "Asia/Tehran")
                                dao.save(task,row.children.mapIndexed { i,name -> Subtask(task_id = task.id,title = name,position = i) },row.tags)
                                dao.replaceReminders(task,row.minutes.map { it.toInt() })
                            }
                        }
                    }
                }) { Text("تأیید و ذخیرهٔ ${rows.size} مورد".faDigits()) }
            }
        }
    }
}

@Composable
private fun CommandReview(data: JSONObject, open: List<Task>, busy: Boolean, confirm: (String,Task) -> Unit) {
    val command = data.optJSONObject("command") ?: return
    val action = command.text("action")
    val today = LocalDate.now(ZoneId.of("Asia/Tehran"))
    if (action == "query" && data.text("intent") == "query_tasks") {
        val start = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.SATURDAY))
        val matches = open.filter { task ->
            val date = task.due_date?.let(LocalDate::parse) ?: return@filter false
            when (command.text("period")) {
                "today" -> date == today
                "tomorrow" -> date == today.plusDays(1)
                "overdue" -> date < today
                "week" -> date in start..start.plusDays(6)
                else -> false
            }
        }
        Text(matches.joinToString("\n") { it.title }.ifBlank { "کاری یافت نشد." })
        return
    }
    val target = open.singleOrNull { it.id == command.text("target_task_id") }
    if (target == null || data.text("intent") != "${action}_task") { Text("کار مورد نظر مشخص نیست."); return }
    var next = target
    val label = when (action) {
        "complete" -> "تأیید تکمیل"
        "delete" -> "تأیید حذف و انتقال به سطل"
        "update" -> {
            val changes = command.optJSONObject("changes") ?: return
            val newDate = changes.text("due_date").takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            next = target.copy(title = changes.text("title").ifBlank { target.title },
                priority = changes.text("priority").takeIf { it in priorities } ?: target.priority,
                due_date = newDate?.toString() ?: target.due_date,
                due_at_utc = if (newDate != null && target.due_time != null) newDate.atTime(LocalTime.parse(target.due_time)).atZone(ZoneId.of(target.timezone)).toInstant().toEpochMilli() else target.due_at_utc)
            Text("${next.title} • ${priorities[next.priority]} • ${newDate?.let { SolarDate.from(it).display() }.orEmpty()}")
            "تأیید ویرایش"
        }
        else -> return
    }
    Button({ confirm(action,next) },enabled = !busy) { Text("$label: ${target.title}") }
}
