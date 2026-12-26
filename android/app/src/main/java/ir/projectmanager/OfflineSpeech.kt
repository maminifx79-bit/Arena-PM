package ir.projectmanager

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/** Extract only the pinned offline speech models. Never publish a partial installation. */
internal object PersianModel {
    private const val version = "fa-0.42-977cb5fa"
    private const val shenavaVersion = "shenava-koochik-int8-v1"
    private const val shenavaModelSha = "9d487fc2aa8cdb742a6e2f000be4c25e6b620faf73c9a335fdb310cc7879182e"
    private const val shenavaTokensSha = "8e192963f6e666dfa5721e5cbd4710bc1ef592460a45f08cefc94b2db16a6954"
    private const val cacheFolder = "pm-models"

    internal fun defaultRoot(context: Context): File =
        File(context.cacheDir, cacheFolder).apply { mkdirs() }

    private fun dirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    internal fun legacyModelBytes(context: Context): Long {
        val base = context.noBackupFilesDir
        if (!base.isDirectory) return 0L
        return base.listFiles().orEmpty()
            .filter { it.name.startsWith("fa-") || it.name.startsWith("shenava-") }
            .sumOf(::dirSize)
    }

    internal fun cachedModelBytes(context: Context): Long {
        val root = File(context.cacheDir, cacheFolder)
        return if (root.isDirectory) dirSize(root) else 0L
    }

    /** Sweep legacy noBackupFilesDir extracts and orphaned temp/old model dirs. */
    internal fun sweepLegacyModels(context: Context): Long {
        var freed = 0L
        val legacyBase = context.noBackupFilesDir
        if (legacyBase.isDirectory) {
            legacyBase.listFiles().orEmpty().forEach { entry ->
                val name = entry.name
                if (name.startsWith("fa-") || name.startsWith("shenava-")) {
                    freed += dirSize(entry)
                    entry.deleteRecursively()
                }
            }
        }
        val cacheRoot = File(context.cacheDir, cacheFolder)
        if (cacheRoot.isDirectory) {
            cacheRoot.listFiles().orEmpty().forEach { entry ->
                val name = entry.name
                val known = name == version || name == shenavaVersion
                if (!known || name.endsWith(".tmp")) {
                    freed += dirSize(entry)
                    entry.deleteRecursively()
                }
            }
        }
        return freed
    }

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

    @Synchronized fun files(context: Context, root: File = defaultRoot(context)): File {
        root.mkdirs()
        val target = root.resolve(version)
        if (complete(target)) return target
        val stage = root.resolve("$version.tmp")
        stage.deleteRecursively()
        target.deleteRecursively()
        try {
            ZipInputStream(context.assets.open("fa.zip").buffered(65536)).use { zip ->
                val buf = ByteArray(65536)
                while (true) {
                    val item = zip.nextEntry ?: break
                    val path = item.name.substringAfter('/')
                    if (path !in sizes) continue
                    val file = stage.resolve(path)
                    file.parentFile?.mkdirs()
                    file.outputStream().buffered(65536).use { dst ->
                        while (true) {
                            val n = zip.read(buf)
                            if (n <= 0) break
                            dst.write(buf, 0, n)
                        }
                    }
                }
            }
            if (!complete(stage) || !stage.renameTo(target)) throw IOException("Incomplete Persian model")
            return target
        } finally { stage.deleteRecursively() }
    }

    @Synchronized fun shenavaFiles(context: Context, root: File = defaultRoot(context)): File? {
        root.mkdirs()
        val target = root.resolve(shenavaVersion)
        val marker = target.resolve("ready.sha256")
        val modelFile = target.resolve("model.int8.onnx")
        val tokensFile = target.resolve("tokens.txt")
        if (marker.isFile && marker.readText().trim() == shenavaModelSha &&
            modelFile.length() > 100_000_000L && tokensFile.length() > 1000L) {
            return target
        }
        val stage = root.resolve("$shenavaVersion.tmp")
        stage.deleteRecursively()
        target.deleteRecursively()
        try {
            val stream = try {
                context.assets.open("shenava.zip")
            } catch (_: IOException) {
                return null
            }
            val digests = mutableMapOf<String, String>()
            ZipInputStream(stream.buffered(16384)).use { zip ->
                val buf = ByteArray(16384)
                while (true) {
                    val item = zip.nextEntry ?: break
                    val name = item.name.substringAfterLast('/')
                    if (name != "model.int8.onnx" && name != "tokens.txt") continue
                    val out = stage.resolve(name)
                    out.parentFile?.mkdirs()
                    val md = MessageDigest.getInstance("SHA-256")
                    var chunks = 0
                    out.outputStream().buffered(16384).use { dst ->
                        val dis = DigestInputStream(zip, md)
                        while (true) {
                            val n = dis.read(buf)
                            if (n <= 0) break
                            dst.write(buf, 0, n)
                            if ((++chunks and 0xFF) == 0) Thread.yield()
                        }
                    }
                    digests[name] = md.digest().joinToString("") { "%02x".format(it) }
                }
            }
            if ("model.int8.onnx" !in digests || "tokens.txt" !in digests) return null
            if (digests["model.int8.onnx"] != shenavaModelSha || digests["tokens.txt"] != shenavaTokensSha) {
                throw IOException("Incomplete Shenava neural model")
            }
            stage.resolve("ready.sha256").writeText(shenavaModelSha)
            if (!stage.renameTo(target)) throw IOException("Unable to activate Shenava neural model")
            return target
        } finally { stage.deleteRecursively() }
    }

