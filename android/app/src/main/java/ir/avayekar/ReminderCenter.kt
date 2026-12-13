package ir.avayekar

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

@Composable
fun ReminderCenter(alarms: List<Reminder>, tasks: List<Task>, zone: ZoneId, close: () -> Unit, settings: () -> Unit, select: (Task) -> Unit) {
    val ctx = LocalContext.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(15000); now = System.currentTimeMillis() } }
    val byId = tasks.associateBy { it.id }
    val (past,next) = alarms.sortedBy { it.reminder_at_utc }.partition { it.reminder_at_utc <= now }
    AlertDialog(onDismissRequest = close,title = { Text("یادآورها") },text = {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
            if (!ctx.notificationsAllowed()) item { Text("اعلان‌ها خاموش‌اند. از تنظیمات اجازه دهید.",color = MaterialTheme.colorScheme.error) }
            if (alarms.isEmpty()) item { Text("برای کارتان تاریخ و ساعت بگذارید تا اینجا نمایش داده شود.") }
            for ((name,rows) in listOf("پیش رو" to next,"زمان گذشته • هنوز باز" to past.asReversed())) {
                if (rows.isNotEmpty()) item { Text(name,Modifier.padding(vertical = 10.dp),color = MaterialTheme.colorScheme.primary) }
                items(rows,key = { it.id }) { row ->
                    val task = byId[row.task_id] ?: return@items
                    val whenDue = Instant.ofEpochMilli(row.reminder_at_utc).atZone(zone)
                    Column(Modifier.fillMaxWidth().clickable { select(task) }.padding(vertical = 10.dp)) {
                        Text(task.title,style = MaterialTheme.typography.bodyLarge)
                        Text(SolarDate.from(whenDue.toLocalDate()).display() + "  ·  " + whenDue.format(DateTimeFormatter.ofPattern("HH:mm")).faDigits(),color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider()
                }
            }
        }
    },confirmButton = { TextButton(close) { Text("بستن") } },dismissButton = { TextButton(settings) { Text("تنظیمات اعلان") } })
}
