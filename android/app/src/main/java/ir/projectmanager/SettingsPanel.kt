package ir.projectmanager

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun SettingsPanel(dao: Records, prefs: Map<String,String>, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var about by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf(UiLanguage.code) }
    var name by remember { mutableStateOf(prefs["name"].orEmpty()) }
    var theme by remember { mutableStateOf(prefs["theme"] ?: "system") }
    var zone by remember { mutableStateOf(prefs["timezone"] ?: "Asia/Tehran") }
    var digest by remember { mutableStateOf(prefs["digest"] != "false") }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var profile by remember { mutableStateOf(ctx.alertProfile()) }
    var clocks by remember { mutableStateOf(DayParts.times.mapValues { DayParts.clock(prefs,it.key).toString() }) }
    var alsoDue by remember { mutableStateOf(prefs["alsoDue"] != "false") }
    var undated by remember { mutableStateOf(prefs["undated"] == "on") }
    var automatic by remember { mutableStateOf(prefs["automatic"] ?: "0") }
    var snooze by remember { mutableStateOf(prefs["snooze"] ?: "10") }
    var digestHour by remember { mutableStateOf(prefs["digestHour"] ?: "9") }
    var autoFile by remember { mutableStateOf(prefs["autoFile"] != "false") }
    var enhanced by remember { mutableStateOf(prefs["speech.enhanced"] == "true") }
    var onlineAssist by remember(prefs["online.assist"]) { mutableStateOf(prefs["online.assist"] == "true") }
    var onlineSetup by remember { mutableStateOf(false) }
    var vaultVersion by remember { mutableIntStateOf(0) }
    var onlineConfigured by remember { mutableStateOf(false) }
    LaunchedEffect(vaultVersion, onlineAssist) {
        onlineConfigured = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            CloudVault.hasCustomProvider(ctx)
        }
    }
    var glossary by remember { mutableStateOf(prefs["speech.dictionary"].orEmpty()) }
    val validGlossary = remember(glossary) { SpeechDictionary(glossary).valid }
    var compact by remember { mutableStateOf(prefs["compact"] != "false") }
    var continuous by remember { mutableStateOf(prefs["continuous"] != "false") }
    var backup by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var storageStats by remember { mutableStateOf<StorageStats?>(null) }
    var cleaningStorage by remember { mutableStateOf(false) }
    var storageNote by remember { mutableStateOf("") }
    LaunchedEffect(backup) {
        if (!backup) {
            storageStats = AppStorage.measure(ctx)
        }
    }
    val learnedStats = remember(prefs[AdaptiveMemory.KEY_WORDS], prefs[AdaptiveMemory.KEY_PROJECTS], prefs[AdaptiveMemory.KEY_PATTERNS]) {
        AdaptiveMemory.stats(prefs)
    }
    BackHandler(enabled = !busy && !onlineSetup && !guide && !about && !backup) { close() }
    FullscreenOverlay {
        if (onlineSetup) OnlineSetupDialog(dao, onlineAssist, { onlineSetup = false }) { enabled ->
            onlineSetup = false
            vaultVersion++
            onlineAssist = enabled
        } else if (guide) SpeechGuidePanel { guide = false }
        else if (about) AboutPanel { about = false }
        else Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Settings", "تنظیمات"),Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                    TextButton(close, enabled = !busy) { Text(tr("Cancel", "انصراف")) }
                    Button({
                        busy = true
                        scope.launch {
                            runCatching { dao.configure(theme,zone,digest,name.trim())
                                dao.storeSettings(listOf(Setting("online.assist",onlineAssist.toString()),Setting("speech.enhanced",enhanced.toString()),Setting("speech.dictionary",glossary),Setting("autoFile",autoFile.toString()),Setting("automatic",automatic),Setting("snooze",snooze),Setting("digestHour",digestHour),Setting("compact",compact.toString()),Setting("continuous",continuous.toString()),Setting("alsoDue",alsoDue.toString()),Setting("undated",if (undated) "on" else "off")) + clocks.map { Setting("clock.${it.key}",it.value) })
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { profile.save(ctx) }
                            }.onSuccess {
                                    close()
                                    if (language != UiLanguage.code) UiLanguage.apply(ctx,language)
                                }
                                .onFailure { busy = false; message = tr("Could not save.", "ذخیره ممکن نشد.") }
                        }
                    }, modifier = Modifier.testTag("saveSettings"), enabled = !busy && validGlossary) { Text(tr("Save", "ذخیره")) }
                }
                PermissionSetup()
                if (message.isNotBlank()) Text(message,color = MaterialTheme.colorScheme.error)
                Text(tr("Language", "زبان"),style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((code,label) in listOf("en" to "English", "fa" to "فارسی")) {
                        FilterChip(language == code, { language = code }, label = { Text(label) },
                            modifier = Modifier.testTag("language-$code"), enabled = !busy)
                    }
                }
                OutlinedButton({ about = true },Modifier.fillMaxWidth().testTag("about")) {
                    Text(tr("About Project Manager", "دربارهٔ Project Manager"))
                }
                OutlinedButton({ guide = true },Modifier.fillMaxWidth().testTag("speechGuide")) { Text(tr("Persian voice guide", "راهنمای فرمان‌های گفتاری")) }
                Field(tr("Display name", "نام نمایشی"),name) { name = it.take(50) }
                Choice(tr("Theme", "ظاهر"),theme,mapOf("system" to tr("System", "سیستم"), "light" to tr("Light", "روشن"), "dark" to tr("Dark", "تاریک"))) { theme = it }
                Choice(tr("Time zone", "منطقهٔ زمانی"),zone,mapOf("Asia/Tehran" to tr("Tehran", "تهران"), "Europe/Istanbul" to tr("Istanbul", "استانبول"), "Asia/Dubai" to tr("Dubai", "دبی"), "Europe/London" to tr("London", "لندن"), "UTC" to "UTC")) { zone = it }
                Text(tr("Changing the time zone keeps local dates and times for open tasks and recalculates their reminders.", "با تغییر منطقه، تاریخ و ساعت محلی کارهای باز ثابت می‌ماند و زمان یادآورها دوباره محاسبه می‌شود."))
                HorizontalDivider()
                Text(tr("Smart Online + Adaptive Mode", "حالت هوشمند آنلاین + خودآموز"),style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Automatic internet assistance (zero setup)", "اتصال هوشمند خودکار به اینترنت (بدون نیاز به تنظیم)"),Modifier.weight(1f))
                    Switch(onlineAssist, { checked ->
                        onlineAssist = checked
                    }, modifier = Modifier.testTag("settingsOnlineSwitch"))
                }
                Text(tr("When ON, speech and Persian text use online recognition and lexical checks automatically and teach the offline engine over time. When OFF, zero internet requests are made.",
                    "وقتی روشن است، گفتار و متن فارسی به‌صورت خودکار با اینترنت دقیق‌تر می‌شوند و موتور آفلاین از اصلاح‌ها یاد می‌گیرد. وقتی خاموش است، هیچ ارتباط اینترنتی برقرار نمی‌شود."),style=MaterialTheme.typography.bodySmall)
                Text(
                    tr("Learned on device: ${learnedStats.words} words · ${learnedStats.projectLinks} project links · ${learnedStats.patterns} patterns",
                        "یادگرفته در دستگاه: ${learnedStats.words} واژه · ${learnedStats.projectLinks} پیوند پروژه · ${learnedStats.patterns} الگو").faDigits(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                if (learnedStats.words > 0 || learnedStats.projectLinks > 0 || learnedStats.patterns > 0) {
                    TextButton({
                        scope.launch {
                            dao.storeSettings(listOf(Setting(AdaptiveMemory.KEY_WORDS, ""), Setting(AdaptiveMemory.KEY_PROJECTS, ""), Setting(AdaptiveMemory.KEY_PATTERNS, "")))
                        }
                    }, modifier = Modifier.testTag("resetAdaptiveMemory")) {
                        Text(tr("Reset learned memory", "پاک کردن حافظهٔ خودآموز"))
                    }
                }
                OutlinedButton({ onlineSetup = true },Modifier.fillMaxWidth().testTag("configureOnlineAi")) {
                    Text(if (onlineConfigured) tr("Custom endpoint active (optional)", "سرویس اختصاصی فعال است (اختیاری)")
                    else tr("Optional custom AI server / API key", "تنظیم سرور یا کلید اختصاصی (اختیاری)"))
                }
                HorizontalDivider()
                Text(tr("Persian speech & quick add", "گفتار و ثبت سریع"),style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("File tasks automatically after dictation", "ثبت و دسته‌بندی خودکار پس از پایان گفتار"),Modifier.weight(1f)); Switch(autoFile,{ autoFile = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Keep listening through pauses for up to 3 minutes", "ادامهٔ گفتار بعد از مکث تا ۳ دقیقه"),Modifier.weight(1f)); Switch(continuous,{ continuous = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Shorten task titles", "خلاصه‌سازی عنوان‌ها"),Modifier.weight(1f)); Switch(compact,{ compact = it }) }
                HorizontalDivider()
                Text(tr("After dictation, scroll through the readings and tap a phrase to replace it. Tap the pencil to edit even without suggestions. Use Review to move between uncertain phrases.",
                    "بعد از دیکته، پیشنهادها را به طرفین بکشید و عبارت درست را لمس کنید. برای ویرایش حتی بدون پیشنهاد، مداد و برای رفتن به عبارت بعدی، مرور را بزنید."),style=MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Extra offline speech suggestions", "پیشنهادهای بیشتر گفتار آفلاین"),Modifier.weight(1f))
                    Switch(enhanced,{ enhanced = it })
                }
                Text(tr("Recheck uncertain phrases up to 8 seconds at two speeds in tasks and notes. Uses more battery and may delay transcription.",
                    "در کار و یادداشت، عبارت نامطمئن تا ۸ ثانیه با دو سرعت دیگر بررسی می‌شود. مصرف باتری و زمان پردازش بیشتر می‌شود."),style=MaterialTheme.typography.bodySmall)
                EditorOutline(glossary,{ if (it.length <= 4000) glossary = it },
                    Modifier.fillMaxWidth().testTag("speechDictionary"),limit = 4000,minLines = 2,maxLines = 5,
                    isError = !validGlossary, label = { Text(tr("Personal speech dictionary", "واژه‌نامهٔ شخصی گفتار")) },
                    placeholder = { Text("آوا ی کار = آوای کار") },
                    supportingText = { Text(if (validGlossary)
                        tr("Tasks and notes • One per line: heard = intended. Up to 80 phrases. Corrected tasks require review.",
                            "کار و یادداشت • هر خط: آنچه شنیده شد = عبارت درست. تا ۸۰ مورد. کار اصلاح‌شده نیاز به بازبینی دارد.")
                        else tr("Use unique pairs, up to 80 characters per side.", "هر دو طرف را بنویسید؛ بدون تکرار، حداکثر ۸۰ نویسه در هر طرف.")) })
                Text(tr("Notifications", "اعلان‌ها"),style = MaterialTheme.typography.titleMedium)
                Choice(tr("Default reminder for timed tasks", "یادآور خودکار برای کار زمان‌دار"),automatic,mapOf("off" to tr("Off", "خاموش"),"0" to tr("At due time", "سر موعد"),"-10" to tr("10 minutes before", "۱۰ دقیقه قبل"),"-30" to tr("30 minutes before", "نیم ساعت قبل"),"-60" to tr("1 hour before", "یک ساعت قبل"),"-1440" to tr("1 day before", "یک روز قبل"))) { automatic = it }
                if (automatic != "off") AlertSwitch(tr("Also notify at the due time after advance reminders","علاوه بر هشدار قبلی، سر موعد هم اعلان بده"),alsoDue) { alsoDue = it }
                AlertSwitch(tr("Schedule undated inbox entries for today", "برای کارهای بدون تاریخ ورودی هم موعد بگذار"),undated) { undated = it }
                ClockOptions(clocks) { clocks = it }
                SoundOptions(profile) { profile = it }
                Choice(tr("Snooze", "تعویق"),snooze,listOf(5,10,15,30,60,120).associate { it.toString() to tr("$it min", "$it دقیقه").faDigits() }) { snooze = it }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("Overdue summary", "خلاصهٔ عقب‌افتاده‌ها"),Modifier.weight(1f)); Switch(digest,{ digest = it }) }
                if (digest) Choice(tr("Starting at", "از ساعت"),digestHour,(0..23).associate { it.toString() to "$it:00".faDigits() }) { digestHour = it }
                TextButton({ android.widget.Toast.makeText(ctx,if (ctx.postReminder(sampleProfile = profile)) tr("Test notification sent", "اعلان آزمایشی ارسال شد") else tr("Check notification permission and reminder channels", "اجازهٔ اعلان و کانال یادآورها را بررسی کنید"),android.widget.Toast.LENGTH_LONG).show() }) { Text(tr("Send test notification", "ارسال اعلان آزمایشی")) }
                TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,ctx.packageName)) } }) { Text(tr("Notification sounds and channels", "صدا و کانال‌های اعلان گوشی")) }
                ReminderAccess(showChannels = true)
                XiaomiReminderGuide()
                HorizontalDivider()
                OutlinedButton({ backup = true },Modifier.fillMaxWidth()) { Text(tr("Backup, restore & CSV", "پشتیبان‌گیری، بازیابی و CSV")) }
                HorizontalDivider()
                Text(tr("Storage & cache", "فضای ذخیره‌سازی و کش"),style = MaterialTheme.typography.titleMedium)
                fun formatBytes(bytes: Long): String = when {
                    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
                    bytes >= 1024L -> "${(bytes + 512L) / 1024L} KB"
                    else -> "$bytes B"
                }
                val stats = storageStats
                if (stats != null) {
                    Text(
                        tr(
                            "Database: ${formatBytes(stats.dbBytes + stats.walBytes)} · Auto-backups: ${formatBytes(stats.backupBytes)} · Offline voice cache: ${formatBytes(stats.reclaimableSpeechBytes)}",
                            "پایگاه داده: ${formatBytes(stats.dbBytes + stats.walBytes)} · پشتیبان خودکار: ${formatBytes(stats.backupBytes)} · کش گفتار آفلاین: ${formatBytes(stats.reclaimableSpeechBytes)}"
                        ).faDigits(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (storageNote.isNotEmpty()) {
                    Text(storageNote.faDigits(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                OutlinedButton(
                    onClick = {
                        if (cleaningStorage) return@OutlinedButton
                        cleaningStorage = true
                        storageNote = ""
                        scope.launch {
                            try {
                                val appStore = (ctx.applicationContext as? ProjectManagerApp)?.store
                                val freed = if (appStore != null) AppStorage.cleanAndCompact(ctx, appStore)
                                else PersianModel.clearExtractedCache(ctx, includeVosk = true) + Backup.pruneAutoBackups(ctx, keepLatest = 1)
                                storageStats = AppStorage.measure(ctx)
                                storageNote = if (freed > 0L) tr(
                                    "Freed ${formatBytes(freed)}. Offline voice reloads automatically when needed.",
                                    "${formatBytes(freed)} فضا آزاد شد. مدل گفتار در صورت نیاز دوباره به‌صورت خودکار آماده می‌شود."
                                ) else tr("Storage is already clean.", "فضای برنامه از قبل بهینه است.")
                            } finally {
                                cleaningStorage = false
                            }
                        }
                    },
                    enabled = !cleaningStorage,
                    modifier = Modifier.fillMaxWidth().testTag("cleanAppStorage"),
                ) {
                    Text(if (cleaningStorage) tr("Cleaning...", "در حال بهینه‌سازی...") else tr("Free cache & compact database", "پاک‌سازی کش و فشرده‌سازی پایگاه داده"))
                }
                HorizontalDivider()
            }
        }
        if (backup) BackupPanel { backup = false }
    }
}
