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
    var recordedWav by mutableStateOf<ByteArray?>(null)
    var recordedWavChunks by mutableStateOf<List<ByteArray>>(emptyList())
    var audioTruncated by mutableStateOf(false)
    var cloudAlternatives by mutableStateOf<List<String>>(emptyList())
    var activeEngine by mutableStateOf("")
    var statusHint by mutableStateOf("")
}

// Drain the microphone independently of decoding. Bound queued PCM to 30 seconds;
// on overload fail visibly instead of silently dropping words and filing a task.
@SuppressLint("MissingPermission") // permission checked immediately before starting a session
private suspend fun capture(stop: AtomicBoolean, ready: suspend () -> Unit,
                            decode: suspend (ShortArray) -> Unit) = coroutineScope {
    val chunks = Channel<ShortArray>(300)
    val reader = launch(Dispatchers.IO) {
        val channel = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minimum = AudioRecord.getMinBufferSize(16000,channel,encoding)
        check(minimum > 0)
        var mic: AudioRecord? = null
        for (attempt in 1..3) {
            if (stop.get()) return@launch
            val candidate = runCatching {
                AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,channel,encoding,maxOf(32000,minimum))
            }.getOrNull()
            if (candidate != null) {
                val started = runCatching {
                    candidate.startRecording()
                    candidate.recordingState == AudioRecord.RECORDSTATE_RECORDING
                }.getOrDefault(false)
                if (started) {
                    mic = candidate
                    break
                }
                runCatching { candidate.release() }
            }
            if (attempt < 3) delay(120)
        }
        val activeMic = requireNotNull(mic) { "AudioRecord unavailable" }
        try {
            if (stop.get()) return@launch
            ready()
            while (isActive && !stop.get()) {
                val buffer = ShortArray(1600)
                val n = activeMic.read(buffer,0,buffer.size,AudioRecord.READ_BLOCKING)
                check(n > 0)
                check(chunks.trySend(if (n == buffer.size) buffer else buffer.copyOf(n)).isSuccess)
            }
        } finally {
            activeMic.release()
            chunks.close()
        }
    }
    try { for (chunk in chunks) decode(chunk) } finally { reader.cancel() }
}

