package ir.projectmanager

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class OnlineMicOutcome(
    val receivedAny: Boolean,
    val cloudHypotheses: List<String>,
    val fallbackToOffline: Boolean,
    val fallbackReason: String? = null,
)

/** Pure state machine decisions for mid-speech online->offline failover, testable on JVM. */
internal object OnlineFailoverPolicy {
    const val END_OF_SPEECH_STALL_MS = 3200L
    const val PARTIAL_STALL_MS = 4800L

    fun shouldAbortForNetwork(stopped: Boolean, networkLostFlag: Boolean, hasNetwork: Boolean): Boolean =
        !stopped && (networkLostFlag || !hasNetwork)

    fun isStalled(
        stopped: Boolean,
        nowMs: Long,
        endOfSpeechAtMs: Long,
        lastPartialAtMs: Long,
        hasUncommittedPartial: Boolean,
    ): Boolean {
        if (stopped) return false
        if (endOfSpeechAtMs > 0L && nowMs - endOfSpeechAtMs >= END_OF_SPEECH_STALL_MS) return true
        if (hasUncommittedPartial && endOfSpeechAtMs == 0L && lastPartialAtMs > 0L &&
            nowMs - lastPartialAtMs >= PARTIAL_STALL_MS
        ) return true
        return false
    }

    fun shouldFallbackOnFailure(
        stopped: Boolean,
        errorCode: Int,
        networkLost: Boolean,
        hasNetwork: Boolean,
    ): Boolean {
        if (stopped) return false
        if (networkLost || !hasNetwork) return true
        val recoverableSilence = errorCode == SpeechRecognizer.ERROR_NO_MATCH ||
            errorCode == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
        return !recoverableSilence
    }
}

/**
 * Direct-microphone Android cloud SpeechRecognizer session for API 28–36.
 * Uses Google / system RecognitionService with EXTRA_PREFER_OFFLINE = false,
 * streams partial results and RMS levels, restarts seamlessly across pauses in
 * continuous mode, monitors mid-speech connectivity/stalls, rescues partials,
 * and hands off seamlessly to offline recognition if network drops mid-speech.
 */
internal object OnlineMicSession {
    private val googlePackages = listOf(
        "com.google.android.tts",
        "com.google.android.googlequicksearchbox",
        "com.google.android.as",
    )

    @Suppress("DEPRECATION")
    fun findGoogleComponent(context: Context): ComponentName? = runCatching {
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val services = context.packageManager.queryIntentServices(intent, 0)
        for (pkg in googlePackages) {
            val match = services.firstOrNull { it.serviceInfo?.packageName == pkg }
            if (match?.serviceInfo != null) {
                return@runCatching ComponentName(match.serviceInfo.packageName, match.serviceInfo.name)
            }
        }
        services.firstOrNull()?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
    }.getOrNull()

    @Suppress("DEPRECATION")
    fun hasRecognizer(context: Context): Boolean = runCatching {
        if (SpeechRecognizer.isRecognitionAvailable(context)) return@runCatching true
        val services = context.packageManager.queryIntentServices(
            Intent(RecognitionService.SERVICE_INTERFACE), 0
        )
        services.isNotEmpty()
    }.getOrDefault(false)

