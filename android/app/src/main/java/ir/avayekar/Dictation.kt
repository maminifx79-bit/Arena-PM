package ir.avayekar

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.os.SystemClock
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext

class Dictation {
    var start: () -> Unit = {}
    var finish: () -> Unit = {}
    var uncertain by mutableStateOf(false)
    var completed by mutableStateOf(false)
    var listening by mutableStateOf(false)
    var partial by mutableStateOf("")
    var error by mutableStateOf("")
    var elapsed by mutableIntStateOf(0)
    var level by mutableFloatStateOf(0f)
}

@Composable
fun rememberDictation(continuous: Boolean, notes: Boolean = false, maxSeconds: Int = 90, names: Set<String> = emptySet(), onWords: (String) -> Unit): Dictation {
    val ctx = LocalContext.current
    val voice = remember { Dictation() }
    val scope = rememberCoroutineScope()
    var pauses by remember { mutableIntStateOf(0) }
    var since by remember { mutableLongStateOf(0L) }
    var stopping by remember { mutableStateOf(false) }
    var received by remember { mutableStateOf(false) }
    var partialUsed by remember { mutableStateOf(false) }
    var background by remember { mutableStateOf(false) }
    var between by remember { mutableStateOf(false) }
    val receive by rememberUpdatedState(onWords)
    val currentNames by rememberUpdatedState(names)
    val intent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE,"fa-IR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3)
            putExtra(RecognizerIntent.EXTRA_PROMPT,if (notes) "متن یادداشت را بگویید" else "کارها را به فارسی بگویید")
            if (notes) putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,3000L)
        }
    }
    fun deliver(result: String?, restart: Boolean = false) {
        val words = result?.takeIf { it.isNotBlank() } ?: voice.partial
        between = restart && !stopping && continuous && words.isNotBlank() && voice.elapsed < maxSeconds
        voice.listening = between
        voice.partial = ""
        if (!result.isNullOrBlank()) received = true
        if (result.isNullOrBlank() && words.isNotBlank()) { partialUsed = true; voice.uncertain = true }
        voice.completed = !voice.uncertain && !partialUsed && !background && !between && received && (words.isBlank() || !result.isNullOrBlank())
        if (words.isNotBlank()) receive(words) else if (!received) voice.error = "صدایی تشخیص داده نشد. دوباره بگویید یا تایپ کنید."
    }
    fun accept(results: List<String>?, scores: FloatArray?, restart: Boolean) {
        val pick = SpeechText.pick(results.orEmpty(),scores,!notes,currentNames)
        if (pick.uncertain) voice.uncertain = true
        if (pick.text.isNotBlank()) pauses = 0
        if (pick.text.isEmpty() && !results.isNullOrEmpty()) voice.partial = ""
        if (restart && pick.text.isBlank() && voice.partial.isBlank() && continuous && !stopping && pauses < 3 && voice.elapsed < maxSeconds) {
            pauses++
            between = true
        } else deliver(pick.text,restart)
    }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        voice.listening = false
        if (response.resultCode == Activity.RESULT_OK) accept(response.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS),response.data?.getFloatArrayExtra(RecognizerIntent.EXTRA_CONFIDENCE_SCORES),false)
    }
    var engine by remember { mutableStateOf<SpeechRecognizer?>(null) }
    fun alternative() {
        voice.listening = false
        runCatching { dialog.launch(intent) }.onFailure { voice.error = "تشخیص گفتار فارسی روی این دستگاه در دسترس نیست. از میکروفون صفحه‌کلید یا تایپ استفاده کنید." }
    }
    fun begin() {
        between = false
        voice.error = ""
        voice.partial = ""
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) return alternative()
        runCatching {
            engine?.destroy()
            val speech = SpeechRecognizer.createSpeechRecognizer(ctx)
            engine = speech
            speech.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { voice.level = 0f }
                override fun onEvent(eventType: Int,params: Bundle?) = Unit
                override fun onRmsChanged(rmsdB: Float) { voice.level = (rmsdB / 10f).coerceIn(0f,1f) }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (engine !== speech || !voice.listening) return
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { voice.partial = it }
                }
                override fun onResults(results: Bundle?) {
                    if (engine !== speech || !voice.listening) return
                    engine = null
                    speech.destroy()
                    accept(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION),results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES),true)
                    if (between) scope.launch {
                        delay(200)
                        if (between && voice.listening && !stopping) begin()
                    }
                }
                override fun onError(error: Int) {
                    if (engine !== speech || !voice.listening) return
                    if (notes && continuous && !stopping && voice.elapsed < maxSeconds && pauses < 4 &&
                        error in listOf(SpeechRecognizer.ERROR_NO_MATCH,SpeechRecognizer.ERROR_SPEECH_TIMEOUT,SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) {
                        engine = null
                        speech.destroy()
                        if (voice.partial.isNotBlank()) { receive(voice.partial); voice.partial = ""; voice.uncertain = true }
                        pauses++
                        between = true
                        scope.launch {
                            delay(500L * pauses)
                            if (between && voice.listening && !stopping) begin()
                        }
                        return
                    }
                    if (received && voice.partial.isBlank() && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) return deliver(null)
                    if (stopping || voice.partial.isNotBlank()) return deliver(null)
                    voice.listening = false
                    when (error) {
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> voice.error = "سرویس گفتار گوشی به اینترنت نیاز دارد. متن را هم می‌توانید تایپ کنید."
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> voice.error = "صدایی نشنیدم. میکروفون را بزنید و دوباره بگویید."
                        else -> alternative()
                    }
                }
            })
            voice.listening = true
            speech.startListening(intent)
        }.onFailure { alternative() }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) begin() else voice.error = "اجازهٔ میکروفون داده نشد. تایپ کنید یا از تنظیمات گوشی دسترسی بدهید."
    }
    LaunchedEffect(voice.listening,since) {
        while (voice.listening) {
            voice.elapsed = ((SystemClock.elapsedRealtime()-since)/1000).toInt()
            if (voice.elapsed >= maxSeconds && !stopping) voice.finish()
            delay(250)
        }
    }
    DisposableEffect(Unit) {
        voice.start = {
            stopping = false
            received = false
            pauses = 0
            voice.uncertain = false
            partialUsed = false
            background = false
            voice.completed = false
            voice.elapsed = 0
            since = SystemClock.elapsedRealtime()
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) alternative()
            else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
        voice.finish = {
            stopping = true
            if (between) { between = false; voice.listening = false; voice.completed = !voice.uncertain && received && !background && !partialUsed }
            else {
                val active = engine
                runCatching { active?.stopListening() }.onFailure { voice.uncertain = true; voice.error = "پایان گفتار را بررسی کنید." }
                scope.launch {
                    delay(1600)
                    if (active === engine && stopping && voice.listening) deliver(null)
                }
            }
        }
        val activity = ctx as? androidx.activity.ComponentActivity
        val observer = androidx.lifecycle.LifecycleEventObserver { _,event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP && voice.listening) { background = true; voice.finish() }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            activity?.lifecycle?.removeObserver(observer)
            voice.listening = false
            engine?.cancel()
            engine?.destroy()
            engine = null
        }
    }
    return voice
}
