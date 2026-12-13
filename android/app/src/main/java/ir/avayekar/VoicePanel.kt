package ir.avayekar

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.work.WorkManager
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Mic(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier.semantics { contentDescription = "ضبط و صف صوتی" }) {
        val u = size.minDimension / 24f
        drawRoundRect(color, Offset(8.5f*u, 2*u), Size(7*u, 12*u), CornerRadius(3.5f*u))
        drawArc(color, 0f, 180f, false, Offset(5*u, 4*u), Size(14*u,14*u), style = Stroke(2*u))
        drawLine(color, Offset(12*u,18*u), Offset(12*u,22*u),2*u)
        drawLine(color, Offset(8*u,22*u), Offset(16*u,22*u),2*u)
    }
}

@Composable
fun VoicePanel(close: () -> Unit) {
    val ctx = LocalContext.current
    val dao = remember { ctx.db().voice() }
    val scope = rememberCoroutineScope()
    val queue by remember { dao.queue() }.collectAsState(emptyList())
    val recording = queue.find { it.processing_status == "RECORDING" }
    var settings by remember { mutableStateOf(false) }
    var review by remember { mutableStateOf<VoiceRequest?>(null) }
    var delete by remember { mutableStateOf<VoiceRequest?>(null) }
    var message by remember { mutableStateOf("") }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var online by remember { mutableStateOf(ctx.online()) }
    var denied by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); online = ctx.online(); delay(1000) }
    }
    fun start() {
        denied = false
        if (ctx.noBackupFilesDir.usableSpace < 100L * 1024 * 1024) { message = "فضای کافی برای ضبط نیست."; return }
        message = ""
        runCatching { ctx.startForegroundService(Intent(ctx,CaptureService::class.java)) }
            .onFailure { message = "شروع ضبط ممکن نشد. مجوزها را بررسی کنید." }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) start() else denied = true
    }
    fun end(cancel: Boolean) {
        ctx.startService(Intent(ctx,CaptureService::class.java).setAction(if (cancel) "cancel" else "stop"))
    }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(),color = MaterialTheme.colorScheme.background) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Default.Close,"بازگشت") }
                    Text("ورودی صوتی", Modifier.weight(1f), fontSize = 21.sp)
                    IconButton({ settings = true }) { Icon(Icons.Default.Settings,"تنظیمات سرویس") }
                }
                LazyColumn(horizontalAlignment = Alignment.CenterHorizontally,verticalArrangement = Arrangement.spacedBy(14.dp),contentPadding = PaddingValues(vertical = 16.dp)) {
                    item {
                        Text(if (online) "آنلاین • ارسال فقط با تأیید شما" else "آفلاین • درخواست‌ها در صف می‌مانند",color = MaterialTheme.colorScheme.primary)
                    }
                    item {
                        val seconds = if (recording == null) 0 else ((now - recording.created_at)/1000).coerceIn(0L,900L)
                        Text(String.format(Locale.ROOT,"%02d:%02d",seconds/60,seconds%60).faDigits(),fontSize = 30.sp)
                    }
                    item {
                        val paint = if (recording == null) Color(0xFF00745F) else Color(0xFFBD394E)
                        FilledIconButton(onClick = {
                            when {
                                recording != null -> end(false)
                                ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> start()
                                else -> mic.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }, modifier = Modifier.size(108.dp), colors = IconButtonDefaults.filledIconButtonColors(containerColor = paint)) {
                            if (recording == null) Mic(Modifier.size(48.dp),Color.White)
                            else Box(Modifier.size(32.dp).background(Color.White,RoundedCornerShape(6.dp)).semantics { contentDescription = "پایان ضبط" })
                        }
                    }
                    item { Text(if (recording == null) "برای ضبط تا ۱۵ دقیقه لمس کنید" else "در حال ضبط • برای پایان لمس کنید") }
                    if (recording != null) item { TextButton({ end(true) }) { Text("لغو ضبط") } }
                    if (denied) item {
                        Text("برای ضبط صدا اجازهٔ میکروفون لازم است.")
                        TextButton({ ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:${ctx.packageName}"))) }) { Text("تنظیمات گوشی") }
                    }
                    if (message.isNotEmpty()) item { Text(message, color = MaterialTheme.colorScheme.error) }
                    item { Text("صف گفتار", Modifier.fillMaxWidth(), fontSize = 18.sp) }
                    if (queue.isEmpty()) item { Text("هنوز صدایی ضبط نشده است.") }
                    items(queue.filter { it != recording }, key = { it.id }) { item ->
                        QueueCard(item,dao,remove = { delete = item },review = { review = item },send = {
                            scope.launch {
                                if (!ctx.online()) ctx.waitForConnection(item.id,dao)
                                else if (!runCatching { ctx.cloudConfig().enabled }.getOrDefault(false)) settings = true
                                else ctx.enqueueVoice(item.id)
                            }
                        })
                    }
                }
            }
        }
        if (settings) CloudSettings { settings = false }
        review?.let { item -> ReviewPanel(item) { saved -> review = null; if (saved) close() } }
        delete?.let { item ->
            AlertDialog(onDismissRequest = { delete = null }, title = { Text("حذف درخواست و صدای آن؟") },
                confirmButton = { TextButton({
                    scope.launch {
                        WorkManager.getInstance(ctx).cancelUniqueWork("voice:false:${item.id}")
                        dao.forget(item.id)
                        dao.delete(item.id)
                        File(ctx.noBackupFilesDir,"voice/${item.id}").deleteRecursively()
                        delete = null
                    }
                }) { Text("حذف") } }, dismissButton = { TextButton({ delete = null }) { Text("انصراف") } })
        }
    }
}

