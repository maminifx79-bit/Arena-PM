package ir.projectmanager

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationCompat

internal val tones get() = linkedMapOf(
    "system" to tr("Phone default", "پیش‌فرض گوشی"), "silent" to tr("Silent", "بی‌صدا"),
    "dawn" to tr("Dawn", "سپیده"), "rain" to tr("Rain", "باران"), "pearl" to tr("Pearl", "مروارید"),
    "cedar" to tr("Cedar", "سرو"), "bell" to tr("Bell", "زنگوله"), "wave" to tr("Wave", "موج"),
    "star" to tr("Star", "ستاره"), "pulse" to tr("Pulse", "تپش"), "breeze" to tr("Breeze", "نسیم"),
    "glass" to tr("Glass", "بلور"), "piano" to tr("Piano", "پیانو"), "spring" to tr("Spring", "بهار"),
    "signal" to tr("Signal", "سیگنال"), "moon" to tr("Moon", "مهتاب"), "chord" to tr("Chord", "آکورد"), "flight" to tr("Flight", "پرواز"))
internal val alertKinds get() = linkedMapOf("reminders" to tr("Tasks","کارها"), "urgent" to tr("Urgent tasks","کارهای فوری"), "notes" to tr("Notes","یادداشت‌ها"), "late" to tr("Overdue summary","خلاصهٔ عقب‌افتاده‌ها"))
internal fun Context.toneUri(tone: String): Uri? = when(tone) {
    "silent" -> null
    "system" -> Settings.System.DEFAULT_NOTIFICATION_URI
    // A name survives resource ID changes after an update.
    else -> Uri.parse("android.resource://$packageName/raw/pm_$tone")
}
internal data class AlertProfile(val sounds: Map<String,String>,val vibrate: Boolean, val publicText: Boolean, val audible: Boolean = true) {
    fun tone(kind: String) = sounds[kind]?.takeIf { it in tones } ?: "bell"
    fun effective(kind: String) = if (audible) tone(kind) else "silent"
    fun channel(kind: String): String = if (effective(kind) == "system" && vibrate) kind else "$kind.${effective(kind)}.${if (vibrate) 1 else 0}"
    fun save(ctx: Context) {
        val prefs = ctx.getSharedPreferences("alert-profile",Context.MODE_PRIVATE).edit()
        for (kind in alertKinds.keys) {
            ctx.ensureAlertChannel(kind,this)
            prefs.putString(kind,tone(kind))
        }
        check(prefs.putBoolean("audible",audible).putBoolean("vibration",vibrate).putBoolean("public",publicText).commit())
        (ctx.applicationContext as ProjectManagerApp).requestAlertRefresh()
    }
}
internal fun Context.alertProfile(): AlertProfile {
    val p = getSharedPreferences("alert-profile",Context.MODE_PRIVATE)
    return AlertProfile(alertKinds.keys.associateWith { p.getString(it,"bell") ?: "bell" },p.getBoolean("vibration",true),p.getBoolean("public",false),p.getBoolean("audible",true))
}

// Sound/vibration are immutable after channel creation. Reuse a bounded set of
// IDs and never delete a channel (including a user-muted one) to reset choices.
internal fun Context.ensureAlertChannel(kind: String, profile: AlertProfile): String {
    val id = profile.channel(kind)
    val manager = getSystemService(NotificationManager::class.java)
    if (manager.getNotificationChannel(id) == null) {
        val label = "${alertKinds.getValue(kind)} · ${tones.getValue(profile.effective(kind))}"
        val channel = NotificationChannel(id,label,if (kind == "late") NotificationManager.IMPORTANCE_DEFAULT else NotificationManager.IMPORTANCE_HIGH)
        channel.enableVibration(profile.vibrate)
        channel.setSound(toneUri(profile.effective(kind)), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        manager.createNotificationChannel(channel)
    }
    return id
}
internal fun NotificationCompat.Builder.lockScreen(ctx: Context, id: String, showText: Boolean): NotificationCompat.Builder {
    if (showText) return setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
    return setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(NotificationCompat.Builder(ctx,id)
        .setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle(tr("Reminder", "یادآور"))
        .setContentText(tr("Unlock to view", "برای مشاهده قفل را باز کنید")).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).build())
}
