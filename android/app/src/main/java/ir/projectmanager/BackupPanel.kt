package ir.projectmanager

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
fun BackupPanel(close: () -> Unit) {
    val ctx = LocalContext.current
    val db = ctx.db()
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<JSONObject?>(null) }
    var replacing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf("") }
    var kind by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("backup") }
    fun run(action: suspend () -> JSONObject?) {
        busy = true
        scope.launch {
            try {
                pending = withContext(Dispatchers.IO) { action() }
                report = if (pending == null) tr("Done.", "عملیات با موفقیت انجام شد.") else tr("File verified. Choose how to restore it.", "فایل بررسی شد. روش بازیابی را انتخاب کنید.")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { report = tr("Could not finish. Check the file, data compatibility and free space.", "عملیات انجام نشد. فایل، فضای ذخیره و سازگاری داده‌ها را بررسی کنید.") }
            finally { busy = false; replacing = false; confirm = "" }
        }
    }
    val save = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) run {
            requireNotNull(ctx.contentResolver.openOutputStream(uri,"wt")).use { out ->
                if (kind == "backup") Backup.export(db,out) else Backup.csv(db,kind == "projects",out)
            }
            null
        }
    }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if (uri != null) run {
            // Validate archive entries, format, size and checksum, not the suffix.
            requireNotNull(ctx.contentResolver.openInputStream(uri)).use { Backup.read(it) }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() },title = { ExcludeWindowScrollCapture(); Text(tr("Backup & export", "پشتیبان‌گیری و خروجی")) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("Backups include notes, note projects, projects, sections, tasks, subtasks, tags and reminders. Personal settings are excluded. Files are not encrypted. Keep them somewhere safe.", "پشتیبان شامل یادداشت‌ها و پروژه‌هایشان، پروژه‌ها، سکشن‌ها، کارها، زیرکارها، برچسب‌ها و یادآورهاست. تنظیمات شخصی منتقل نمی‌شوند. فایل رمزگذاری نشده است؛ آن را در محل امن نگه دارید."))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (pending == null) {
                Button({ kind = "backup"; save.launch("Project-Manager-${LocalDate.now()}.pmbackup") }) { Text(tr("Create backup", "تهیهٔ پشتیبان")) }
                OutlinedButton({ open.launch(arrayOf("*/*")) }) { Text(tr("Restore from file", "بازیابی از فایل")) }
                TextButton({ kind = "tasks"; save.launch("tasks.csv") }) { Text(tr("Export tasks as CSV", "خروجی CSV کارها")) }
                TextButton({ kind = "projects"; save.launch("projects.csv") }) { Text(tr("Export projects as CSV", "خروجی CSV پروژه‌ها")) }
            } else pending?.let { data ->
                Text("${data.getJSONArray("projects").length()} ${tr("projects,", "پروژه،")} ${data.getJSONArray("sections").length()} ${tr("sections,", "سکشن و")} ${data.getJSONArray("tasks").length()} ${tr("tasks,", "کار و")} ${data.getJSONArray("notes").length()} ${tr("notes", "یادداشت")}".faDigits())
                if (!replacing) {
                    Button({ run { Backup.restore(ctx,db,data,false); null } }) { Text(tr("Merge with current data", "ادغام با داده‌های کنونی")) }
                    TextButton({ replacing = true }) { Text(tr("Replace all", "جایگزینی کامل")) }
                } else {
                    Text(tr("Current tasks and projects will be replaced. A local backup is created first.", "کارها و پروژه‌های کنونی جایگزین می‌شوند. پیش از شروع نسخهٔ محلی ساخته می‌شود."))
                    Field(tr("Type REPLACE to confirm", "برای تأیید «جایگزینی» را بنویسید"), confirm) { confirm = it }
                    Button({ run { Backup.restore(ctx,db,data,true); null } },enabled = confirm == tr("REPLACE", "جایگزینی")) { Text(tr("Confirm replacement", "تأیید جایگزینی")) }
                }
                TextButton({ pending = null; replacing = false; report = "" }) { Text(tr("Cancel", "انصراف")) }
            }
            Text(report)
        }
    }, confirmButton = { TextButton(close,enabled = !busy) { Text(tr("Back", "بازگشت")) } })
}
