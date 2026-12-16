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
    suspend fun session(context: Context, notes: Boolean = false, enhanced: Boolean = false, block: suspend (PersianDecoder) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            idle?.cancel()
            try {
                val model = loaded ?: Model(files(context).absolutePath).also { loaded = it }
                ensureActive()
                Recognizer(model,16000f).use { recognizer ->
                    recognizer.setWords(true)
                    // Allow a mid-sentence hesitation before committing the phrase.
                    recognizer.setEndpointerDelays(10f,if (notes) 1.35f else 1.25f,15f)
                    block(PersianDecoder(recognizer,model,notes,enhanced))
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

internal data class Transcript(val words: String, val uncertain: Boolean, val alternatives: List<String> = emptyList(),
                               val replay: List<String> = emptyList(),val weak: Set<Int> = emptySet()) {
    fun choices() = SpeechReplay.merge(words,alternatives,replay,weak)
    // Even high-posterior synthetic «ده» can sound like «نه». Require manual review.
    fun confusableClock() = Regex("(?:^| )(?:ساعت )?(?:نه|ده)(?: |$)").containsMatchIn(words)

    companion object {
        fun parse(json: String): Transcript {
            val result = JSONObject(json)
            val words = result.optString("text").trim().replace('ي','ی').replace('ك','ک')
            val tokens = result.optJSONArray("result")
            // Vosk alternatives have uncalibrated lattice scores. Use per-word posteriors instead.
            if (tokens == null || tokens.length() == 0) return Transcript(words,true)
            val weak = (0 until tokens.length()).filterNot {
                tokens.getJSONObject(it).optDouble("conf") in 0.85..1.0
            }.toSet()
            val aligned = words.split(' ').let { parts ->
                parts.size == tokens.length() && parts.indices.all {
                    Persian.key(tokens.getJSONObject(it).optString("word")) == Persian.key(parts[it])
                }
            }
            return Transcript(words,weak.isNotEmpty(),weak=if (aligned) weak else emptySet())
        }
    }
}

/** A second search only for uncertain, short utterances. Replay the same PCM
 * in memory against the shared model. Lattice likelihoods are not posteriors:
 * retain the primary word confidence, never auto-file a speculative repair. */
internal class PersianDecoder(private val engine: Recognizer,private val model: Model,private val notes: Boolean,private val enhanced: Boolean = false) {
    init {
        // Short commands often start in the very first audio frame. Supply
        // quiet context at the edge, not between actual words of a sentence.
        engine.acceptWaveForm(ShortArray(3200),3200)
    }
    private val buffer = ShortArray(16000*15)
    private var length = 0
    private var overflow = false
    fun feed(samples: ShortArray): Transcript? {
        if (samples.size > buffer.size-length) overflow = true
        if (!overflow) {
            samples.copyInto(buffer,length)
            length += samples.size
        }
        return if (engine.acceptWaveForm(samples,samples.size)) resolve(engine.result) else null
    }
    fun partial(): String = JSONObject(engine.partialResult).optString("partial")
    fun finish(): Transcript {
        if (length > 0) engine.acceptWaveForm(ShortArray(9600),9600)
        return resolve(engine.finalResult)
    }

    private fun resolve(json: String): Transcript {
        var primary = Transcript.parse(json)
        try {
            val hasDestinationMarker = !notes && ("پروژه" in primary.words || "بخش" in primary.words || "سکشن" in primary.words)
            if (!overflow && length >= 12000 && (notes || primary.uncertain || hasDestinationMarker) && NoteAudio.noisy(buffer,length)) {
                // A different acoustic view, never an instruction or a generated sentence.
                val filtered = NoteAudio.filter(buffer,length)
                try {
                    val cleaned = Recognizer(model,16000f).use { decoder ->
                        decoder.setWords(true)
                        decoder.acceptWaveForm(ShortArray(3200),3200)
                        decoder.acceptWaveForm(filtered,length)
                        decoder.acceptWaveForm(ShortArray(9600),9600)
                        Transcript.parse(decoder.finalResult)
                    }
                    if (notes) primary = NoteAudio.choose(primary,cleaned)
                    else if (cleaned.words.isNotBlank() && Persian.key(cleaned.words) != Persian.key(primary.words)) {
                        primary = primary.copy(alternatives = (primary.alternatives + cleaned.words).distinctBy(Persian::key))
                    }
                } finally { filtered.fill(0) }
            }
            if (overflow || length < 3200 || primary.words.isEmpty() ||
                (!primary.uncertain && (notes || (!primary.confusableClock() && !hasDestinationMarker)))) return primary
            val other = (primary.alternatives + Recognizer(model,16000f).use { second ->
                second.setMaxAlternatives(5)
                if (notes) second.acceptWaveForm(ShortArray(3200),3200)
                second.acceptWaveForm(buffer,length)
                if (notes) second.acceptWaveForm(ShortArray(9600),9600)
                val list = JSONObject(second.finalResult).optJSONArray("alternatives") ?: return primary
                (0 until list.length()).map { i ->
                    list.getJSONObject(i).optString("text").trim().replace('ي','ی').replace('ك','ک')
                }.filter { it.isNotBlank() && Persian.key(it) != Persian.key(primary.words) }.distinctBy(Persian::key)
            }).distinctBy(Persian::key)
            if (!enhanced || !primary.uncertain || length > 8*16000) return primary.copy(alternatives=other)
            // Alternate sample rates give the same model a second view of a
            // fast or slow voice. Do not replace primary text or confidence.
            val extra = mutableListOf<String>()
            for (rate in intArrayOf(94,106)) {
                val audio = SpeechReplay.resample(buffer,length,rate)
                try {
                    Recognizer(model,16000f).use { decoder ->
                        decoder.setMaxAlternatives(4)
                        decoder.acceptWaveForm(ShortArray(3200),3200)
                        decoder.acceptWaveForm(audio,audio.size)
                        decoder.acceptWaveForm(ShortArray(9600),9600)
                        val options = JSONObject(decoder.finalResult).optJSONArray("alternatives") ?: return@use
                        for (i in 0 until options.length()) {
                            extra += options.getJSONObject(i).optString("text").trim().replace('ي','ی').replace('ك','ک')
                        }
                    }
                } catch (_: RuntimeException) {
                    break // preserve the original alternatives on optional pass failure
                } finally { audio.fill(0) }
            }
            return primary.copy(alternatives=other,replay=extra)
        } catch (_: RuntimeException) {
            return primary.copy(uncertain=true)
        } finally {
            buffer.fill(0,0,length)
            length = 0
            overflow = false
        }
    }
}

internal object SpeechReplay {
    fun resample(input: ShortArray,length: Int,percent: Int): ShortArray {
        require(length in 1..minOf(input.size,128000) && percent in 90..110)
        return ShortArray((length*100+percent-1)/percent) { i ->
            val pos = i*percent
            val start = pos/100
            val fraction = pos%100
            val next = minOf(start+1,length-1)
            ((input[start]*(100-fraction)+input[next]*fraction)/100).toShort()
        }
    }

    // When a different speed changes multiple words, only suggest a local
    // substitution if the nearby words align. Do not mix unrelated positions.
    fun merge(primary: String,original: List<String>,extra: List<String>,weak: Set<Int>): List<String> {
        val seen = hashSetOf(Persian.key(primary))
        val initial = original.take(3)
        if (extra.isEmpty()) return initial
        val parts = primary.split(' ')
        val targeted = mutableListOf<String>()
        for (option in extra) {
            val words = option.split(' ')
            if (words.size != parts.size || parts.size > 64) continue
            for (i in weak) {
                if (i !in parts.indices || parts[i] == words[i]) continue
                val leftMatch = words.getOrNull(i-1)?.let(Persian::looseKey) == parts.getOrNull(i-1)?.let(Persian::looseKey)
                val rightMatch = words.getOrNull(i+1)?.let(Persian::looseKey) == parts.getOrNull(i+1)?.let(Persian::looseKey)
                if (!leftMatch || !rightMatch) continue
                targeted += parts.toMutableList().also { it[i] = words[i] }.joinToString(" ")
            }
        }
        return (initial+targeted+extra).filter {
            it.isNotBlank() && seen.add(Persian.key(it))
        }.take(5)
    }
}
