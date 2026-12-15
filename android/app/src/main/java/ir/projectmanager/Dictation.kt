package ir.projectmanager

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlin.math.abs

class Dictation {
    var start: () -> Unit = {}
    var finish: () -> Unit = {}
    internal val phrases = mutableStateListOf<SpeechPhrase>()
    var uncertain by mutableStateOf(false)
    var completed by mutableStateOf(false)
    var listening by mutableStateOf(false)
    var preparing by mutableStateOf(false)
    var partial by mutableStateOf("")
    var error by mutableStateOf("")
    var elapsed by mutableIntStateOf(0)
    var level by mutableFloatStateOf(0f)
}

// Drain the microphone independently of decoding. Bound queued PCM to 10 seconds;
// on overload fail visibly instead of silently dropping words and filing a task.
@SuppressLint("MissingPermission") // permission checked immediately before starting a session
private suspend fun capture(stop: AtomicBoolean, ready: suspend () -> Unit,
                            decode: suspend (ShortArray) -> Unit) = coroutineScope {
    val chunks = Channel<ShortArray>(100)
    val reader = launch(Dispatchers.IO) {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(16000,channel,encoding)
        check(minimum > 0)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,channel,encoding,maxOf(32000,minimum))
        try {
            if (stop.get()) return@launch
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            ready()
            while (isActive && !stop.get()) {
                val buffer = ShortArray(1600)
                val n = mic.read(buffer,0,buffer.size,AudioRecord.READ_BLOCKING)
                check(n > 0)
                check(chunks.trySend(if (n == buffer.size) buffer else buffer.copyOf(n)).isSuccess)
            }
        } finally {
            mic.release()
            chunks.close()
        }
    }
    try { for (chunk in chunks) decode(chunk) } finally { reader.cancel() }
}

@Composable
fun rememberDictation(continuous: Boolean, notes: Boolean = false, maxSeconds: Int = 90,
                      dictionary: String = "", noteDictionary: String = "", enhanced: Boolean = false, projectKeys: Set<String> = emptySet(),
                      onWords: (String) -> Unit): Dictation {
    val ctx = LocalContext.current
    val voice = remember { Dictation() }
    val scope = rememberCoroutineScope()
    val stop = remember { AtomicBoolean(false) }
    val glossary by rememberUpdatedState(remember(dictionary) { SpeechDictionary(dictionary) })
    val personal by rememberUpdatedState(remember(noteDictionary) { SpeechDictionary(noteDictionary) })
    val names by rememberUpdatedState(projectKeys)
    val receive by rememberUpdatedState(onWords)
    val keepGoing by rememberUpdatedState(continuous)
    var background by remember { mutableStateOf(false) }
    val activity = ctx as? ComponentActivity

    fun begin() {
        if (voice.listening || activity?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false) return
        stop.set(false)
        background = false
        voice.completed = false
        voice.uncertain = false
        voice.phrases.clear()
        voice.elapsed = 0
        voice.error = ""
        voice.partial = ""
        voice.preparing = true
        voice.listening = true
        scope.launch {
            var received = false
            fun deliver(segment: Transcript) {
                val options = segment.choices()
                val candidate = if (!notes && (segment.uncertain || options.isNotEmpty()))
                    SpeechContext.choose(segment.words,options,names) else segment.words
                val corrected = if (notes) personal.apply(glossary.apply(candidate)) else glossary.apply(candidate)
                val words = if (notes) corrected else SpeechText.taskSegment(corrected)
                voice.partial = ""
                if (words.isBlank()) return
                received = true
                if (segment.uncertain || corrected != segment.words || (!notes && segment.confusableClock())) voice.uncertain = true
                val alternatives = if (!segment.uncertain && corrected == segment.words && !segment.confusableClock()) emptyList()
                else (listOf(segment.words) + segment.choices()).map { if (notes) it else SpeechText.taskSegment(it) }
                    .filter { it.isNotBlank() && it != words }.distinct().take(if (enhanced) 5 else 3)
                voice.phrases.add(SpeechPhrase(words,alternatives,alternatives.isNotEmpty() || segment.uncertain ||
                    corrected != segment.words || (!notes && segment.confusableClock()),
                    doubtful=if (words == segment.words) segment.weak else emptySet()))
                receive(words)
            }
            try {
                PersianModel.session(ctx.applicationContext,notes,enhanced) { decoder ->
                    if (stop.get()) return@session
                    var frames = 0
                    var lastText = 0
                    var hasWords = false
                    capture(stop, ready = { withContext(Dispatchers.Main) { voice.preparing = false } }) { chunk ->
                        val result = decoder.feed(chunk)
                        val useful = result != null && result.words.isNotBlank() && (notes || !SpeechText.ghostTask(result.words))
                        frames++
                        if (result != null || frames % 3 == 0) {
                            val partial = if (result == null) decoder.partial().takeUnless { !notes && SpeechText.ghostTask(it) }.orEmpty() else ""
                            if (useful || partial.isNotBlank()) lastText = frames
                            if (useful) {
                                hasWords = true
                                if (!keepGoing) stop.set(true)
                            }
                            if (!notes && frames-lastText >= (if (hasWords) 50 else 120)) stop.set(true)
                            val peak = chunk.maxOf { abs(it.toInt()) }
                            withContext(Dispatchers.Main) {
                                voice.level = (peak/8000f).coerceIn(0f,1f)
                                if (result != null) deliver(result) else voice.partial = partial
                            }
                        }
                    }
                    val tail = decoder.finish()
                    withContext(Dispatchers.Main) { deliver(tail) }
                }
                if (!received && !voice.preparing) voice.error = tr("No speech detected. Try again or type.", "صدایی تشخیص داده نشد. دوباره بگویید یا تایپ کنید.")
                voice.completed = received && !voice.uncertain && !background
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (e !is Exception && e !is LinkageError && e !is OutOfMemoryError) throw e
                voice.uncertain = true
                voice.error = if (voice.preparing) tr("Could not prepare offline speech. Check storage and microphone access, or type.", "گفتار آفلاین آماده نشد. فضای خالی و دسترسی میکروفون را بررسی کنید یا تایپ کنید.")
                    else tr("Dictation stopped. Review the text and try again.", "دیکته متوقف شد. متن را بررسی کنید و دوباره بگویید.")
                if (voice.partial.isNotBlank()) deliver(Transcript(voice.partial,true))
            } finally {
                voice.listening = false
                voice.preparing = false
                voice.level = 0f
                voice.partial = ""
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) begin() else voice.error = tr("Microphone permission denied. Type or allow access in system settings.", "اجازهٔ میکروفون داده نشد. تایپ کنید یا از تنظیمات گوشی دسترسی بدهید.")
    }
    LaunchedEffect(voice.listening,voice.preparing) {
        val since = SystemClock.elapsedRealtime()
        while (voice.listening && !voice.preparing && !stop.get()) {
            voice.elapsed = ((SystemClock.elapsedRealtime()-since)/1000).toInt()
            if (voice.elapsed >= maxSeconds) voice.finish()
            delay(250)
        }
    }
    DisposableEffect(activity) {
        voice.start = {
            if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
            else permission.launch(Manifest.permission.RECORD_AUDIO)
        }
        voice.finish = { stop.set(true) }
        val observer = LifecycleEventObserver { _,event ->
            if (event == Lifecycle.Event.ON_STOP && voice.listening) { background = true; voice.finish() }
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose {
            stop.set(true)
            activity?.lifecycle?.removeObserver(observer)
        }
    }
    return voice
}
