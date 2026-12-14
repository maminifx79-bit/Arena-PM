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