    private fun openShenava(context: Context): OfflineRecognizer? {
        val prevPriority = runCatching {
            android.os.Process.getThreadPriority(android.os.Process.myTid())
        }.getOrNull()
        return try {
            try {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_LOWEST)
            } catch (_: Throwable) {}
            val dir = shenavaFiles(context) ?: return null
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 2)
            OfflineRecognizer(
                assetManager = null,
                config = OfflineRecognizerConfig(
                    modelConfig = OfflineModelConfig(
                        nemo = OfflineNemoEncDecCtcModelConfig(model = dir.resolve("model.int8.onnx").absolutePath),
                        tokens = dir.resolve("tokens.txt").absolutePath,
                        numThreads = threads,
                        provider = "cpu",
                    ),
                    decodingMethod = "greedy_search",
                ),
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (prevPriority != null) {
                runCatching { android.os.Process.setThreadPriority(prevPriority) }
            }
        }
    }

    // Serialize sessions and reuse the expensive native models only for nearby dictations.
    private val lock = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val shenavaIo = Dispatchers.IO.limitedParallelism(1)
    private var idle: Job? = null
    private var uiHiddenTrimJob: Job? = null
    private var shenavaJob: Job? = null
    private var loaded: Model? = null
    @Volatile private var loadedShenava: OfflineRecognizer? = null
    @Volatile private var activeSession = false
    @Volatile private var lastUsedAtMs = 0L

    internal fun noteForeground() {
        uiHiddenTrimJob?.cancel()
        uiHiddenTrimJob = null
    }

    private fun deleteDirEntry(root: File, name: String): Long {
        val dir = root.resolve(name)
        if (!dir.exists()) return 0L
        val bytes = dirSize(dir)
        dir.deleteRecursively()
        return bytes
    }

    suspend fun clearExtractedCache(context: Context, includeVosk: Boolean = true): Long = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        lock.withLock {
            if (activeSession) return@withLock 0L
            idle?.cancel()
            idle = null
            uiHiddenTrimJob?.cancel()
            uiHiddenTrimJob = null
            shenavaJob?.cancelAndJoin()
            shenavaJob = null
            loadedShenava?.release()
            loadedShenava = null
            if (includeVosk) {
                loaded?.close()
                loaded = null
            }
            var freed = sweepLegacyModels(appContext)
            val root = File(appContext.cacheDir, cacheFolder)
            if (root.isDirectory) {
                freed += deleteDirEntry(root, shenavaVersion)
                if (includeVosk) freed += deleteDirEntry(root, version)
            }
            freed
        }
    }

    fun trimExtractedCache(context: Context, level: Int) {
        val appContext = context.applicationContext
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            // RAM pressure while foregrounded: release native models in memory without deleting disk extracts
            // so a subsequent voice tap does not thrash CPU/flash by re-extracting 200 MB.
            cleanup.launch {
                lock.withLock {
                    if (activeSession) return@withLock
                    shenavaJob?.cancelAndJoin()
                    shenavaJob = null
                    loadedShenava?.release()
                    loadedShenava = null
                    if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
                        loaded?.close()
                        loaded = null
                    }
                }
            }
            return
        }
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE) {
            uiHiddenTrimJob?.cancel()
            uiHiddenTrimJob = null
            cleanup.launch { clearExtractedCache(appContext, includeVosk = true) }
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            // Wait 20s in background before reclaiming Shenava (~106 MB) and 60s before reclaiming Vosk (~101 MB),
            // cancelled immediately if the user returns to the app. Avoids thrashing during brief switches.
            uiHiddenTrimJob?.cancel()
            uiHiddenTrimJob = cleanup.launch {
                delay(20_000)
                clearExtractedCache(appContext, includeVosk = false)
                delay(40_000)
                clearExtractedCache(appContext, includeVosk = true)
            }
        }
    }

    suspend fun sweepStaleCache(context: Context, maxIdleMs: Long = 30 * 60_000L): Long = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        lock.withLock {
            if (activeSession) return@withLock 0L
            var freed = sweepLegacyModels(appContext)
            val age = System.currentTimeMillis() - lastUsedAtMs
            if (loaded == null && loadedShenava == null && (lastUsedAtMs == 0L || age >= maxIdleMs)) {
                val root = File(appContext.cacheDir, cacheFolder)
                if (root.isDirectory) {
                    freed += deleteDirEntry(root, shenavaVersion)
                    freed += deleteDirEntry(root, version)
                }
            }
            freed
        }
    }

    private fun warmShenavaAsync(context: Context) {
        if (loadedShenava != null || shenavaJob?.isActive == true) return
        val appContext = context.applicationContext
        shenavaJob = cleanup.launch(shenavaIo) {
            if (loadedShenava == null) {
                loadedShenava = openShenava(appContext)
            }
        }
    }

    private fun awaitShenava(context: Context, timeoutMs: Long = 2400L): OfflineRecognizer? {
        loadedShenava?.let { return it }
        if (shenavaJob == null) warmShenavaAsync(context)
        val job = shenavaJob ?: return loadedShenava
        if (job.isActive) {
            runBlocking {
                withTimeoutOrNull(timeoutMs) { job.join() }
            }
        }
        return loadedShenava
    }

    suspend fun session(
        context: Context,
        notes: Boolean = false,
        enhanced: Boolean = false,
        preferredWords: Set<String> = emptySet(),
        isStopping: () -> Boolean = { false },
        block: suspend (PersianDecoder) -> Unit,
    ) = withContext(Dispatchers.IO) {
        lock.withLock {
            idle?.cancel()
            uiHiddenTrimJob?.cancel()
            uiHiddenTrimJob = null
            activeSession = true
            lastUsedAtMs = System.currentTimeMillis()
            val appContext = context.applicationContext
            sweepLegacyModels(appContext)
            warmShenavaAsync(appContext)
            try {
                val model = loaded ?: Model(files(appContext).absolutePath).also { loaded = it }
                ensureActive()
                Recognizer(model,16000f).use { recognizer ->
                    recognizer.setWords(true)
                    // Allow a natural mid-sentence hesitation before committing the phrase.
                    recognizer.setEndpointerDelays(10f, if (notes) 1.80f else 1.65f, 15f)
                    block(
                        PersianDecoder(
                            engine = recognizer,
                            model = model,
                            shenavaProvider = { loadedShenava },
                            warmShenava = { warmShenavaAsync(appContext) },
                            awaitShenava = { if (notes || isStopping()) loadedShenava else awaitShenava(appContext, 450L) },
                            notes = notes,
                            enhanced = enhanced,
                            preferredWords = preferredWords,
                            isStopping = isStopping,
                        )
                    )
                }
            } finally {
                activeSession = false
                lastUsedAtMs = System.currentTimeMillis()
                if (loadedShenava == null) {
                    shenavaJob?.cancel()
                    shenavaJob = null
                }
                idle = cleanup.launch {
                    delay(60000)
                    lock.withLock {
                        if (activeSession) return@withLock
                        ensureActive()
                        shenavaJob?.cancelAndJoin()
                        shenavaJob = null
                        loaded?.close()
                        loaded = null
                        loadedShenava?.release()
                        loadedShenava = null
                        // Shenava (~106 MB) re-extracts asynchronously during speech, so drop it immediately when idle.
                        val root = File(appContext.cacheDir, cacheFolder)
                        if (root.isDirectory) deleteDirEntry(root, shenavaVersion)
                    }
                    // If still idle 2 more minutes, reclaim Vosk (~101 MB) too.
                    delay(120000)
                    lock.withLock {
                        if (activeSession || loaded != null || loadedShenava != null) return@withLock
                        ensureActive()
                        val root = File(appContext.cacheDir, cacheFolder)
                        if (root.isDirectory) {
                            deleteDirEntry(root, shenavaVersion)
                            deleteDirEntry(root, version)
                        }
                    }
                }
            }
        }
    }
}

