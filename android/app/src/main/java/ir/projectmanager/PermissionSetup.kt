package ir.projectmanager

import android.Manifest.permission.POST_NOTIFICATIONS
import android.Manifest.permission.RECORD_AUDIO
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

// Normal permissions (boot, vibration, wake lock) are granted at install.
// Exact alarms are special access, never a runtime permission request.
internal fun runtimeAccess(api: Int, hasMic: Boolean, micGranted: Boolean, postGranted: Boolean) = buildList {
    if (api >= 33 && !postGranted) add(POST_NOTIFICATIONS)
    if (hasMic && !micGranted) add(RECORD_AUDIO)
}

internal fun Context.openAccessSettings(intent: Intent) {
    val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    if (runCatching { startActivity(intent) }.isSuccess) return
    if (runCatching { startActivity(details) }.isSuccess) return
    Toast.makeText(this,tr("Open App info from the app icon.","روی نماد برنامه نگه دارید و اطلاعات برنامه را باز کنید."),Toast.LENGTH_LONG).show()
}

@Composable
internal fun PermissionSetup(firstRun: Boolean = false) {
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences("device-access",Context.MODE_PRIVATE) }
    var dismissed by remember { mutableStateOf(firstRun && prefs.getBoolean("dismissed",false)) }
    var open by rememberSaveable { mutableStateOf(false) }
    if (dismissed && !open) return
    fun finish() {
        open = false
        if (firstRun) {
            dismissed = true
            prefs.edit().putBoolean("dismissed",true).apply()
        }
    }
    if (!firstRun) {
        OutlinedButton({ open = true },Modifier.fillMaxWidth().testTag("accessSettings")) {
            Text(tr("Check app permissions","بررسی مجوزهای برنامه"))
        }
        if (!open) return
    }
    var revision by remember { mutableIntStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        revision++
        (ctx.applicationContext as ProjectManagerApp).requestAlertRefresh()
    }
    val access = reminderPermissions(showChannels = true,revision = revision) ?: return
    val hasMic = access.hasMic
    val missing = access.missing
    val ready = missing.isEmpty() && access.allowed && access.exact && access.blocked.isEmpty()
    if (firstRun && !open && !ready) {
        Row(Modifier.fillMaxWidth(),verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Button({ open = true },Modifier.weight(1f).testTag("setupAccess")) {
                Text(tr("Set up reminders and voice","راه‌اندازی یادآورها و گفتار"))
            }
            TextButton({ finish() }) { Text(tr("Later","بعداً")) }
        }
    }
    if (!open) return
    AlertDialog(onDismissRequest = { finish() },title = { ExcludeWindowScrollCapture(); Text(tr("App permissions","مجوزهای برنامه")) },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Notifications deliver reminders. The microphone is only used when you start dictation. You can skip either and keep typing.",
                "اعلان برای یادآوری است. میکروفون فقط وقتی خودتان گفتار را شروع کنید استفاده می‌شود. می‌توانید هرکدام را رد کنید و همچنان تایپ کنید."))
            if (hasMic) Text(if (RECORD_AUDIO in missing) tr("Microphone: not granted","میکروفون: مجوز ندارد") else tr("Microphone: allowed","میکروفون: مجاز"))
            if (missing.isNotEmpty()) Button({ launcher.launch(missing.toTypedArray()) },Modifier.fillMaxWidth().testTag("requestAccess")) {
                Text(tr("Request missing permissions","درخواست مجوزهای لازم"))
            }
            ReminderControls(access, requestNotifications = null)
            if (ready) Text(tr("Required permissions granted","مجوزهای لازم داده شده‌اند"),Modifier.testTag("accessGranted"))
            Text(tr("If no prompt appears, check Permissions in App info. Battery and lock screen options depend on your phone.",
                "اگر درخواستی ظاهر نشد، بخش مجوزها را در اطلاعات برنامه بررسی کنید. گزینه‌های باتری و نمایش روی قفل به گوشی بستگی دارند."))
            TextButton({ ctx.openAccessSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${ctx.packageName}"))) }) {
                Text(tr("App info & permissions","اطلاعات و مجوزهای برنامه"))
            }
            XiaomiReminderGuide()
        }
    },confirmButton = { TextButton({ finish() },Modifier.testTag("closeAccess")) { Text(tr("Close","بستن")) } })
}
