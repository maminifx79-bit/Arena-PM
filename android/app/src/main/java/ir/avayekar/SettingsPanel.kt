package ir.avayekar

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

@Composable
fun SettingsPanel(dao: Records, prefs: Map<String,String>, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(prefs["name"].orEmpty()) }
    var theme by remember { mutableStateOf(prefs["theme"] ?: "system") }
    var zone by remember { mutableStateOf(prefs["timezone"] ?: "Asia/Tehran") }
    var digest by remember { mutableStateOf(prefs["digest"] != "false") }
    var cloud by remember { mutableStateOf(false) }
    var backup by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    Dialog({ if (!busy) close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("تنظیمات",Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                    TextButton(close, enabled = !busy) { Text("انصراف") }
                    Button({
                        busy = true
                        scope.launch {
                            runCatching { dao.configure(theme,zone,digest,name.trim()) }.onSuccess { close() }
                                .onFailure { busy = false; message = "ذخیره ممکن نشد." }
                        }
                    }, enabled = !busy) { Text("ذخیره") }
                }
                if (message.isNotBlank()) Text(message,color = MaterialTheme.colorScheme.error)
                Field("نام نمایشی",name) { name = it.take(50) }
                Choice("ظاهر",theme,mapOf("system" to "سیستم", "light" to "روشن", "dark" to "تاریک")) { theme = it }
                Choice("منطقهٔ زمانی",zone,mapOf("Asia/Tehran" to "تهران", "Europe/Istanbul" to "استانبول", "Asia/Dubai" to "دبی", "Europe/London" to "لندن", "UTC" to "UTC")) { zone = it }
                Text("با تغییر منطقه، تاریخ و ساعت محلی کارهای باز ثابت می‌ماند و زمان یادآورها دوباره محاسبه می‌شود.")
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(digest,{ digest = it }); Text("خلاصهٔ روزانهٔ عقب‌افتاده‌ها از ساعت ۹") }
                ReminderAccess()
                HorizontalDivider()
                OutlinedButton({ cloud = true },Modifier.fillMaxWidth()) { Text("پردازش صوتی و هزینه") }
                OutlinedButton({ backup = true },Modifier.fillMaxWidth()) { Text("پشتیبان‌گیری، بازیابی و CSV") }
                HorizontalDivider()
                Text("دربارهٔ آوای کار • نسخهٔ توسعه",style = MaterialTheme.typography.titleMedium)
                Text("کارها روی گوشی نگهداری می‌شوند. تبدیل گفتار نیاز به سرور شخصی دارد. کارهای حذف‌شده پس از ۳۰ روز از سطل پاک می‌شوند. محدودیت باتری دستگاه می‌تواند اعلان را به تأخیر بیندازد.")
            }
        }
        if (cloud) CloudSettings { cloud = false }
        if (backup) BackupPanel { backup = false }
    }
}