internal data class VoskToken(val word: String, val conf: Double)

internal data class Transcript(
    val words: String,
    val uncertain: Boolean,
    val alternatives: List<String> = emptyList(),
    val replay: List<String> = emptyList(),
    val weak: Set<Int> = emptySet(),
    val wordTokens: List<VoskToken> = emptyList(),
) {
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
            val parsedTokens = (0 until tokens.length()).map { i ->
                val obj = tokens.getJSONObject(i)
                VoskToken(
                    word = obj.optString("word").trim().replace('ي','ی').replace('ك','ک'),
                    conf = obj.optDouble("conf"),
                )
            }
            val weak = parsedTokens.indices.filterNot { parsedTokens[it].conf in 0.85..1.0 }.toSet()
            val aligned = words.split(' ').let { parts ->
                parts.size == parsedTokens.size && parts.indices.all {
                    Persian.key(parsedTokens[it].word) == Persian.key(parts[it])
                }
            }
            return Transcript(
                words = words,
                uncertain = weak.isNotEmpty(),
                weak = if (aligned) weak else emptySet(),
                wordTokens = parsedTokens.filter { it.word.isNotBlank() },
            )
        }
    }
}

/** Word-level confidence-gated fusion between Vosk Kaldi streaming ASR and Shenava NeMo CTC. */
internal object DualEngineFusion {
    private val spaces = Regex("\\s+")
    private const val EDGE_PUNCT = "،,.؛:!؟«»()[]\"'"
    private val defaultDomainKeys = setOf(
        "پروژه", "بخش", "سکشن", "ساعت", "دقیقه", "فردا", "امروز", "پسفردا",
        "دیروز", "امشب", "شنبه", "یکشنبه", "دوشنبه", "سهشنبه", "چهارشنبه",
        "پنجشنبه", "جمعه", "اولویت", "فوری", "مهم", "یادآوری", "یادآور", "گزارش",
        "قرارداد", "فاکتور", "جلسه", "یادداشت", "زیرکار", "توضیحات", "توضیح", "بایگانی",
        "آرشیو", "بودجه", "مشتری", "هزینه", "تکرار", "تمدید", "پیگیری", "هماهنگی",
        "بذار", "بگذار", "بنداز", "ببر", "عوض", "تغییر", "تیک", "انجام", "تکمیل",
        "حذف", "پاک", "برگردون", "بازیابی", "منتقل", "کپی", "اضافه", "ویرایش",
        "نشان", "نشون", "بگو", "واسه", "عقبافتاده", "میخوام", "بفرستم", "بگیرم",
        "بزنم", "بخرم", "بنویسم", "بپردازم", "بساز", "ببند", "چکلیست", "تگ",
        "برچسب", "معمولی", "پایین", "بالا", "بامداد", "بعدازظهر", "هفتگی", "ماهانه",
        "روزانه", "سالانه", "ورودی", "اینباکس", "کنسل", "لغو", "دیرتر", "زودتر",
        "هفته", "ماه", "سال", "روز", "ارسال", "پرداخت", "تماس", "خرید",
        "ببند", "تموم", "انجام", "کنسل", "برگردون", "تاریخش", "ساعتش", "موعدش",
        "اولویتش", "یادآورش", "قبض", "دکتر", "دارو", "باشگاه", "فروش", "بانک",
        "وام", "قسط", "چک", "تایمش", "کارام", "کاراش", "برنامه", "الارم", "آلارم",
        "اپلیکیشن", "دیتابیس", "سرور", "بازاریابی", "استخدام", "پرسنل", "پیشفاکتور",
        "بروزرسانی", "بهینهسازی", "باتری", "کیفیت", "مشتریان", "تحویل", "فروشگاه",
        "کیلو", "تومان", "تومن", "میلیون", "میلیارد", "درصد", "ایمیل", "پشتیبانی",
        "انتظار", "اقدامات", "تصمیمات", "جلسات", "فروردین", "اردیبهشت", "خرداد",
        "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "بهمن", "اسفند",
    )
    private val shortFunctionKeys = setOf("ما", "را", "در", "از", "به", "این", "آن", "با", "و", "تا", "که", "یا")
    private fun looksColloquialPersian(tokens: List<String>): Boolean = tokens.any { tok ->
        tok.startsWith("می\u200c") || tok.startsWith("نمی\u200c") ||
            (tok.endsWith("ش") && tok.length >= 4) ||
            tok.endsWith("ارو") || tok.endsWith("هارو") ||
            tok in setOf("بذار", "بنداز", "ببر", "برگردون", "واسه", "دیگه", "میخوام", "می‌خوام", "میشه", "می‌شه", "اگه", "میخواهم")
    }

