package ir.projectmanager

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** Extract only the pinned model files. Never publish a partial installation. */
internal object PersianModel {
    private const val version = "fa-0.42-977cb5fa"
    private val sizes = mapOf(
        "am/final.mdl" to 15379548, "graph/disambig_tid.int" to 50,
        "graph/HCLr.fst" to 33718634, "graph/Gr.fst" to 41476165,
        "graph/phones/word_boundary.int" to 1266, "conf/model.conf" to 289,
        "conf/mfcc.conf" to 128, "ivector/splice.conf" to 35,
        "ivector/final.dubm" to 168048, "ivector/final.ie.id" to 33,
        "ivector/global_cmvn.stats" to 1083, "ivector/final.ie" to 9927287,
        "ivector/online_cmvn.conf" to 95, "ivector/final.mat" to 44975
    )
    private fun complete(dir: File) = sizes.all { (name,size) -> dir.resolve(name).length() == size.toLong() }

    @Synchronized fun files(context: Context, root: File = context.noBackupFilesDir): File {
        val target = root.resolve(version)
        if (complete(target)) return target
        val stage = root.resolve("$version.tmp")
        stage.deleteRecursively()
        target.deleteRecursively()
        try {
            ZipInputStream(context.assets.open("fa.zip").buffered()).use { zip ->
                while (true) {
                    val item = zip.nextEntry ?: break
                    val path = item.name.substringAfter('/')
                    if (path !in sizes) continue
                    val file = stage.resolve(path)
                    file.parentFile?.mkdirs()
                    file.outputStream().use { zip.copyTo(it,65536) }
                }
            }
            if (!complete(stage) || !stage.renameTo(target)) throw IOException("Incomplete Persian model")
            return target
        } finally { stage.deleteRecursively() }
    }

    // Serialize sessions and reuse the expensive native model only for nearby dictations.
    private val lock = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var idle: Job? = null
    private var loaded: Model? = null
    suspend fun session(context: Context, block: suspend (PersianDecoder) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            idle?.cancel()
            try {
                val model = loaded ?: Model(files(context).absolutePath).also { loaded = it }
                ensureActive()
                Recognizer(model,16000f).use { recognizer ->
                    recognizer.setWords(true)
                    block(PersianDecoder(recognizer))
                }
            } finally {
                idle = cleanup.launch {
                    delay(60000)
                    lock.withLock {
                        ensureActive()
                        loaded?.close()
                        loaded = null
                    }
                }
            }
        }
    }
}

internal data class Transcript(val words: String, val uncertain: Boolean) {
    // Even high-posterior synthetic «ده» can sound like «نه». Require manual review.
    fun confusableClock() = Regex("(?:^| )(?:ساعت )?(?:نه|ده)(?: |$)").containsMatchIn(words)

    companion object {
        fun parse(json: String): Transcript {
            val result = JSONObject(json)
            val words = result.optString("text").trim().replace('ي','ی').replace('ك','ک')
            val tokens = result.optJSONArray("result")
            // Vosk alternatives have uncalibrated lattice scores. Use per-word posteriors instead.
            val doubtful = tokens == null || tokens.length() == 0 || (0 until tokens.length()).any {
                !(tokens.getJSONObject(it).optDouble("conf") in 0.85..1.0)
            }
            return Transcript(words,doubtful)
        }
    }
}

internal class PersianDecoder(private val engine: Recognizer) {
    fun feed(samples: ShortArray): Transcript? = if (engine.acceptWaveForm(samples,samples.size))
        Transcript.parse(engine.result) else null
    fun partial(): String = JSONObject(engine.partialResult).optString("partial")
    fun finish(): Transcript = Transcript.parse(engine.finalResult)
}
