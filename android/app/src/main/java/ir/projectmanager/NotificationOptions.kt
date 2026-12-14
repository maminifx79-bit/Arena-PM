package ir.projectmanager

import android.content.Intent
import android.media.Ringtone
import android.media.RingtoneManager
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.time.LocalTime

@Composable
internal fun AlertSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) { Text(label,Modifier.weight(1f)); Switch(checked,change) }
}

@Composable
internal fun ClockOptions(values: Map<String,String>, update: (Map<String,String>) -> Unit) {
    val ctx = LocalContext.current
    val labels = listOf(tr("No hour specified","بدون ساعت"),tr("Early morning","صبح زود"),tr("Morning","صبح"),
        tr("Noon","ظهر"),tr("Afternoon","بعدازظهر"),tr("Evening","عصر"),tr("Night","شب"))
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton({ expanded = !expanded },Modifier.fillMaxWidth().testTag("clockOptions")) {
        Text(tr("Default times by part of day", "ساعت‌های پیش‌فرض روز"))
    }
    if (expanded) {
        Text(tr("Used for new tasks only. An explicit time takes priority.","فقط برای کارهای جدید؛ ساعت دقیق همیشه اولویت دارد."))
        DayParts.times.keys.forEachIndexed { i, key ->
            val time = LocalTime.parse(values.getValue(key))
            OutlinedButton({
                android.app.TimePickerDialog(ctx,{ _,hour,minute ->
                    update(values + (key to LocalTime.of(hour,minute).toString()))
                },time.hour,time.minute,true).show()
            },Modifier.fillMaxWidth().testTag("clock.$key")) {
                Text(labels[i],Modifier.weight(1f)); Text(time.toString().faDigits())
            }
        }
        TextButton({ update(DayParts.times) }) { Text(tr("Reset times","بازنشانی ساعت‌ها")) }
    }
}

@Composable
internal fun SoundOptions(value: AlertProfile, update: (AlertProfile) -> Unit) {
    val ctx = LocalContext.current
    var playing by remember { mutableStateOf<Ringtone?>(null) }
    var expanded by remember { mutableStateOf(false) }
    DisposableEffect(ctx) { onDispose { playing?.stop() } }
    OutlinedButton({ expanded = !expanded; playing?.stop() },Modifier.fillMaxWidth().testTag("soundOptions")) {
        Text(tr("Ringtones, vibration & lock screen","زنگ‌ها، لرزش و صفحهٔ قفل"))
    }
    if (!expanded) return
    Text(tr("Preview a tone, then save settings. Android channel settings and Do Not Disturb take priority.",
        "برای شنیدن نمونه، پخش را بزنید و سپس تنظیمات را ذخیره کنید. تنظیمات کانال گوشی و حالت مزاحم نشوید اولویت دارند."))
    for ((kind,name) in alertKinds) {
        val tone = value.tone(kind)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                Choice(name,tone,tones) {
                    playing?.stop()
                    update(value.copy(sounds = value.sounds + (kind to it)))
                }
            }
            TextButton({
                playing?.stop()
                runCatching {
                    playing = RingtoneManager.getRingtone(ctx,ctx.toneUri(tone))
                    requireNotNull(playing).play()
                }.onFailure { android.widget.Toast.makeText(ctx,tr("Cannot play this tone","پخش این صدا ممکن نیست"),android.widget.Toast.LENGTH_SHORT).show() }
            },enabled = tone != "silent") { Text(tr("Play","پخش")) }
        }
    }
    AlertSwitch(tr("Vibrate", "لرزش"),value.vibrate) { update(value.copy(vibrate = it)) }
    AlertSwitch(tr("Show content on lock screen", "نمایش متن روی صفحهٔ قفل"),value.publicText) { update(value.copy(publicText = it)) }
    Text(tr("When off, a private preview is provided. Enable lock screen notifications on your phone. Allow background activity if reminders are delayed.",
        "در حالت خاموش، پیش‌نمایش خصوصی فرستاده می‌شود. اعلان صفحهٔ قفل را در گوشی هم فعال کنید. اگر اعلان تأخیر دارد، فعالیت پس‌زمینه را مجاز کنید."))
    TextButton({ runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:${ctx.packageName}"))) } }) {
        Text(tr("App battery & background settings","باتری و فعالیت پس‌زمینهٔ برنامه"))
    }
    TextButton({ runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)) } }) {
        Text(tr("Phone volume & Do Not Disturb","بلندی صدای گوشی و مزاحم نشوید"))
    }
}