@Composable
fun rememberDictation(continuous: Boolean, notes: Boolean = false, maxSeconds: Int = 180,
                      dictionary: String = "", noteDictionary: String = "", enhanced: Boolean = false,
                      projectKeys: Set<String> = emptySet(), recordAudio: Boolean = false,
                      onlineAssist: Boolean = false, adaptiveWords: String = "",
                      adaptivePatterns: String = "", wordHints: Set<String> = emptySet(),
                      onWords: (String) -> Unit): Dictation {
    val ctx = LocalContext.current
    val voice = remember { Dictation() }
    val scope = rememberCoroutineScope()
    val stop = remember { AtomicBoolean(false) }
    val glossary by rememberUpdatedState(remember(dictionary) { SpeechDictionary(dictionary) })
    val personal by rememberUpdatedState(remember(noteDictionary) { SpeechDictionary(noteDictionary) })
    val learnedRaw by rememberUpdatedState(adaptiveWords)
    val learnedPatternsRaw by rememberUpdatedState(adaptivePatterns)
    val useOnlineSpeech by rememberUpdatedState(onlineAssist)
    val names by rememberUpdatedState(projectKeys)
    val hintWords by rememberUpdatedState(wordHints)
    val captureAudio by rememberUpdatedState(recordAudio)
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
        voice.recordedWav = null
        voice.recordedWavChunks = emptyList()
        voice.audioTruncated = false
        voice.cloudAlternatives = emptyList()
        voice.activeEngine = ""
        voice.statusHint = ""
        voice.preparing = true
        voice.listening = true
        scope.launch {
            var received = false
            val segmentLimitBytes = 240 * Wav.BYTES_PER_SECOND
            val maxSegments = 12
            val wavChunks = mutableListOf<ByteArray>()
            val pcmStream = if (captureAudio) java.io.ByteArrayOutputStream(64 * 1024) else null
            var truncated = false
            var cloudBridge: OnlineSpeechBridge? = null
            val cloudCollected = mutableListOf<String>()
            fun flushChunk(minBytes: Int) {
                val out = pcmStream ?: return
                if (out.size() < minBytes) return
                if (wavChunks.size >= maxSegments) {
                    truncated = true
                    out.reset()
                    return
                }
                val rawPcm = out.toByteArray()
                val usableLen = rawPcm.size and 1.inv()
                if (usableLen >= minBytes) {
                    val trimmed = if (usableLen == rawPcm.size) rawPcm else rawPcm.copyOf(usableLen)
                    wavChunks += Wav.wrapPcm(trimmed)
                }
                out.reset()
            }
            fun appendPcm(samples: ShortArray) {
                val out = pcmStream ?: return
                if (wavChunks.size >= maxSegments) { truncated = true; return }
                var offset = 0
                while (offset < samples.size) {
                    val room = segmentLimitBytes - out.size()
                    if (room < 2) {
                        flushChunk(3200)
                        if (wavChunks.size >= maxSegments) { truncated = true; return }
                        continue
                    }
                    val count = minOf(samples.size - offset, room / 2)
                    val bytes = ByteArray(count * 2)
                    for (i in 0 until count) {
                        val s = samples[offset + i].toInt()
                        bytes[i * 2] = (s and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    out.write(bytes)
                    offset += count
                    if (out.size() >= segmentLimitBytes) flushChunk(3200)
                }
            }
            fun deliver(segment: Transcript) {
                val options = segment.choices()
                val candidate = if (!notes && (segment.uncertain || options.isNotEmpty()))
                    SpeechContext.choose(segment.words,options,names) else segment.words
                val noteCleaned = if (notes) SpeechText.cleanForNote(candidate) else candidate
                val baseCorrected = if (notes) personal.apply(glossary.apply(noteCleaned)) else glossary.apply(noteCleaned)
                val wordFixed = AdaptiveMemory.applyWords(baseCorrected, learnedRaw)
                val corrected = if (notes) wordFixed else AdaptiveMemory.applyPatterns(wordFixed, learnedPatternsRaw)
                val words = if (notes) corrected else SpeechText.taskSegment(corrected)
                voice.partial = ""
                if (words.isBlank()) return
                received = true
                if (segment.uncertain || corrected != segment.words || (!notes && segment.confusableClock())) voice.uncertain = true
                val alternatives = if (!segment.uncertain && corrected == segment.words && !segment.confusableClock() && segment.alternatives.isEmpty()) emptyList()
                else (listOf(segment.words) + segment.choices()).map { if (notes) it else SpeechText.taskSegment(it) }
                    .filter { it.isNotBlank() && it != words }.distinct().take(if (enhanced || segment.alternatives.isNotEmpty()) 5 else 3)
                voice.phrases.add(SpeechPhrase(words,alternatives,alternatives.isNotEmpty() || segment.uncertain ||
                    corrected != segment.words || (!notes && segment.confusableClock()),
                    doubtful=if (words == segment.words) segment.weak else emptySet()))
                receive(words)
            }
            try {
                val customAudioStt = useOnlineSpeech && captureAudio && withContext(Dispatchers.IO) {
                    CloudVault.hasCustomProvider(ctx.applicationContext) && CloudVault.load(ctx.applicationContext).sendAudio
                }
                // Note mode requires continuous AudioRecord + Vosk with zero SpeechRecognizer restart gaps/beeps;
                // Online+ enhances notes after dictation (and via custom audio STT when configured).
                val tryDirectOnlineMic = useOnlineSpeech && !notes && !customAudioStt &&
                    CloudVault.hasNetwork(ctx.applicationContext) &&
                    OnlineMicSession.hasRecognizer(ctx.applicationContext)

                var needVosk = !tryDirectOnlineMic
                if (tryDirectOnlineMic) {
                    voice.activeEngine = "online_cloud"
                    val domainKeys = buildSet {
                        addAll(names.map(Persian::key))
                        addAll(hintWords.map(Persian::key))
                    }
                    val outcome = OnlineMicSession.run(
                        context = ctx.applicationContext,
                        continuous = keepGoing,
                        notes = notes,
                        maxSeconds = maxSeconds,
                        stop = stop,
                        onReady = { voice.preparing = false },
                        onRms = { rms -> voice.level = rms },
                        onPartial = { p -> voice.partial = p },
                        onWords = { hypotheses ->
                            if (hypotheses.isNotEmpty()) {
                                val normalizedHyps = hypotheses.map {
                                    AdaptiveMemory.applyWords(it, learnedRaw)
                                }.distinctBy(Persian::key)
                                val primary = if (normalizedHyps.size == 1 || domainKeys.isEmpty()) {
                                    normalizedHyps.first()
                                } else {
                                    normalizedHyps.withIndex().maxByOrNull { (idx, cand) ->
                                        val toks = cand.split(' ', '‌', '\t').filter { it.length >= 2 }
                                        val hits = toks.count { Persian.key(it) in domainKeys }
                                        val firstBonus = if (idx == 0) 2 else 0
                                        hits * 10 + firstBonus + minOf(toks.size, 6)
                                    }?.value ?: normalizedHyps.first()
                                }
                                val rest = normalizedHyps.filter { it != primary }
                                if (primary.isNotBlank()) {
                                    cloudCollected.addAll(normalizedHyps)
                                    voice.cloudAlternatives = cloudCollected.distinctBy(Persian::key)
                                    deliver(Transcript(primary, uncertain = false, alternatives = rest))
                                }
                            }
                        },
                    )
                    if (outcome.fallbackToOffline && !stop.get()) {
                        needVosk = true
                        voice.preparing = true
                        voice.activeEngine = "offline_fallback"
                        voice.statusHint = if (outcome.receivedAny || outcome.fallbackReason == "network_lost" || outcome.fallbackReason == "cloud_stalled") {
                            tr(
                                "Connection lost — continuing seamlessly with offline AI",
                                "اینترنت قطع شد — ادامهٔ گفتار بدون وقفه با مدل آفلاین انجام می‌شود"
                            )
                        } else {
                            tr(
                                "Online speech unavailable — switched to offline AI",
                                "گفتار آنلاین در دسترس نبود — مدل آفلاین فعال شد"
                            )
                        }
                    }
                }

                if (needVosk && !stop.get()) {
                    if (voice.activeEngine.isBlank()) {
                        voice.activeEngine = if (customAudioStt) "custom_ai" else "offline_vosk"
                    }
                    val preferredWords = buildSet {
                        addAll(hintWords)
                        addAll(names)
                        for (src in listOf(dictionary, noteDictionary, learnedRaw)) {
                            for (line in src.lineSequence()) {
                                val rhs = line.substringAfter('=', "").trim()
                                if (rhs.isNotBlank()) {
                                    for (tok in rhs.split(' ', '\t')) {
                                        if (tok.length >= 2) add(tok)
                                    }
                                }
                            }
                        }
                    }
                    PersianModel.session(
                        ctx.applicationContext,
                        notes,
                        enhanced,
                        preferredWords,
                        isStopping = { stop.get() },
                    ) { decoder ->
                        if (stop.get()) return@session
                        // Never run per-utterance Main-thread SpeechRecognizer pipes during long Notes dictation or after offline failover.
                        if (useOnlineSpeech && !notes && voice.activeEngine != "offline_fallback") {
                            cloudBridge = OnlineSpeechBridge.startIfSupported(ctx.applicationContext)
                        }
                        var frames = 0
                        var lastText = 0
                        var hasWords = false
                        capture(stop, ready = { withContext(Dispatchers.Main) { voice.preparing = false } }) { chunk ->
                            appendPcm(chunk)
                            cloudBridge?.feed(chunk)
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
                                if (!notes && frames-lastText >= (if (hasWords) (if (keepGoing) 160 else 85) else 220)) stop.set(true)
                                val peak = chunk.maxOf { abs(it.toInt()) }
                                val nextLevel = (peak/8000f).coerceIn(0f,1f)
                                withContext(Dispatchers.Main) {
                                    if (voice.level != nextLevel) voice.level = nextLevel
                                    if (result != null) deliver(result) else if (voice.partial != partial) voice.partial = partial
                                }
                            }
                        }
                        val tail = decoder.finish()
                        val cloudAlts = cloudBridge?.finishAndCollect(timeoutMs = 1200L).orEmpty()
                        cloudBridge = null
                        if (cloudAlts.isNotEmpty()) synchronized(cloudCollected) { cloudCollected.addAll(cloudAlts) }
                        flushChunk(3200)
                        val finishedChunks = wavChunks.toList()
                        val mergedCloudAlts = synchronized(cloudCollected) { cloudCollected.toList() }
                        withContext(Dispatchers.Main) {
                            voice.cloudAlternatives = (voice.cloudAlternatives + mergedCloudAlts).distinctBy(Persian::key)
                            deliver(tail)
                            voice.recordedWav = finishedChunks.firstOrNull()
                            voice.recordedWavChunks = finishedChunks
                            voice.audioTruncated = truncated
                        }
                    }
                }
                if (!received && !voice.preparing) voice.error = tr("No speech detected. Try again or type.", "صدایی تشخیص داده نشد. دوباره بگویید یا تایپ کنید.")
                voice.completed = received && !voice.uncertain && !background
            } catch (e: CancellationException) {
                cloudBridge?.abort()
                throw e
            } catch (e: Throwable) {
                cloudBridge?.abort()
                if (e !is Exception && e !is LinkageError && e !is OutOfMemoryError) throw e
                voice.uncertain = true
                voice.error = if (voice.preparing) tr("Could not prepare speech recognition. Check storage and microphone access, or type.", "گفتار آماده نشد. فضای خالی، اینترنت و دسترسی میکروفون را بررسی کنید یا تایپ کنید.")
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
    var sessionStartedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(voice.listening) {
        if (!voice.listening) sessionStartedAt = 0L
    }
    LaunchedEffect(voice.listening,voice.preparing) {
        if (voice.listening && !voice.preparing && sessionStartedAt == 0L) {
            sessionStartedAt = SystemClock.elapsedRealtime()
        }
        while (voice.listening && !voice.preparing && !stop.get()) {
            val base = sessionStartedAt.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
            voice.elapsed = ((SystemClock.elapsedRealtime() - base) / 1000).toInt()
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