    private fun recognitionIntent(continuous: Boolean): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR")
        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
            if (continuous) 4200L else 2200L
        )
        putExtra(
            RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
            if (continuous) 2600L else 1400L
        )
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1600L)
    }

    private sealed class UtteranceResult {
        class Words(val hypotheses: List<String>) : UtteranceResult()
        class Failure(val code: Int) : UtteranceResult()
    }

    suspend fun run(
        context: Context,
        continuous: Boolean,
        notes: Boolean,
        maxSeconds: Int,
        stop: AtomicBoolean,
        onReady: () -> Unit,
        onRms: (Float) -> Unit,
        onPartial: (String) -> Unit,
        onWords: (List<String>) -> Unit,
    ): OnlineMicOutcome {
        val appCtx = context.applicationContext
        val startedAt = SystemClock.elapsedRealtime()
        var lastSpeechAt = startedAt
        var receivedAny = false
        var readyReported = false
        val collected = mutableListOf<String>()
        var customComponent: ComponentName? = null
        var triedGoogleFallbackComponent = false
        var noMatchStreak = 0

        val networkLost = AtomicBoolean(!CloudVault.hasNetwork(appCtx))
        val connectivityManager = runCatching {
            appCtx.getSystemService(ConnectivityManager::class.java)
        }.getOrNull()
        val networkCallback = if (connectivityManager != null) {
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (CloudVault.hasNetwork(appCtx)) networkLost.set(false)
                }

                override fun onLost(network: Network) {
                    if (!CloudVault.hasNetwork(appCtx)) networkLost.set(true)
                }

                override fun onUnavailable() {
                    if (!CloudVault.hasNetwork(appCtx)) networkLost.set(true)
                }
            }
        } else null
        if (connectivityManager != null && networkCallback != null) {
            runCatching {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                connectivityManager.registerNetworkCallback(req, networkCallback)
            }
        }

        try {
            while (!stop.get()) {
                val elapsedSec = (SystemClock.elapsedRealtime() - startedAt) / 1000L
                if (elapsedSec >= maxSeconds) break

                if (OnlineFailoverPolicy.shouldAbortForNetwork(stop.get(), networkLost.get(), CloudVault.hasNetwork(appCtx))) {
                    return OnlineMicOutcome(
                        receivedAny = receivedAny,
                        cloudHypotheses = collected.distinctBy(Persian::key),
                        fallbackToOffline = true,
                        fallbackReason = "network_lost",
                    )
                }

                val deferred = CompletableDeferred<UtteranceResult>()
                val readySignal = CompletableDeferred<Boolean>()
                var lastPartial = ""
                val lastPartialAt = AtomicLong(0L)
                val endOfSpeechAt = AtomicLong(0L)
                var partialRescuedThisUtterance = false
                val sr = withContext(Dispatchers.Main) {
                    runCatching {
                        val recognizer = if (customComponent != null) {
                            SpeechRecognizer.createSpeechRecognizer(appCtx, customComponent)
                        } else if (SpeechRecognizer.isRecognitionAvailable(appCtx)) {
                            SpeechRecognizer.createSpeechRecognizer(appCtx)
                        } else {
                            val fallbackComp = findGoogleComponent(appCtx)
                            if (fallbackComp != null) {
                                triedGoogleFallbackComponent = true
                                SpeechRecognizer.createSpeechRecognizer(appCtx, fallbackComp)
                            } else null
                        }
                        recognizer?.apply {
                            setRecognitionListener(object : RecognitionListener {
                                override fun onReadyForSpeech(params: Bundle?) {
                                    if (!readySignal.isCompleted) readySignal.complete(true)
                                    if (!readyReported) {
                                        readyReported = true
                                        onReady()
                                    }
                                }
                                override fun onBeginningOfSpeech() {
                                    if (!readySignal.isCompleted) readySignal.complete(true)
                                    endOfSpeechAt.set(0L)
                                    lastSpeechAt = SystemClock.elapsedRealtime()
                                }
                                override fun onRmsChanged(rmsdB: Float) {
                                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                                    onRms(normalized)
                                }
                                override fun onBufferReceived(buffer: ByteArray?) {}
                                override fun onEndOfSpeech() {
                                    endOfSpeechAt.compareAndSet(0L, SystemClock.elapsedRealtime())
                                }
                                override fun onError(error: Int) {
                                    if (!readySignal.isCompleted) readySignal.complete(false)
                                    if (!deferred.isCompleted) deferred.complete(UtteranceResult.Failure(error))
                                }
                                override fun onResults(results: Bundle?) {
                                    if (!readySignal.isCompleted) readySignal.complete(true)
                                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                        ?.map { it.replace('ي', 'ی').replace('ك', 'ک').trim() }
                                        ?.filter { it.isNotBlank() }
                                        ?.distinctBy(Persian::key)
                                        .orEmpty()
                                    if (!deferred.isCompleted) deferred.complete(UtteranceResult.Words(list))
                                }
                                override fun onPartialResults(partialResults: Bundle?) {
                                    if (!readySignal.isCompleted) readySignal.complete(true)
                                    val top = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                        ?.firstOrNull()
                                        ?.replace('ي', 'ی')
                                        ?.replace('ك', 'ک')
                                        ?.trim()
                                        .orEmpty()
                                    if (top.isNotBlank()) {
                                        lastPartial = top
                                        val now = SystemClock.elapsedRealtime()
                                        lastPartialAt.set(now)
                                        lastSpeechAt = now
                                        onPartial(top)
                                    }
                                }
                                override fun onEvent(eventType: Int, params: Bundle?) {}
                            })
                            startListening(recognitionIntent(continuous))
                        }
                    }.getOrNull()
                }

                if (sr == null) {
                    return OnlineMicOutcome(
                        receivedAny = receivedAny,
                        cloudHypotheses = collected.distinctBy(Persian::key),
                        fallbackToOffline = !stop.get(),
                        fallbackReason = "recognizer_unavailable",
                    )
                }

                suspend fun teardownRecognizer() {
                    withContext(Dispatchers.Main) {
                        runCatching { sr.cancel() }
                        runCatching { sr.destroy() }
                        onPartial("")
                        onRms(0f)
                    }
                }

                fun rescuePartialIfNeeded(): Boolean {
                    if (partialRescuedThisUtterance) return false
                    val rescued = lastPartial.trim()
                    if (rescued.isBlank()) return false
                    partialRescuedThisUtterance = true
                    receivedAny = true
                    lastSpeechAt = SystemClock.elapsedRealtime()
                    collected.add(rescued)
                    onWords(listOf(rescued))
                    return true
                }

                // Wait up to 3.8s for onReadyForSpeech, aborting promptly if network drops
                val readyDeadline = SystemClock.elapsedRealtime() + 3800L
                var abortedForNetwork = false
                while (!readySignal.isCompleted && !deferred.isCompleted && !stop.get()) {
                    if (OnlineFailoverPolicy.shouldAbortForNetwork(stop.get(), networkLost.get(), CloudVault.hasNetwork(appCtx))) {
                        abortedForNetwork = true
                        break
                    }
                    if (SystemClock.elapsedRealtime() >= readyDeadline) break
                    delay(80)
                }
                val becameReady = readySignal.isCompleted && readySignal.getCompleted()
                if (abortedForNetwork) {
                    teardownRecognizer()
                    delay(120)
                    return OnlineMicOutcome(
                        receivedAny = receivedAny,
                        cloudHypotheses = collected.distinctBy(Persian::key),
                        fallbackToOffline = true,
                        fallbackReason = "network_lost",
                    )
                }
                if (!becameReady && !deferred.isCompleted) {
                    teardownRecognizer()
                    if (!triedGoogleFallbackComponent && !stop.get() && CloudVault.hasNetwork(appCtx)) {
                        val googleComp = findGoogleComponent(appCtx)
                        if (googleComp != null && googleComp != customComponent) {
                            triedGoogleFallbackComponent = true
                            customComponent = googleComp
                            continue
                        }
                    }
                    if (!stop.get()) delay(120)
                    return OnlineMicOutcome(
                        receivedAny = receivedAny,
                        cloudHypotheses = collected.distinctBy(Persian::key),
                        fallbackToOffline = !stop.get(),
                        fallbackReason = "ready_timeout",
                    )
                }

                // Wait while listening; honor stop button, network drops, and cloud socket stalls promptly
                var outcome: UtteranceResult? = null
                var stoppedManually = false
                var failoverReason: String? = null
                while (!deferred.isCompleted) {
                    if (stop.get()) {
                        if (!stoppedManually) {
                            stoppedManually = true
                            withContext(Dispatchers.Main) { runCatching { sr.stopListening() } }
                            outcome = withTimeoutOrNull(1600L) { deferred.await() }
                            break
                        }
                    }
                    val now = SystemClock.elapsedRealtime()
                    if (OnlineFailoverPolicy.shouldAbortForNetwork(stop.get(), networkLost.get(), CloudVault.hasNetwork(appCtx))) {
                        failoverReason = "network_lost"
                        break
                    }
                    if (OnlineFailoverPolicy.isStalled(
                            stopped = stop.get(),
                            nowMs = now,
                            endOfSpeechAtMs = endOfSpeechAt.get(),
                            lastPartialAtMs = lastPartialAt.get(),
                            hasUncommittedPartial = lastPartial.isNotBlank() && !partialRescuedThisUtterance,
                        )
                    ) {
                        failoverReason = "cloud_stalled"
                        break
                    }
                    if ((now - startedAt) / 1000L >= maxSeconds) {
                        stop.set(true)
                        withContext(Dispatchers.Main) { runCatching { sr.stopListening() } }
                        outcome = withTimeoutOrNull(1400L) { deferred.await() }
                        break
                    }
                    delay(80)
                }
                if (failoverReason != null && !deferred.isCompleted) {
                    teardownRecognizer()
                    rescuePartialIfNeeded()
                    delay(120)
                    return OnlineMicOutcome(
                        receivedAny = receivedAny,
                        cloudHypotheses = collected.distinctBy(Persian::key),
                        fallbackToOffline = true,
                        fallbackReason = failoverReason,
                    )
                }
                if (outcome == null && deferred.isCompleted) {
                    outcome = deferred.await()
                }

                teardownRecognizer()

                when (outcome) {
                    is UtteranceResult.Words -> {
                        val list = outcome.hypotheses
                        if (list.isNotEmpty()) {
                            noMatchStreak = 0
                            receivedAny = true
                            lastSpeechAt = SystemClock.elapsedRealtime()
                            collected.addAll(list)
                            onWords(list)
                            if (!continuous || stop.get()) break
                            delay(70)
                            continue
                        }
                        if (rescuePartialIfNeeded() && (!continuous || stop.get())) break
                        noMatchStreak++
                    }
                    is UtteranceResult.Failure -> {
                        val code = outcome.code
                        val recoverableSilence = code == SpeechRecognizer.ERROR_NO_MATCH ||
                            code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        if (recoverableSilence) {
                            rescuePartialIfNeeded()
                        }
                        if (stop.get()) break
                        if (OnlineFailoverPolicy.shouldAbortForNetwork(stop.get(), networkLost.get(), CloudVault.hasNetwork(appCtx))) {
                            rescuePartialIfNeeded()
                            delay(120)
                            return OnlineMicOutcome(
                                receivedAny = receivedAny,
                                cloudHypotheses = collected.distinctBy(Persian::key),
                                fallbackToOffline = true,
                                fallbackReason = "network_lost",
                            )
                        }
                        if (recoverableSilence) {
                            noMatchStreak++
                            val idleMs = SystemClock.elapsedRealtime() - lastSpeechAt
                            if (!continuous) {
                                if (!notes && receivedAny) break
                                if (!notes && !receivedAny && noMatchStreak >= 2) break
                            } else {
                                if (!notes && receivedAny && idleMs >= 16000L) break
                                if (!notes && !receivedAny && noMatchStreak >= 6) break
                                if (notes && receivedAny && idleMs >= 7000L) break
                                if (notes && noMatchStreak >= 7 && !receivedAny) break
                            }
                            delay(120)
                            continue
                        }
                        // Try Google component once if default recognizer failed with language/client error before speech
                        val componentRetryable = code == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                            code == SpeechRecognizer.ERROR_CLIENT ||
                            code == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                        if (!receivedAny && componentRetryable && !triedGoogleFallbackComponent) {
                            val googleComp = findGoogleComponent(appCtx)
                            if (googleComp != null && googleComp != customComponent) {
                                triedGoogleFallbackComponent = true
                                customComponent = googleComp
                                delay(100)
                                continue
                            }
                        }
                        rescuePartialIfNeeded()
                        delay(120)
                        return OnlineMicOutcome(
                            receivedAny = receivedAny,
                            cloudHypotheses = collected.distinctBy(Persian::key),
                            fallbackToOffline = true,
                            fallbackReason = "cloud_error_$code",
                        )
                    }
                    null -> {
                        rescuePartialIfNeeded()
                        break
                    }
                }
            }
        } finally {
            if (connectivityManager != null && networkCallback != null) {
                runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            }
        }

        return OnlineMicOutcome(
            receivedAny = receivedAny,
            cloudHypotheses = collected.distinctBy(Persian::key),
            fallbackToOffline = false,
        )
    }
}

