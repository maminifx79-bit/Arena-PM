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
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var automatic by remember { mutableStateOf(prefs["automatic"] ?: "0") }
    var snooze by remember { mutableStateOf(prefs["snooze"] ?: "10") }
    var digestHour by remember { mutableStateOf(prefs["digestHour"] ?: "9") }
    var autoFile by remember { mutableStateOf(prefs["autoFile"] != "false") }
    var compact by remember { mutableStateOf(prefs["compact"] != "false") }
    var continuous by remember { mutableStateOf(prefs["continuous"] != "false") }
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
                            runCatching { dao.configure(theme,zone,digest,name.trim())
                                dao.storeSettings(listOf(Setting("autoFile",autoFile.toString()),Setting("automatic",automatic),Setting("snooze",snooze),Setting("digestHour",digestHour),Setting("compact",compact.toString()),Setting("continuous",continuous.toString()))) }.onSuccess { close() }
                                .onFailure { busy = false; message = "ذخیره ممکن نشد." }
                        }
                    }, enabled = !busy) { Text("ذخیره") }
                }
                if (message.isNotBlank()) Text(message,color = MaterialTheme.colorScheme.error)
                Field("نام نمایشی",name) { name = it.take(50) }
                Choice("ظاهر",theme,mapOf("system" to "سیستم", "light" to "روشن", "dark" to "تاریک")) { theme = it }
                Choice("منطقهٔ زمانی",zone,mapOf("Asia/Tehran" to "تهران", "Europe/Istanbul" to "استانبول", "Asia/Dubai" to "دبی", "Europe/London" to "لندن", "UTC" to "UTC")) { zone = it }
                Text("با تغییر منطقه، تاریخ و ساعت محلی کارهای باز ثابت می‌ماند و زمان یادآورها دوباره محاسبه می‌شود.")
                HorizontalDivider()
                Text("گفتار و ثبت سریع",style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) { Text("ثبت و دسته‌بندی خودکار پس از پایان گفتار",Modifier.weight(1f)); Switch(autoFile,{ autoFile = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("ادامهٔ گفتار بعد از مکث تا ۹۰ ثانیه",Modifier.weight(1f)); Switch(continuous,{ continuous = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("خلاصه‌سازی عنوان‌ها",Modifier.weight(1f)); Switch(compact,{ compact = it }) }
                HorizontalDivider()
                Text("اعلان‌ها",style = MaterialTheme.typography.titleMedium)
                Choice("یادآور خودکار برای کار زمان‌دار",automatic,mapOf("off" to "خاموش","0" to "سر موعد","-10" to "۱۰ دقیقه قبل","-30" to "نیم ساعت قبل","-60" to "یک ساعت قبل","-1440" to "یک روز قبل")) { automatic = it }
                Choice("تعویق",snooze,listOf(5,10,15,30,60,120).associate { it.toString() to "$it دقیقه".faDigits() }) { snooze = it }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("خلاصهٔ عقب‌افتاده‌ها",Modifier.weight(1f)); Switch(digest,{ digest = it }) }
                if (digest) Choice("از ساعت",digestHour,(0..23).associate { it.toString() to "$it:00".faDigits() }) { digestHour = it }
                TextButton({ android.widget.Toast.makeText(ctx,if (ctx.postReminder()) "اعلان آزمایشی ارسال شد" else "اجازهٔ اعلان و کانال یادآورها را بررسی کنید",android.widget.Toast.LENGTH_LONG).show() }) { Text("ارسال اعلان آزمایشی") }
                TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)) } }) { Text("صدا و کانال‌های اعلان گوشی") }
                ReminderAccess(showChannels = true)
                HorizontalDivider()
                OutlinedButton({ backup = true },Modifier.fillMaxWidth()) { Text("پشتیبان‌گیری، بازیابی و CSV") }
                HorizontalDivider()
                Text("دربارهٔ آوای کار",style = MaterialTheme.typography.titleMedium)
                Text("کارها روی گوشی نگهداری می‌شوند. تبدیل صدا به متن با مدل فارسی داخلی Vosk، بدون اینترنت و بدون ذخیرهٔ فایل صوتی انجام می‌شود. بار اول، برای آماده‌سازی مدل حدود ۱۱۰ مگابایت فضای خالی لازم است. دسته‌بندی کارها روی گوشی انجام می‌شود. کارهای حذف‌شده پس از ۳۰ روز از سطل پاک می‌شوند. محدودیت باتری دستگاه می‌تواند اعلان را به تأخیر بیندازد.")
            }
        }
        if (backup) BackupPanel { backup = false }
    }
}
