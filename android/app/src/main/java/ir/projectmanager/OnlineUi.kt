package ir.projectmanager

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

@Composable
fun OnlineSwitchPill(
    enabled: Boolean,
    configured: Boolean,
    onToggle: () -> Unit,
    onConfigure: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = enabled && configured
    Surface(
        modifier = modifier
            .testTag("onlineSwitch")
            .clickable { onToggle() },
        shape = RoundedCornerShape(999.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = 6.dp, top = 2.dp, bottom = 2.dp).height(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                if (active) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                if (active) tr("Online+", "آنلاین+") else tr("Offline", "آفلاین"),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(14.dp)
                    .background(
                        if (active) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(999.dp),
                    )
                    .padding(2.dp),
                contentAlignment = if (active) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(
                            if (active) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.surface,
                            CircleShape,
                        )
                )
            }
            if (configured) {
                IconButton(
                    onClick = onConfigure,
                    modifier = Modifier.size(22.dp).testTag("onlineConfigButton"),
                ) {
                    Icon(
                        Icons.Rounded.Tune,
                        contentDescription = tr("Online AI settings", "تنظیمات هوش آنلاین"),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun OnlineSetupDialog(
    dao: Records,
    currentlyEnabled: Boolean,
    onDismiss: () -> Unit,
    onSaved: (enabled: Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember { CloudVault.load(ctx) }
    var mode by remember { mutableStateOf(initial.mode) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var secret by remember { mutableStateOf(initial.secret) }
    var showSecret by remember { mutableStateOf(false) }
    var sttModel by remember { mutableStateOf(initial.sttModel) }
    var llmModel by remember { mutableStateOf(initial.llmModel) }
    var sendAudio by remember { mutableStateOf(initial.sendAudio) }
    var useForTasks by remember { mutableStateOf(initial.useForTasks) }
    var useForNotes by remember { mutableStateOf(initial.useForNotes) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<ConnectionTestResult?>(null) }
    var saveError by remember { mutableStateOf("") }
    val saveErrMsg = tr("Could not save encrypted credentials.", "ذخیرهٔ امن کلید ممکن نشد.")

    val candidate = OnlineConfig(
        mode = mode,
        baseUrl = baseUrl,
        secret = secret,
        sttModel = sttModel,
        llmModel = llmModel,
        sendAudio = sendAudio,
        useForTasks = useForTasks,
        useForNotes = useForNotes,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .imePadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        tr("Hybrid Online + Offline AI", "تقویت آنلاین + آفلاین"),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton(onClick = onDismiss) {
                        Text(tr("Cancel", "انصراف"))
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching {
                                    CloudVault.save(ctx, candidate)
                                    dao.storeSettings(listOf(Setting("online.assist", "true")))
                                }.onSuccess {
                                    onSaved(true)
                                }.onFailure {
                                    saveError = saveErrMsg
                                }
                            }
                        },
                        enabled = candidate.isValid(),
                        modifier = Modifier.testTag("saveOnlineConfig"),
                    ) {
                        Text(tr("Save & Turn ON", "ذخیره و روشن"))
                    }
                }
                HorizontalDivider()
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(20.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (saveError.isNotBlank()) {
                        Text(saveError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    Text(
                        tr(
                            "When ON, online speech & LLM models boost accuracy on top of the offline engine. When OFF, the app stays 100% offline with zero network calls.",
                            "وقتی روشن باشد، علاوه بر موتور آفلاین، از مدل‌های آنلاین برای دقت بیشتر کارها و یادداشت‌ها استفاده می‌شود. وقتی خاموش باشد، برنامه ۱۰۰٪ آفلاین است."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = mode == OnlineMode.OPENAI,
                            onClick = { mode = OnlineMode.OPENAI; testResult = null },
                            label = { Text(tr("OpenAI / Compatible", "OpenAI / هم‌سازگار")) },
                        )
                        FilterChip(
                            selected = mode == OnlineMode.BACKEND,
                            onClick = { mode = OnlineMode.BACKEND; testResult = null },
                            label = { Text(tr("PM Server", "سرور اختصاصی PM")) },
                        )
                    }

                    if (mode == OnlineMode.OPENAI) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            OutlinedButton(onClick = {
                                baseUrl = "https://api.openai.com/v1"
                                sttModel = "whisper-1"
                                llmModel = "gpt-4.1-mini"
                                testResult = null
                            }) { Text("OpenAI") }
                            OutlinedButton(onClick = {
                                baseUrl = "https://api.groq.com/openai/v1"
                                sttModel = "whisper-large-v3"
                                llmModel = "llama-3.3-70b-versatile"
                                testResult = null
                            }) { Text("Groq") }
                            OutlinedButton(onClick = {
                                baseUrl = "https://openrouter.ai/api/v1"
                                sttModel = ""
                                llmModel = "openai/gpt-4.1-mini"
                                testResult = null
                            }) { Text("OpenRouter") }
                        }
                    }

                    val invalidUrl = baseUrl.isNotBlank() && !CloudVault.isValidHttpsUrl(baseUrl)
                    EditorOutline(
                        value = baseUrl,
                        change = { baseUrl = it; testResult = null; saveError = "" },
                        modifier = Modifier.fillMaxWidth().testTag("onlineBaseUrl"),
                        singleLine = true,
                        limit = 500,
                        label = {
                            Text(
                                if (mode == OnlineMode.BACKEND) tr("Server HTTPS URL", "نشانی HTTPS سرور")
                                else tr("API Base URL (HTTPS)", "نشانی پایه API (HTTPS)")
                            )
                        },
                        isError = invalidUrl,
                    )
                    if (invalidUrl) {
                        Text(tr("Must start with https://", "باید با https:// شروع شود"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }

                    val maskTransform = remember {
                        OutputTransformation {
                            if (length > 0) replace(0, length, "•".repeat(length))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        EditorOutline(
                            value = secret,
                            change = { secret = it; testResult = null; saveError = "" },
                            modifier = Modifier.weight(1f).testTag("onlineSecret"),
                            singleLine = true,
                            limit = 500,
                            outputTransformation = if (showSecret) null else maskTransform,
                            label = {
                                Text(
                                    if (mode == OnlineMode.BACKEND) tr("App Token (Keystore encrypted)", "توکن برنامه (رمزنگاری Keystore)")
                                    else tr("API Key (Keystore encrypted)", "کلید API (رمزنگاری امن Keystore)")
                                )
                            },
                        )
                        IconButton(onClick = { showSecret = !showSecret }) {
                            Icon(
                                if (showSecret) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = null,
                            )
                        }
                    }
                    if (mode == OnlineMode.BACKEND && secret.isNotBlank() && secret.trim().length < 32) {
                        Text(tr("Server token must be at least 32 characters.", "توکن سرور باید حداقل ۳۲ نویسه باشد."), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }

                    if (mode == OnlineMode.OPENAI) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            EditorOutline(
                                value = llmModel,
                                change = { llmModel = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                limit = 120,
                                label = { Text(tr("Analysis LLM", "مدل تحلیل")) },
                            )
                            EditorOutline(
                                value = sttModel,
                                change = { sttModel = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                limit = 120,
                                label = { Text(tr("Speech STT", "مدل گفتار")) },
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Enhance tasks & voice commands", "تقویت کارها و فرمان‌های صوتی"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = useForTasks, onCheckedChange = { useForTasks = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Enhance notes, summary & task extraction", "تقویت یادداشت، خلاصه و استخراج کار"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = useForNotes, onCheckedChange = { useForNotes = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Send recorded voice audio for online STT", "ارسال صدای ضبط‌شده برای تبدیل گفتار دقیق‌تر"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = sendAudio, onCheckedChange = { sendAudio = it })
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                testing = true
                                testResult = null
                                scope.launch {
                                    testResult = OnlineClient().testConnection(candidate)
                                    testing = false
                                }
                            },
                            enabled = !testing && candidate.isValid(),
                            modifier = Modifier.testTag("testOnline"),
                        ) {
                            Text(tr("Test connection", "آزمایش اتصال"))
                        }
                        if (currentlyEnabled) {
                            TextButton(onClick = {
                                scope.launch {
                                    runCatching {
                                        CloudVault.save(ctx, candidate)
                                        dao.storeSettings(listOf(Setting("online.assist", "false")))
                                    }.onSuccess { onSaved(false) }
                                }
                            }) {
                                Text(tr("Switch to Offline", "خاموش و آفلاین"))
                            }
                        }
                    }

                    if (testing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    testResult?.let { res ->
                        Text(
                            res.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (res.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