/**
 * Keyless Android cloud SpeechRecognizer bridge for API 33+ when AudioRecord owns the microphone
 * (e.g. when capturing WAV for custom Whisper/PM backend).
 */
internal class OnlineSpeechBridge private constructor(
    private val appCtx: Context,
    private val recognizer: SpeechRecognizer,
    private val readFd: ParcelFileDescriptor,
    private val writeStream: ParcelFileDescriptor.AutoCloseOutputStream,
    private val deferred: CompletableDeferred<List<String>>,
) {
    @Volatile private var closed = false

    fun feed(samples: ShortArray) {
        if (closed || samples.isEmpty()) return
        if (!CloudVault.hasNetwork(appCtx)) {
            closePipe()
            return
        }
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        runCatching { writeStream.write(bytes) }.onFailure { closePipe() }
    }

    private fun closePipe(closeReader: Boolean = false) {
        if (!closed) {
            closed = true
            runCatching { writeStream.flush() }
            runCatching { writeStream.close() }
        }
        if (closeReader) {
            runCatching { readFd.close() }
        }
    }

    suspend fun finishAndCollect(timeoutMs: Long = 1200L): List<String> {
        closePipe(closeReader = false)
        val waitMs = if (CloudVault.hasNetwork(appCtx)) timeoutMs else minOf(timeoutMs, 150L)
        val results = withTimeoutOrNull(waitMs) { deferred.await() }.orEmpty()
        withContext(Dispatchers.Main) {
            runCatching { recognizer.cancel() }
            runCatching { recognizer.destroy() }
        }
        closePipe(closeReader = true)
        return results
    }

    fun abort() {
        closePipe(closeReader = true)
        deferred.complete(emptyList())
    }

    companion object {
        suspend fun startIfSupported(context: Context): OnlineSpeechBridge? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            val appCtx = context.applicationContext
            if (!CloudVault.hasNetwork(appCtx)) return null
            val available = runCatching { SpeechRecognizer.isRecognitionAvailable(appCtx) }.getOrDefault(false)
            if (!available) return null
            return withContext(Dispatchers.Main) {
                runCatching {
                    val pipe = ParcelFileDescriptor.createPipe()
                    val readFd = pipe[0]
                    val writeFd = pipe[1]
                    val writeStream = ParcelFileDescriptor.AutoCloseOutputStream(writeFd)
                    val deferred = CompletableDeferred<List<String>>()
                    val sr = SpeechRecognizer.createSpeechRecognizer(appCtx)
                    sr.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onError(error: Int) {
                            if (!deferred.isCompleted) deferred.complete(emptyList())
                        }
                        override fun onResults(results: Bundle?) {
                            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.map { it.trim() }
                                ?.filter { it.isNotBlank() }
                                .orEmpty()
                            if (!deferred.isCompleted) deferred.complete(list)
                        }
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "fa-IR")
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                    }
                    sr.startListening(intent)
                    OnlineSpeechBridge(appCtx, sr, readFd, writeStream, deferred)
                }.onFailure {
                    if (it is IOException) Unit
                }.getOrNull()
            }
        }
    }
}