    private fun cleanToken(tok: String, stripPunct: Boolean): String {
        val base = tok.replace('\u2581', ' ').replace('ي', 'ی').replace('ك', 'ک').trim()
        if (!stripPunct) return base
        return base.trim { it in EDGE_PUNCT || it.isWhitespace() }
    }

    private fun alignKey(tok: String): String =
        cleanToken(tok, stripPunct = true)
            .replace('ة', 'ه')
            .replace('ۀ', 'ه')
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace("\u200c", "")

    private fun phoneticStemSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val n = a.length
        val m = b.length
        if (kotlin.math.abs(n - m) > maxOf(n, m) / 2 + 1) return 0.0
        var prev = IntArray(m + 1) { it }
        for (i in 1..n) {
            val cur = IntArray(m + 1)
            cur[0] = i
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return 1.0 - prev[m].toDouble() / maxOf(n, m).toDouble()
    }

    fun normalizeTokens(text: String, stripPunct: Boolean = false): List<String> = text
        .replace('\u2581', ' ')
        .replace('ي', 'ی')
        .replace('ك', 'ک')
        .trim()
        .split(spaces)
        .map { if (stripPunct) it.trim { ch -> ch in EDGE_PUNCT || ch.isWhitespace() } else it }
        .filter { it.isNotBlank() }

