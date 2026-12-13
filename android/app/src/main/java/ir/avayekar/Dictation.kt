package ir.avayekar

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
    var listening by mutableStateOf(false)
    var partial by mutableStateOf("")
    var error by mutableStateOf("")
    var level by mutableFloatStateOf(0f)
}

@Composable
fun rememberDictation(onWords: (String) -> Unit): Dictation {
    val ctx = LocalContext.current
    val voice = remember { Dictation() }
    val receive by rememberUpdatedState(onWords)
    val intent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE,"fa-IR")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS,true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS,3)
            putExtra(RecognizerIntent.EXTRA_PROMPT,"کارها را به فارسی بگویید")
        }
    }
    fun deliver(result: String?) {
        val words = result?.takeIf { it.isNotBlank() } ?: voice.partial
        voice.listening = false
        voice.partial = ""
        if (words.isNotBlank()) receive(words) else voice.error = "صدایی تشخیص داده نشد. دوباره بگویید یا تایپ کنید."
    }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { response ->
        voice.listening = false
        if (response.resultCode == Activity.RESULT_OK) deliver(response.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
    }
    var engine by remember { mutableStateOf<SpeechRecognizer?>(null) }
    fun alternative() {
        voice.listening = false
        runCatching { dialog.launch(intent) }.onFailure { voice.error = "تشخیص گفتار فارسی روی این دستگاه در دسترس نیست. از میکروفون صفحه‌کلید یا تایپ استفاده کنید." }
    }
    fun begin() {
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
                    if (engine === speech && voice.listening) deliver(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull())
                }
                override fun onError(error: Int) {
                    if (engine !== speech || !voice.listening) return
                    if (voice.partial.isNotBlank()) return deliver(null)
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
        if (it) begin() else alternative()
    }
    DisposableEffect(Unit) {
        voice.start = {
            if (!SpeechRecognizer.isRecognitionAvailable(ctx)) alternative()
            else if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
        voice.finish = { engine?.stopListening() }
        onDispose {
            voice.listening = false
            engine?.cancel()
            engine?.destroy()
            engine = null
        }
    }
    return voice
}
