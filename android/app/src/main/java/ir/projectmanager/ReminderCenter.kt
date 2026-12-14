package ir.projectmanager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private data class AlertEntry(val key: String, val at: Long, val title: String, val kind: String,
                              val task: Task? = null, val noteId: String? = null)

/** A screen in the activity's existing window, not a second input/focus owner. */
@Composable
fun ReminderCenter(alarms: List<Reminder>, tasks: List<Task>, zone: ZoneId, close: () -> Unit,
                   settings: () -> Unit, openNote: (String) -> Unit, select: (Task) -> Unit) {
    BackHandler(onBack = close)
    val ctx = LocalContext.current
    val notifications = reminderPermissions()?.allowed
    val notes by remember(ctx) { ctx.db().notes().withReminder() }.collectAsState(emptyList())
    val byId = remember(tasks) { tasks.associateBy { it.id } }
    val entries = remember(alarms,byId,notes) {
        val taskRows = alarms.mapNotNull { row -> byId[row.task_id]?.let { task ->
            val kind = if (row.reminder_type == "snoozed") tr("Snooze", "تعویق") else tr("Task", "کار")
            AlertEntry("t:${row.id}",row.reminder_at_utc,task.title,kind,task = task)
        } }
        val noteRows = notes.mapNotNull { note -> note.remind?.let { at ->
            AlertEntry("n:${note.id}",at,note.label(),tr("Notes", "یادداشت"),noteId = note.id)
        } }
        (taskRows + noteRows).sortedBy { it.at }
    }
    // Only move the boundary on a clock tick; do not rebuild and sort the list.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15000); now = System.currentTimeMillis() } }
    val split = entries.indexOfFirst { it.at > now }.let { if (it == -1) entries.size else it }
    val clock = remember { DateTimeFormatter.ofPattern("HH:mm") }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Reminders", "یادآورها"),Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                TextButton(close,Modifier.testTag("closeReminders")) { Text(tr("Close", "بستن")) }
            }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("reminderList")) {
                if (notifications == false) item { Text(tr("Notifications are off. Enable them in Settings.", "اعلان‌ها خاموش‌اند. از تنظیمات اجازه دهید."),color = MaterialTheme.colorScheme.error) }
                if (entries.isEmpty()) item { Text(tr("Set a reminder on a task or note.", "برای کار یا یادداشت خود یادآور بگذارید."),Modifier.padding(vertical = 20.dp)) }
                val upcoming = entries.subList(split,entries.size)
                val past = entries.subList(0,split).asReversed()
                for ((name,rows) in listOf(tr("Upcoming", "پیش رو") to upcoming,tr("Past due • Still open", "زمان گذشته • هنوز باز") to past)) {
                    if (rows.isNotEmpty()) item { Text(name,Modifier.padding(vertical = 10.dp),color = MaterialTheme.colorScheme.primary) }
                    items(rows,key = { it.key }) { row ->
                        val whenDue = Instant.ofEpochMilli(row.at).atZone(zone)
                        Column(Modifier.fillMaxWidth().clickable {
                            if (row.task != null) select(row.task) else row.noteId?.let(openNote)
                        }.padding(vertical = 10.dp)) {
                            Text(row.title,style = MaterialTheme.typography.bodyLarge)
                            Text(row.kind + "  ·  " + whenDue.toLocalDate().displayDate() + "  ·  " + whenDue.format(clock).faDigits(),color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                }
            }
            OutlinedButton(settings,Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Text(tr("Notification settings", "تنظیمات اعلان"))
            }
        }
    }
}