    fun hasTokenMismatch(
        voskTokens: List<VoskToken>,
        voskText: String,
        shenavaText: String,
        stripShenavaPunct: Boolean = true,
    ): Boolean {
        val kTokens = normalizeTokens(shenavaText, stripPunct = stripShenavaPunct)
        if (kTokens.isEmpty()) return false
        val vTokens = if (voskTokens.isNotEmpty()) {
            voskTokens.map { cleanToken(it.word, stripPunct = false) }.filter { it.isNotBlank() }
        } else {
            normalizeTokens(voskText, stripPunct = false)
        }
        if (vTokens.isEmpty()) return false
        return vTokens.map(::alignKey) != kTokens.map(::alignKey)
    }

    fun merge(
        voskTokens: List<VoskToken>,
        voskText: String,
        shenavaText: String,
        threshold: Double = 0.92,
        voskAlternatives: List<String> = emptyList(),
        preferredWords: Set<String> = emptySet(),
        stripShenavaPunct: Boolean = true,
    ): String {
        val kTokens = normalizeTokens(shenavaText, stripPunct = stripShenavaPunct)
        val vTokens = if (voskTokens.isNotEmpty()) {
            voskTokens.map { cleanToken(it.word, stripPunct = false) }.filter { it.isNotBlank() }
        } else {
            normalizeTokens(voskText, stripPunct = false)
        }
        val vConfs = if (voskTokens.isNotEmpty()) {
            voskTokens.filter { cleanToken(it.word, stripPunct = false).isNotBlank() }.map { it.conf }
        } else {
            List(vTokens.size) { 0.80 }
        }
        if (vTokens.isEmpty()) return kTokens.joinToString(" ")
        if (kTokens.isEmpty()) return vTokens.joinToString(" ")

        val vKeys = vTokens.map(::alignKey)
        val kKeys = kTokens.map(::alignKey)
        val altTokenLists = voskAlternatives.map { alt ->
            normalizeTokens(alt, stripPunct = true).map(::alignKey).filter { it.isNotEmpty() }
        }.filter { it.isNotEmpty() }
        val preferredKeys = buildSet {
            addAll(defaultDomainKeys)
            for (word in preferredWords) {
                val k = alignKey(word)
                if (k.isNotEmpty()) add(k)
            }
        }

        // Exact-anchor LCS with phonetic-stem affinity tie-breaking so near-homophones
        // align into crisp 1-to-1 / multi-token segments without mis-anchoring unrelated words.
        val n = vTokens.size
        val m = kTokens.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                val exactBonus = if (vKeys[i] == kKeys[j] && vKeys[i].isNotEmpty()) 100 else 0
                val stemBonus = if (exactBonus == 0 && vKeys[i].length >= 3 && kKeys[j].length >= 3) {
                    val sim = phoneticStemSimilarity(vKeys[i], kKeys[j])
                    if (sim >= 0.60) (sim * 30).toInt() else 0
                } else 0
                val matchScore = if (exactBonus > 0) dp[i + 1][j + 1] + exactBonus
                else if (stemBonus > 0) dp[i + 1][j + 1] + stemBonus
                else -1
                dp[i][j] = maxOf(matchScore, dp[i + 1][j], dp[i][j + 1])
            }
        }

        val anchors = mutableListOf<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                vKeys[i] == kKeys[j] && vKeys[i].isNotEmpty() -> { anchors += i to j; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        anchors += n to m

        val out = mutableListOf<String>()
        var vi = 0
        var kj = 0
        for ((ai, aj) in anchors) {
            if (vi < ai || kj < aj) {
                when {
                    vi == ai -> {
                        // Shenava heard word(s) missed by Vosk.
                        out.addAll(kTokens.subList(kj, aj))
                    }
                    kj == aj -> {
                        // Extra word(s) in Vosk not present in Shenava: keep only high-confidence non-ghost words.
                        for (idx in vi until ai) {
                            if (vConfs[idx] >= threshold && !(vKeys[idx] == "ما" && vConfs[idx] < 0.97)) {
                                out.add(vTokens[idx])
                            }
                        }
                    }
                    else -> {
                        val vSeg = vTokens.subList(vi, ai)
                        val kSeg = kTokens.subList(kj, aj)
                        val vSegKeys = vKeys.subList(vi, ai)
                        val kSegKeys = kKeys.subList(kj, aj)
                        val vJoin = vSegKeys.joinToString("")
                        val kJoin = kSegKeys.joinToString("")
                        val minConf = (vi until ai).minOf { vConfs[it] }
                        val avgConf = (vi until ai).sumOf { vConfs[it] } / (ai - vi).toDouble()

                        if (vJoin.isNotEmpty() && vJoin == kJoin) {
                            // Same underlying word(s) split differently (e.g. «می خوام» vs «می‌خوام»)
                            val preferShenava = kSeg.size <= vSeg.size && kSeg.any { '\u200c' in it }
                            out.addAll(if (preferShenava) kSeg else vSeg)
                        } else {
                            val leftAnchor = if (vi > 0) vKeys[vi - 1] else null
                            val rightAnchor = if (ai < n) vKeys[ai] else null
                            var inNbest = false
                            if (kSegKeys.isNotEmpty() && altTokenLists.isNotEmpty()) {
                                val mLen = kSegKeys.size
                                for (altKeys in altTokenLists) {
                                    if (altKeys.size < mLen) continue
                                    for (pos in 0..(altKeys.size - mLen)) {
                                        if (altKeys.subList(pos, pos + mLen) == kSegKeys) {
                                            val leftOk = leftAnchor == null || (pos > 0 && altKeys[pos - 1] == leftAnchor)
                                            val rightOk = rightAnchor == null || (pos + mLen < altKeys.size && altKeys[pos + mLen] == rightAnchor)
                                            if (leftOk || rightOk) {
                                                inNbest = true
                                                break
                                            }
                                        }
                                    }
                                    if (inNbest) break
                                }
                            }
                            val kDomain = kSegKeys.any { it in preferredKeys }
                            val vDomain = vSegKeys.any { it in preferredKeys }
                            val vMostlyFunction = vSegKeys.all { it in shortFunctionKeys || it.length <= 2 }
                            val kHasContent = kSegKeys.any { it.length >= 3 && it !in shortFunctionKeys }
                            val kColloquial = looksColloquialPersian(kSeg)
                            val vSplitArtifacts = vSeg.size > kSeg.size && vSegKeys.count { it.length <= 2 } >= 2
                            val useShenava = when {
                                kDomain && !vDomain && avgConf < 0.99 -> true
                                vDomain && !kDomain && minConf >= 0.72 -> false
                                inNbest && minConf < 0.985 -> true
                                vMostlyFunction && kHasContent && avgConf < 0.97 -> true
                                vSplitArtifacts && avgConf < 0.97 -> true
                                kColloquial && !vDomain && minConf < 0.965 -> true
                                else -> minConf < threshold
                            }
                            out.addAll(if (useShenava) kSeg else vSeg)
                        }
                    }
                }
            }
            if (ai < n && aj < m) {
                val chosen = if ('\u200c' in kTokens[aj] && '\u200c' !in vTokens[ai]) kTokens[aj] else vTokens[ai]
                out.add(chosen)
                vi = ai + 1
                kj = aj + 1
            } else {
                vi = ai
                kj = aj
            }
        }
        return out.joinToString(" ")
    }
}

