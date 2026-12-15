package ir.projectmanager

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keyless Android cloud SpeechRecognizer bridge for API 33+.
 * Feeds the same 16 kHz mono PCM stream captured for Vosk via ParcelFileDescriptor pipe,
 * eliminating microphone contention and requiring zero user credentials or server setup.
 */
internal class OnlineSpeechBridge private constructor(
    private val recognizer: SpeechRecognizer,
    private val readFd: ParcelFileDescriptor,
    private val writeStream: ParcelFileDescriptor.AutoCloseOutputStream,
    private val deferred: CompletableDeferred<List<String>>,
) {
    @Volatile private var closed = false

    fun feed(samples: ShortArray) {
        if (closed || samples.isEmpty()) return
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

    suspend fun finishAndCollect(timeoutMs: Long = 3200L): List<String> {
        closePipe(closeReader = false)
        val results = withTimeoutOrNull(timeoutMs) { deferred.await() }.orEmpty()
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
            if (!CloudVault.hasNetwork(context)) return null
            val available = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
            if (!available) return null
            return withContext(Dispatchers.Main) {
                runCatching {
                    val pipe = ParcelFileDescriptor.createPipe()
                    val readFd = pipe[0]
                    val writeFd = pipe[1]
                    val writeStream = ParcelFileDescriptor.AutoCloseOutputStream(writeFd)
                    val deferred = CompletableDeferred<List<String>>()
                    val sr = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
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
                    OnlineSpeechBridge(sr, readFd, writeStream, deferred)
                }.onFailure {
                    if (it is IOException) Unit
                }.getOrNull()
            }
        }
    }
}
