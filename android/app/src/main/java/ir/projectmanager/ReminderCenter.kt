package ir.projectmanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private data class AlertEntry(val key: String,val at: Long,val title: String,val kind: String,val open: () -> Unit)

@Composable
fun ReminderCenter(alarms: List<Reminder>, tasks: List<Task>, zone: ZoneId, close: () -> Unit, settings: () -> Unit, openNote: (String) -> Unit, select: (Task) -> Unit) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15000); now = System.currentTimeMillis() } }
    val byId = tasks.associateBy { it.id }
    val notes by remember(ctx) { ctx.db().notes().withReminder() }.collectAsState(emptyList())
    val entries = alarms.mapNotNull { row -> byId[row.task_id]?.let { task ->
        AlertEntry("t:${row.id}",row.reminder_at_utc,task.title,if (row.reminder_type == "snoozed") tr("Snooze", "تعویق") else tr("Task", "کار")) { select(task) }
    } } + notes.mapNotNull { note -> note.remind?.let { at -> AlertEntry("n:${note.id}",at,note.label(),tr("Notes", "یادداشت")) { openNote(note.id) } } }
    val (past,next) = entries.sortedBy { it.at }.partition { it.at <= now }
    AlertDialog(onDismissRequest = close,title = { Text(tr("Reminders", "یادآورها")) },text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            if (!ctx.notificationsAllowed()) item { Text(tr("Notifications are off. Enable them in Settings.", "اعلان‌ها خاموش‌اند. از تنظیمات اجازه دهید."),color = MaterialTheme.colorScheme.error) }
            if (entries.isEmpty()) item { Text(tr("Set a reminder on a task or note.", "برای کار یا یادداشت خود یادآور بگذارید.")) }
            for ((name,rows) in listOf(tr("Upcoming", "پیش رو") to next,tr("Past due • Still open", "زمان گذشته • هنوز باز") to past.asReversed())) {
                if (rows.isNotEmpty()) item { Text(name,Modifier.padding(vertical = 10.dp),color = MaterialTheme.colorScheme.primary) }
                items(rows,key = { it.key }) { row ->
                    val whenDue = Instant.ofEpochMilli(row.at).atZone(zone)
                    Column(Modifier.fillMaxWidth().clickable { row.open() }.padding(vertical = 10.dp)) {
                        Text(row.title,style = MaterialTheme.typography.bodyLarge)
                        Text(row.kind + "  ·  " + SolarDate.from(whenDue.toLocalDate()).display() + "  ·  " + whenDue.format(DateTimeFormatter.ofPattern("HH:mm")).faDigits(),color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
        }
    },confirmButton = { TextButton(close) { Text(tr("Close", "بستن")) } },dismissButton = { TextButton(settings) { Text(tr("Notification settings", "تنظیمات اعلان")) } })
}