/** Dual-engine offline decoder: streams through Vosk for instant partials and verifies
 * completed utterances with Shenava NeMo CTC + acoustic replay in memory. */
internal class PersianDecoder(
    private val engine: Recognizer,
    private val model: Model,
    private val shenavaProvider: () -> OfflineRecognizer? = { null },
    private val warmShenava: () -> Unit = {},
    private val awaitShenava: () -> OfflineRecognizer? = { shenavaProvider() },
    private val notes: Boolean = false,
    private val enhanced: Boolean = false,
    private val preferredWords: Set<String> = emptySet(),
    private val isStopping: () -> Boolean = { false },
) {
    companion object {
        private val LEAD_SILENCE = ShortArray(3200)
        private val TRAIL_SILENCE = ShortArray(9600)
    }
    init {
        // Short commands often start in the very first audio frame. Supply
        // quiet context at the edge, not between actual words of a sentence.
        engine.acceptWaveForm(LEAD_SILENCE, 3200)
    }
    private val buffer = ShortArray(16000*45)
    private var length = 0
    private var overflow = false
    private var warmed = false
    fun feed(samples: ShortArray): Transcript? {
        if (samples.size > buffer.size-length) overflow = true
        if (!overflow) {
            samples.copyInto(buffer,length)
            length += samples.size
        }
        if (!warmed && hasVoiceEnergy(samples, samples.size, 320)) {
            warmed = true
            warmShenava()
        }
        val ready = engine.acceptWaveForm(samples, samples.size)
        if (!warmed) {
            if (ready) {
                val res = resolve(engine.result)
                if (res.words.isNotBlank()) { warmed = true; warmShenava() }
                return res
            }
            if (partial().isNotBlank()) {
                warmed = true
                warmShenava()
            }
            return null
        }
        return if (ready) resolve(engine.result) else null
    }
    fun partial(): String = JSONObject(engine.partialResult).optString("partial")
    fun finish(): Transcript {
        if (length > 0) engine.acceptWaveForm(TRAIL_SILENCE, 9600)
        return resolve(engine.finalResult)
    }

    private fun decodeShenava(rec: OfflineRecognizer, samples: ShortArray, count: Int): String {
        if (count < 4800) return ""
        var sum = 0.0
        for (i in 0 until count) sum += samples[i]
        val dc = (sum / count).toFloat()
        var peak = 0f
        for (i in 0 until count) {
            val v = kotlin.math.abs(samples[i] - dc)
            if (v > peak) peak = v
        }
        val gain = if (peak > 160f && peak < 0.72f * 32768f) minOf((0.72f * 32768f) / peak, 3.0f) else 1f
        val padded = FloatArray(count + 8000)
        for (i in 0 until count) {
            padded[3200 + i] = (((samples[i] - dc) * gain) / 32768f).coerceIn(-1f, 1f)
        }
        return try {
            val stream = rec.createStream()
            try {
                stream.acceptWaveform(padded, 16000)
                rec.decode(stream)
                rec.getResult(stream).text.trim().replace('ي', 'ی').replace('ك', 'ک')
            } finally {
                stream.release()
            }
        } catch (_: Throwable) {
            ""
        }
    }

    private fun hasVoiceEnergy(samples: ShortArray, count: Int, threshold: Int = 350): Boolean {
        var peak = 0
        for (i in 0 until count) {
            val v = kotlin.math.abs(samples[i].toInt())
            if (v > peak) peak = v
            if (peak >= threshold) return true
        }
        return false
    }

    private fun voskAlternatives(): List<String> {
        if (overflow || length < 3200 || length > 15 * 16000) return emptyList()
        return runCatching {
            Recognizer(model, 16000f).use { second ->
                second.setMaxAlternatives(5)
                if (notes) second.acceptWaveForm(LEAD_SILENCE, 3200)
                second.acceptWaveForm(buffer, length)
                if (notes) second.acceptWaveForm(TRAIL_SILENCE, 9600)
                val list = JSONObject(second.finalResult).optJSONArray("alternatives") ?: return emptyList()
                (0 until list.length()).map { i ->
                    list.getJSONObject(i).optString("text").trim().replace('ي', 'ی').replace('ك', 'ک')
                }.filter { it.isNotBlank() }.distinctBy(Persian::key)
            }
        }.getOrDefault(emptyList())
    }

    private fun resolve(json: String): Transcript {
        var primary = Transcript.parse(json)
        try {
            val stopping = isStopping()
            val hasSpeech = !overflow && length >= 4800 && (primary.words.isNotBlank() || hasVoiceEnergy(buffer, length))
            var shenava = shenavaProvider()
            if (shenava == null && hasSpeech && !stopping) {
                warmed = true
                warmShenava()
                shenava = awaitShenava()
            }
            var cachedAlts: List<String>? = null
            // Keep live Note decoding responsive: run neural pass on segments up to 28s, and skip heavy N-best re-decode unless short & uncertain.
            val allowShenava = shenava != null && hasSpeech && (!notes || length <= 16000 * 28)
            if (allowShenava) {
                val shenavaText = decodeShenava(shenava!!, buffer, length)
                if (shenavaText.isNotBlank()) {
                    val voskText = primary.words
                    val minTokenConf = primary.wordTokens.minOfOrNull { it.conf } ?: 0.0
                    val mismatch = DualEngineFusion.hasTokenMismatch(
                        voskTokens = primary.wordTokens,
                        voskText = voskText,
                        shenavaText = shenavaText,
                        stripShenavaPunct = !notes,
                    )
                    if (!stopping && mismatch && (!notes || length <= 16000 * 8) && (primary.uncertain || minTokenConf < 0.96)) {
                        cachedAlts = voskAlternatives()
                    }
                    val fused = DualEngineFusion.merge(
                        voskTokens = primary.wordTokens,
                        voskText = voskText,
                        shenavaText = shenavaText,
                        threshold = if (notes) 0.93 else 0.94,
                        voskAlternatives = cachedAlts.orEmpty(),
                        preferredWords = preferredWords,
                        stripShenavaPunct = !notes,
                    )
                    if (fused.isNotBlank()) {
                        val alts = (listOfNotNull(voskText.takeIf { it.isNotBlank() }, shenavaText) + primary.alternatives)
                            .filter { Persian.key(it) != Persian.key(fused) }
                            .distinctBy(Persian::key)
                        val changed = Persian.key(fused) != Persian.key(voskText)
                        val agreement = Persian.key(voskText) == Persian.key(shenavaText)
                        primary = primary.copy(
                            words = fused,
                            uncertain = if (agreement) false else primary.uncertain,
                            alternatives = alts,
                            weak = if (changed) emptySet() else primary.weak,
                        )
                    }
                }
            }

            val hasDestinationMarker = !notes && ("پروژه" in primary.words || "بخش" in primary.words || "سکشن" in primary.words)
            val allowNoisePass = !stopping && !overflow &&
                (if (notes) length in 12000..(16000 * 10) && primary.uncertain else length >= 12000 && (primary.uncertain || hasDestinationMarker))
            if (allowNoisePass && NoteAudio.noisy(buffer,length)) {
                // A different acoustic view, never an instruction or a generated sentence.
                val filtered = NoteAudio.filter(buffer,length)
                try {
                    val cleanedVosk = Recognizer(model,16000f).use { decoder ->
                        decoder.setWords(true)
                        decoder.acceptWaveForm(LEAD_SILENCE, 3200)
                        decoder.acceptWaveForm(filtered,length)
                        decoder.acceptWaveForm(TRAIL_SILENCE, 9600)
                        Transcript.parse(decoder.finalResult)
                    }
                    val cleanedShenava = if (shenava != null) decodeShenava(shenava, filtered, length) else ""
                    val cleaned = if (cleanedShenava.isNotBlank()) {
                        val cleanedFused = DualEngineFusion.merge(
                            voskTokens = cleanedVosk.wordTokens,
                            voskText = cleanedVosk.words,
                            shenavaText = cleanedShenava,
                            preferredWords = preferredWords,
                            stripShenavaPunct = !notes,
                        )
                        if (cleanedFused.isNotBlank()) cleanedVosk.copy(words = cleanedFused) else cleanedVosk
                    } else cleanedVosk
                    if (notes) primary = NoteAudio.choose(primary,cleaned)
                    else if (cleaned.words.isNotBlank() && Persian.key(cleaned.words) != Persian.key(primary.words)) {
                        primary = primary.copy(alternatives = (primary.alternatives + cleaned.words).distinctBy(Persian::key))
                    }
                } finally { filtered.fill(0) }
            }
            if (stopping || overflow || length < 3200 || primary.words.isEmpty() ||
                (!primary.uncertain && (notes || (!primary.confusableClock() && !hasDestinationMarker))) ||
                (notes && length > 16000 * 8)) return primary
            val rawAlts = cachedAlts ?: voskAlternatives()
            val other = (primary.alternatives + rawAlts.filter { Persian.key(it) != Persian.key(primary.words) })
                .distinctBy(Persian::key)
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
