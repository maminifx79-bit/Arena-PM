package ir.projectmanager

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun AboutPanel(close: () -> Unit) {
    val context = LocalContext.current
    val info = context.packageManager.getPackageInfo(context.packageName, 0)
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("About", "دربارهٔ برنامه"),Modifier.weight(1f),style = MaterialTheme.typography.titleLarge)
                    TextButton(close, Modifier.testTag("closeAbout")) { Text(tr("Close", "بستن")) }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Image(painterResource(R.drawable.pm_icon),"PM",Modifier.size(72.dp))
                        Column {
                            Text("Project Manager",style = MaterialTheme.typography.titleLarge)
                            Text(tr("Version ${info.versionName} · Build ${info.longVersionCode}",
                                "نسخهٔ ${info.versionName} · ساخت ${info.longVersionCode}").faDigits())
                            Text("Android 9+  ·  English / فارسی")
                        }
                    }
                    Text(tr("Created by Mohammad Amini · محمد امینی", "سازنده: محمد امینی"),Modifier.testTag("author"),
                        style = MaterialTheme.typography.titleMedium,color = MaterialTheme.colorScheme.primary)
                    Text(tr("Plan your day, organize projects and keep notes on your device. No internet connection, account or subscription is needed, even on first launch.",
                        "روزتان را برنامه‌ریزی کنید، پروژه‌ها را سامان دهید و یادداشت‌ها را روی دستگاه نگه دارید. حتی در اولین اجرا نیازی به اینترنت، حساب کاربری یا اشتراک نیست."))
                    AboutSection(tr("Getting started", "شروع کار"), tr(
                        "Open Projects to create a project and sections. Tap + to add a task. Tap a task to set its priority, subtasks, repeat schedule and reminders. Use Today and Upcoming to review your schedule. Dates use the Solar Hijri calendar. Notes supports pinning, dictation and reminders.",
                        "در «پروژه‌ها» پروژه و سکشن بسازید. با + کار اضافه کنید. روی کار بزنید تا اولویت، زیرکارها، تکرار و یادآورها را تنظیم کنید. برنامه را در «امروز» و «پیش رو» ببینید. تاریخ‌ها شمسی‌اند. در یادداشت‌ها امکان سنجاق، دیکته و یادآوری دارید."))
                    AboutSection(tr("Offline Persian dictation", "گفتار آفلاین فارسی"), tr(
                        "Tap the waveform, grant microphone access and speak in Persian. Name each project before listing its tasks. Finish dictation to review or automatically file clear tasks. Changing the interface language does not change recognition. The included Vosk model needs about 110 MB of free space for first use. Audio is not saved as a recording.",
                        "روی موج صدا بزنید، به میکروفون اجازه دهید و فارسی صحبت کنید. پیش از کارهای هر پروژه نام آن را بگویید. در پایان، کارهای روشن خودکار ثبت می‌شوند یا برای مرور نمایش داده می‌شوند. تغییر زبان رابط، زبان تشخیص گفتار را تغییر نمی‌دهد. مدل داخلی Vosk بار اول حدود ۱۱۰ مگابایت فضای خالی نیاز دارد. فایل صوتی ذخیره نمی‌شود."))
                    AboutSection(tr("Privacy & backups", "حریم خصوصی و پشتیبان"), tr(
                        "Data stays on this device unless you export it. No cloud sync. Use Settings → Backup before uninstalling or moving devices. Protect exported files: they are not encrypted. Tasks in Trash are removed after 30 days. Allow notifications and exact alarms for timely reminders.",
                        "داده‌ها تا زمانی که خودتان خروجی نگیرید روی دستگاه می‌مانند. همگام‌سازی ابری وجود ندارد. قبل از حذف برنامه یا تعویض دستگاه از تنظیمات پشتیبان بگیرید. فایل خروجی رمزگذاری نشده است؛ آن را امن نگه دارید. کارهای سطل بازیابی پس از ۳۰ روز پاک می‌شوند. برای یادآوری به‌موقع، مجوز اعلان و آلارم دقیق را بدهید."))
                    HorizontalDivider()
                    AboutSection(tr("Copyright & licenses", "حقوق مؤلف و مجوزها"), tr(
                        "© 2026 Mohammad Amini. Copyright and publication rights in the original work belong to its creator. All rights reserved except those granted by law or license. The MIT License permits use, modification and distribution with the copyright and permission notices intact. Third-party components remain subject to their respective licenses.",
                        "© ۲۰۲۶ محمد امینی. حقوق مادی و معنوی اثر اصلی، از جمله حقوق تألیف و انتشار، متعلق به سازنده است. تمام حقوق، جز موارد مجاز به موجب قانون یا مجوز، محفوظ است. مجوز MIT استفاده، تغییر و توزیع را با حفظ اعلان حقوق مؤلف و متن مجوز مجاز می‌داند. حقوق و مجوزهای اجزای شخص ثالث مستقل و محترم‌اند."))
                    AboutSection(tr("Your responsibility", "مسئولیت استفاده"), tr(
                        "Provided as is, without warranties to the extent permitted by law. You are responsible for your use, backups and checking recognized text, dates and reminders. Speech recognition can be wrong. Battery restrictions or device settings may delay or prevent alerts. Do not rely on this app alone for critical deadlines. To the extent allowed by law, the creator is not liable for losses arising from use or inability to use the app.",
                        "برنامه در وضعیت موجود و تا حد مجاز قانونی بدون تضمین ارائه می‌شود. مسئولیت استفاده، پشتیبان‌گیری و بررسی متن تشخیص‌داده‌شده، تاریخ‌ها و یادآورها با کاربر است. تشخیص گفتار ممکن است خطا کند و محدودیت باتری یا تنظیمات دستگاه می‌تواند اعلان را به تأخیر بیندازد یا متوقف کند. برای موعدهای حیاتی تنها به این برنامه اتکا نکنید. در حدود مجاز قانون، سازنده مسئول خسارت ناشی از استفاده یا ناتوانی در استفاده از برنامه نیست."))
                }
            }
        }
    }
}

@Composable
private fun AboutSection(title: String, body: String) {
    Text(title,style = MaterialTheme.typography.titleMedium,color = MaterialTheme.colorScheme.primary)
    Text(body,style = MaterialTheme.typography.bodyMedium)
}
