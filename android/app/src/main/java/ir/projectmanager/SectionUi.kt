package ir.projectmanager

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun SectionChoice(rows: List<Section>, project: String?, selected: String?, pick: (String?) -> Unit) {
    val valid = rows.filter { it.project_id == project && (!it.archived || it.id == selected) }
    if (valid.isNotEmpty()) Choice(tr("Section", "سکشن"),selected.orEmpty(),mapOf("" to tr("No section", "بدون سکشن")) + valid.associate { it.id to it.name }) { pick(it.ifBlank { null }) }
}

@Composable
fun SectionTitle(row: Section, count: Int, folded: Boolean, toggle: () -> Unit, add: () -> Unit,
                 edit: (Boolean) -> Unit, dao: Records) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    val inlineMenu = android.os.Build.VERSION.SDK_INT == android.os.Build.VERSION_CODES.R
    val items: @Composable () -> Unit = {
        DropdownMenuItem(text = { Text(tr("Edit or move", "ویرایش یا انتقال")) },onClick = { menu = false; edit(false) })
        DropdownMenuItem(text = { Text(tr("Duplicate with tasks", "ساخت کپی با کارها")) },onClick = { menu = false; edit(true) })
        for (delta in listOf(-1,1)) DropdownMenuItem(text = { Text(if (delta < 0) tr("Move up", "بالاتر") else tr("Move down", "پایین‌تر")) },onClick = { menu = false; scope.launch { dao.reorderSection(row,delta) } })
        DropdownMenuItem(text = { Text(if (row.archived) tr("Unarchive", "بازگرداندن") else tr("Archive", "بایگانی")) },onClick = { menu = false; scope.launch { dao.saveSection(row.copy(archived = !row.archived)) } })
        DropdownMenuItem(text = { Text(tr("Delete section", "حذف سکشن"),color = MaterialTheme.colorScheme.error) },onClick = { menu = false; remove = true })
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp),verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = toggle), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (folded) Icons.Rounded.KeyboardArrowLeft else Icons.Rounded.ExpandMore,tr("Expand or collapse", "باز و بسته کردن"),tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(row.name,Modifier.weight(1f,fill = false).padding(horizontal = 6.dp),fontWeight = FontWeight.Bold,maxLines = 1,overflow = TextOverflow.Ellipsis)
                Text(if (row.archived) tr("Archive", "بایگانی") else count.toString().faDigits(),style = MaterialTheme.typography.labelMedium,color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!row.archived) IconButton(add) { Icon(Icons.Rounded.Add,tr("Add to ${row.name}", "افزودن به ${row.name}"),tint = MaterialTheme.colorScheme.primary) }
            Box {
                IconButton({ menu = if (inlineMenu) !menu else true }) { Icon(Icons.Rounded.MoreHoriz,tr("Manage ${row.name}", "مدیریت ${row.name}")) }
                if (!inlineMenu) DropdownMenu(menu,{ menu = false }) { items() }
            }
        }
        if (inlineMenu && menu) {
            Surface(
                Modifier.fillMaxWidth().padding(bottom = 6.dp),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                tonalElevation = 3.dp,
                shadowElevation = 4.dp,
            ) {
                Column(Modifier.padding(vertical = 4.dp)) { items() }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    if (remove) AlertDialog(onDismissRequest = { remove = false },title = { ExcludeWindowScrollCapture(); Text(tr("Delete ${row.name}?", "حذف ${row.name}؟")) },
        text = { Text(tr("Its tasks will stay in this project without a section.", "کارهای آن در همین پروژه و بدون سکشن باقی می‌مانند.")) },
        confirmButton = { TextButton({ remove = false; scope.launch { dao.removeSection(row.id) } }) { Text(tr("Delete section", "حذف سکشن")) } },
        dismissButton = { TextButton({ remove = false }) { Text(tr("Cancel", "انصراف")) } })
}

@Composable
fun SectionDialog(row: Section, duplicate: Boolean, projects: List<Project>, dao: Records, close: () -> Unit) {
    var name by remember { mutableStateOf(if (duplicate) tr("Copy of ${row.name}", "کپی ${row.name}") else row.name) }
    var owner by remember { mutableStateOf(row.project_id) }
    var error by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = { if (!busy) close() },title = { ExcludeWindowScrollCapture(); Text(if (duplicate) tr("Duplicate section", "کپی سکشن") else if (row.name.isBlank()) tr("New section", "سکشن جدید") else tr("Edit section", "ویرایش سکشن")) },text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EditorOutline(name,{ name = it.take(80); error = false },Modifier.testTag("sectionName"),limit=80,label = { Text(tr("Section name", "نام سکشن")) },singleLine = true)
            Choice(tr("Project", "پروژه"),owner,projects.filterNot { it.is_archived }.associate { it.id to it.displayName }) { owner = it }
            if (owner != row.project_id && !duplicate) Text(tr("All tasks in this section will move with it.", "همهٔ کارهای سکشن هم منتقل می‌شوند."))
            if (error) Text(tr("Check the name and project. Section names must be unique.", "نام و پروژه را بررسی کنید؛ نام سکشن باید یکتا باشد."),color = MaterialTheme.colorScheme.error)
        }
    },confirmButton = { Button({
        busy = true
        scope.launch {
            runCatching { dao.saveSection(row.copy(project_id = owner,name = name),duplicate) }
                .onSuccess { close() }.onFailure { error = true; busy = false }
        }
    },enabled = !busy && name.isNotBlank(),modifier = Modifier.testTag("saveSection")) { Text(tr("Save", "ذخیره")) } },dismissButton = { TextButton(close,enabled = !busy) { Text(tr("Cancel", "انصراف")) } })
}