@Composable
private fun QueueCard(item: VoiceRequest, dao: VoiceDao, remove: () -> Unit, review: () -> Unit, send: () -> Unit) {
    val status = item.processing_status
    val busy = status in listOf("TRANSCRIBING", "EXTRACTING")
    val date = Instant.ofEpochMilli(item.created_at).atZone(ZoneId.of("Asia/Tehran"))
    val label = when (status) {
        "TRANSCRIBING" -> "تبدیل صدا به متن"
        "EXTRACTING" -> "تفکیک کارها"
        "WAITING_NETWORK" -> "در انتظار اینترنت"
        "PENDING_REVIEW" -> "آمادهٔ بررسی"
        "RECORDED" -> "ضبط شد"
        else -> "نیاز به بررسی"
    }
    val files by produceState<List<File>>(emptyList(),item.id,status) {
        value = dao.segments(item.id).map { File(it.file_path) }.filter { it.exists() }
    }
    var playing by remember { mutableIntStateOf(-1) }
    DisposableEffect(playing,files) {
        val player = MediaPlayer()
        val file = files.getOrNull(playing)
        if (file != null) runCatching {
            player.setDataSource(file.path)
            player.setOnPreparedListener { it.start() }
            player.setOnCompletionListener { playing = if (playing < files.lastIndex) playing+1 else -1 }
            player.setOnErrorListener { _,_,_ -> playing = -1; true }
            player.prepareAsync()
        }.onFailure { playing = -1 }
        onDispose { player.release() }
    }
    Surface(shape = RoundedCornerShape(18.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$label • ${SolarDate.from(date.toLocalDate()).display()}  ${date.toLocalTime().toString().take(5)}".faDigits())
            item.error_message?.let { Text(it,color = MaterialTheme.colorScheme.error) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status == "PENDING_REVIEW") Button(review) { Text("بررسی نتیجه") }
                else if (!busy && status != "FAILED_PERMANENT") Button(send) { Text("ارسال و پردازش") }
                if (files.isNotEmpty() && !busy) TextButton({ playing = if (playing == -1) 0 else -1 }) { Text(if (playing == -1) "پخش" else "توقف") }
                Spacer(Modifier.weight(1f))
                IconButton(remove, enabled = !busy) { Icon(Icons.Default.Delete,"حذف درخواست") }
            }
        }
    }
}

@Composable
private fun CloudSettings(close: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var enabled by remember { mutableStateOf(false) }
    var retain by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var initialUrl by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        runCatching { ctx.cloudConfig() }.onSuccess {
            url = it.url; initialUrl = it.url; token = it.token; enabled = it.enabled; retain = it.retain
        }.onFailure { message = "اطلاعات رمزگذاری‌شده خوانده نشد. دوباره تنظیم کنید." }
    }
    val config = CloudConfig(url.trim(),token.trim(),enabled,retain)
    AlertDialog(onDismissRequest = close, title = { Text("تنظیمات پردازش صوتی") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("پردازش ممکن است هزینه داشته باشد. صوت، متن و نام پروژه‌ها و برای فرمان‌ها عنوان کارهای باز به سرور شخصی و ارائه‌دهنده می‌روند.")
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(enabled,{ enabled = it }); Text("پردازش ابری") }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                OutlinedTextField(url,{ if (url == initialUrl && it != initialUrl) token = ""; url = it },label = { Text("HTTPS Backend") },singleLine = true)
                OutlinedTextField(token,{ token = it },label = { Text("APP_TOKEN") },singleLine = true,visualTransformation = PasswordVisualTransformation())
            }
            Text("فقط توکن اپ را وارد کنید، نه کلید هوش مصنوعی.")
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(retain,{ retain = it }); Text("حفظ صدای ضبط‌های بعدی پس از تبدیل") }
            if (enabled && !config.valid()) Text("نشانی HTTPS و توکن حداقل ۳۲ نویسه‌ای لازم است.")
            if (config.valid() && enabled) TextButton({ scope.launch {
                message = runCatching {
                    val usage = org.json.JSONObject(config.api().usage().body()!!.string())
                    "مصرف تخمینی: ${usage.getDouble("estimated_cost_usd")} از ${usage.getDouble("budget_usd")} دلار".faDigits()
                }.getOrDefault("ارتباط با سرویس برقرار نشد.")
            } }) { Text("بررسی ارتباط و هزینه") }
            if (message.isNotEmpty()) Text(message)
        }
    }, confirmButton = { Button({ scope.launch {
        runCatching { ctx.saveCloud(config) }.onSuccess { close() }.onFailure { message = "ذخیره نشد." }
    } },enabled = !enabled || config.valid()) { Text("ذخیره") } },dismissButton = { TextButton(close) { Text("بازگشت") } })
}