@Composable
internal fun XiaomiReminderGuide() {
    val brand = android.os.Build.BRAND
    if (listOf(brand, android.os.Build.MANUFACTURER).none { it.lowercase() in setOf("xiaomi", "redmi", "poco") }) return
    val ctx = LocalContext.current
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    OutlinedButton({ expanded = !expanded }, Modifier.fillMaxWidth().testTag("xiaomiReminders")) {
        Text(tr("Xiaomi reminders · MIUI / HyperOS", "یادآورهای شیائومی · MIUI / HyperOS"))
    }
    if (!expanded) return
    val resume = reminderResumeRevision()
    val power by produceState<Pair<Boolean?, Boolean?>?>(null, ctx, resume) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val saver = runCatching { ctx.getSystemService(android.os.PowerManager::class.java).isPowerSaveMode }.getOrNull()
            val limited = runCatching { ctx.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted }.getOrNull()
            saver to limited
        }
    }
    power?.let { (saver, limited) ->
        Text(when (saver) {
            true -> tr("Phone battery saver: on", "ذخیرهٔ باتری گوشی: روشن")
            false -> tr("Phone battery saver: off", "ذخیرهٔ باتری گوشی: خاموش")
            null -> tr("Phone battery saver: unknown", "ذخیرهٔ باتری گوشی: نامشخص")
        })
        Text(when (limited) {
            true -> tr("Android restricts background activity. Reminders may be delayed.", "اندروید فعالیت پس‌زمینه را محدود کرده است. یادآور ممکن است دیر برسد.")
            false -> tr("Android reports no background restriction.", "اندروید محدودیتی برای فعالیت پس‌زمینه گزارش نمی‌کند.")
            null -> tr("Android background restriction: unknown", "محدودیت پس‌زمینهٔ اندروید: نامشخص")
        })
        if (saver == true) TextButton({
            runCatching { ctx.startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)) }.onFailure {
                android.widget.Toast.makeText(ctx, tr("Open Settings → Battery.", "در تنظیمات گوشی به بخش باتری بروید."), android.widget.Toast.LENGTH_LONG).show()
            }
        }) { Text(tr("Phone battery saver settings", "تنظیمات ذخیرهٔ باتری گوشی")) }
    }
    val app = remember(ctx) { ctx.applicationInfo.loadLabel(ctx.packageManager).toString() }
    Text(tr("Check $app manually. Android's permission indicators above do not verify Xiaomi settings.",
        "تنظیمات «$app» را دستی بررسی کنید. وضعیت مجوزهای اندروید در بالا، تنظیمات شیائومی را تأیید نمی‌کند."))
    Text(tr("1. Settings → Apps → Permissions → Background autostart (Autostart in MIUI). Enable this app.",
        "۱. در تنظیمات، بخش برنامه‌ها و سپس مجوزها، «شروع خودکار در پس‌زمینه» یا «شروع خودکار» را برای این برنامه روشن کنید."))
    TextButton({
        // Xiaomi's private settings screen is not exported on every ROM.
        val intent = Intent().setClassName("com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity")
        runCatching { ctx.startActivity(intent) }.onFailure {
            android.widget.Toast.makeText(ctx, tr("Search phone settings for Autostart.",
                "در تنظیمات گوشی «شروع خودکار» یا Autostart را جست‌وجو کنید."), android.widget.Toast.LENGTH_LONG).show()
        }
    }) { Text(tr("Open autostart list", "باز کردن فهرست شروع خودکار")) }
    Text(tr("2. If reminders are late, try Battery saver → No restrictions for this app only. This may increase battery use. Under Notifications, allow lock screen notifications and sound.",
        "۲. اگر اعلان دیر می‌رسد، در اطلاعات همین برنامه، ذخیرهٔ باتری را روی «بدون محدودیت» بگذارید. مصرف باتری ممکن است بیشتر شود. در بخش اعلان‌ها، نمایش روی صفحهٔ قفل و صدا را فعال کنید."))
    TextButton({
        runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.parse("package:${ctx.packageName}"))) }.onFailure {
            android.widget.Toast.makeText(ctx, tr("Long press the app icon and select App info.",
                "روی آیکون برنامه نگه دارید و اطلاعات برنامه را بزنید."), android.widget.Toast.LENGTH_LONG).show()
        }
    }) { Text(tr("App info: battery and notifications", "اطلاعات برنامه: باتری و اعلان‌ها")) }
    Text(tr("3. Save a reminder for three minutes from now. Go Home and lock the screen. Do not force stop the app.",
        "۳. یادآوری برای سه دقیقه بعد ذخیره کنید، به صفحهٔ اصلی بروید و گوشی را قفل کنید. توقف اجباری نزنید."))
}
