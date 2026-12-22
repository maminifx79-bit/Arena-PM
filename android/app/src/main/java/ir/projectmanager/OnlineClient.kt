package ir.projectmanager

import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class OnlineHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray? = null,
    val contentType: String? = null,
    val connectTimeoutMs: Int = 15000,
    val readTimeoutMs: Int = 40000,
)

data class OnlineHttpResponse(
    val code: Int,
    val body: String,
)

fun interface OnlineTransport {
    fun execute(request: OnlineHttpRequest): OnlineHttpResponse
}

class OnlineException(val code: Int, message: String) : RuntimeException(message)

data class ConnectionTestResult(
    val ok: Boolean,
    val detail: String,
)

data class OnlineTaskRequest(
    val now: ZonedDateTime,
    val zone: ZoneId,
    val transcript: String,
    val offlineTranscript: String,
    val offlineAlternatives: List<String>,
    val projects: List<Project>,
    val aliases: List<Alias>,
    val sections: List<Section>,
    val openTasks: List<Task>,
    val schedulePrefs: Map<String, String>,
    val currentProjectId: String? = null,
    val currentSectionId: String? = null,
    val defaultDate: LocalDate? = null,
    val subtasksByTask: Map<String, List<Subtask>> = emptyMap(),
    val cloudAlternatives: List<String> = emptyList(),
    val adaptiveKeywords: Map<String, List<String>> = emptyMap(),
    val adaptiveWords: String = "",
)

data class OnlineTaskRawResult(
    val transcript: String,
    val requestJson: JSONObject,
    val responseJson: JSONObject,
    val usedAudioStt: Boolean,
)

data class OnlineNoteRequest(
    val now: ZonedDateTime,
    val zone: ZoneId,
    val mode: String,
    val transcript: String,
    val offlineTranscript: String,
    val title: String,
    val notebook: String,
    val precedingContext: String,
    val dictionary: Map<String, String>,
    val projects: List<Project>,
    val sections: List<Section>,
    val prefs: Map<String, String>,
    val aliases: List<Alias> = emptyList(),
)

object HttpsUrlTransport : OnlineTransport {
    override fun execute(request: OnlineHttpRequest): OnlineHttpResponse {
        require(CloudVault.isValidHttpsUrl(request.url)) { "HTTPS required" }
        val conn = (URL(request.url).openConnection() as HttpURLConnection).apply {
            requestMethod = request.method
            connectTimeout = request.connectTimeoutMs
            readTimeout = request.readTimeoutMs
            useCaches = false
            request.headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (request.contentType != null) setRequestProperty("Content-Type", request.contentType)
            if (request.body != null) {
                doOutput = true
                setFixedLengthStreamingMode(request.body.size)
            }
        }
        return try {
            if (request.body != null) conn.outputStream.use { it.write(request.body) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            OnlineHttpResponse(status, text)
        } finally {
            conn.disconnect()
        }
    }
}

class OnlineClient(private val transport: OnlineTransport = HttpsUrlTransport) {
    suspend fun testConnection(config: OnlineConfig): ConnectionTestResult = withContext(Dispatchers.IO) {
        if (!config.isValid()) return@withContext ConnectionTestResult(false, tr("Enter a valid HTTPS URL, key and model.", "نشانی HTTPS، کلید و مدل معتبر وارد کنید."))
        runCatching {
            val base = config.cleanBaseUrl
            val auth = mapOf("Authorization" to "Bearer ${config.secret.trim()}")
            if (config.mode == OnlineMode.BACKEND) {
                val health = transport.execute(OnlineHttpRequest("GET", "$base/v1/health", connectTimeoutMs = 10000, readTimeoutMs = 15000))
                if (health.code !in 200..299) throw OnlineException(health.code, tr("Health check failed (${health.code}).", "بررسی سلامت سرور ناموفق بود (${health.code})."))
                val providers = transport.execute(OnlineHttpRequest("GET", "$base/v1/providers", headers = auth, connectTimeoutMs = 10000, readTimeoutMs = 15000))
                if (providers.code !in 200..299) throw OnlineException(providers.code, tr("Token rejected (${providers.code}).", "توکن پذیرفته نشد (${providers.code})."))
                ConnectionTestResult(true, tr("Connected to Project Manager server.", "اتصال به سرور Project Manager برقرار شد."))
            } else {
                val models = transport.execute(OnlineHttpRequest("GET", "$base/models", headers = auth, connectTimeoutMs = 10000, readTimeoutMs = 15000))
                if (models.code in 200..299) {
                    ConnectionTestResult(true, tr("API connection verified.", "اتصال به سرویس هوش مصنوعی تأیید شد."))
                } else if (models.code == 404 || models.code == 405) {
                    val ping = JSONObject()
                        .put("model", config.llmModel.trim())
                        .put("max_tokens", 8)
                        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
                    val resp = transport.execute(
                        OnlineHttpRequest(
                            "POST", "$base/chat/completions",
                            headers = auth,
                            body = ping.toString().toByteArray(Charsets.UTF_8),
                            contentType = "application/json; charset=utf-8",
                            connectTimeoutMs = 10000, readTimeoutMs = 20000
                        )
                    )
                    if (resp.code in 200..299) ConnectionTestResult(true, tr("Chat API connection verified.", "اتصال به مدل گفتگو تأیید شد."))
                    else throw OnlineException(resp.code, tr("Connection rejected (${resp.code}).", "درخواست پذیرفته نشد (${resp.code})."))
                } else {
                    throw OnlineException(models.code, tr("Connection rejected (${models.code}).", "درخواست پذیرفته نشد (${models.code})."))
                }
            }
        }.getOrElse { e ->
            ConnectionTestResult(false, e.message ?: tr("Connection failed.", "اتصال برقرار نشد."))
        }
    }

    suspend fun analyzeTasks(
        config: OnlineConfig,
        req: OnlineTaskRequest,
        wav: ByteArray?,
        wavChunks: List<ByteArray> = listOfNotNull(wav),
    ): OnlineTaskRawResult = withContext(Dispatchers.IO) {
        val base = config.cleanBaseUrl
        val auth = mapOf("Authorization" to "Bearer ${config.secret.trim()}")
        val requestJson = buildTaskContextJson(req)
        val verifyReq = JSONObject(requestJson.toString()).also { appendExtendedTaskContext(it, req) }
        if (config.mode == OnlineMode.BACKEND) {
            val rid = UUID.randomUUID().toString()
            val activeChunks = if (config.sendAudio) wavChunks.filter { it.size > 44 } else emptyList()
            val responseJson = if (activeChunks.size == 1) {
                val contextOnly = JSONObject(requestJson.toString()).apply { remove("transcript") }
                val body = multipartBody(
                    boundary = "pm-${UUID.randomUUID()}",
                    parts = listOf(
                        MultipartPart.Text("request_id", rid),
                        MultipartPart.Text("context", contextOnly.toString()),
                        MultipartPart.Text("offline_transcript", req.offlineTranscript),
                        MultipartPart.File("audio", "voice.wav", "audio/wav", activeChunks.first()),
                    )
                )
                val resp = transport.execute(
                    OnlineHttpRequest(
                        "POST", "$base/v1/voice/process",
                        headers = auth,
                        body = body.bytes,
                        contentType = "multipart/form-data; boundary=${body.boundary}",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = 120000,
                    )
                )
                ensureOk(resp)
                val outer = JSONObject(stripFences(resp.body))
                val cloudText = outer.optString("transcript").trim().ifBlank { req.transcript }
                val inner = outer.getJSONObject("result")
                verifyReq.put("transcript", cloudText)
                requestJson.put("transcript", cloudText)
                VoiceContract.verify(inner, verifyReq)
                return@withContext OnlineTaskRawResult(cloudText, requestJson, inner, usedAudioStt = true)
            } else if (activeChunks.size > 1) {
                val cloudText = transcribeChunksBackend(base, auth, rid, activeChunks).ifBlank { req.transcript }
                requestJson.put("transcript", cloudText)
                verifyReq.put("transcript", cloudText)
                val extractReq = JSONObject(verifyReq.toString()).apply {
                    if (req.offlineTranscript.isNotBlank()) put("offline_transcript", req.offlineTranscript)
                    if (req.offlineAlternatives.isNotEmpty()) put("offline_alternatives", JSONArray(req.offlineAlternatives.take(10)))
                    if (req.cloudAlternatives.isNotEmpty()) put("speech_alternatives", JSONArray(req.cloudAlternatives.take(6)))
                    put("today_solar", SolarDate.from(req.now.toLocalDate()).numeric())
                    put("today_weekday", RelativeDates.days[req.now.dayOfWeek.value - 1])
                    put("sections_by_project", buildSectionsJson(req.sections))
                }
                val resp = transport.execute(
                    OnlineHttpRequest(
                        "POST", "$base/v1/tasks/extract",
                        headers = auth,
                        body = extractReq.toString().toByteArray(Charsets.UTF_8),
                        contentType = "application/json; charset=utf-8",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = 90000,
                    )
                )
                ensureOk(resp)
                val inner = JSONObject(stripFences(resp.body))
                VoiceContract.verify(inner, verifyReq)
                return@withContext OnlineTaskRawResult(cloudText, requestJson, inner, usedAudioStt = true)
            } else {
                val extractReq = JSONObject(verifyReq.toString()).apply {
                    if (req.offlineTranscript.isNotBlank()) put("offline_transcript", req.offlineTranscript)
                    if (req.offlineAlternatives.isNotEmpty()) put("offline_alternatives", JSONArray(req.offlineAlternatives.take(10)))
                    if (req.cloudAlternatives.isNotEmpty()) put("speech_alternatives", JSONArray(req.cloudAlternatives.take(6)))
                    put("today_solar", SolarDate.from(req.now.toLocalDate()).numeric())
                    put("today_weekday", RelativeDates.days[req.now.dayOfWeek.value - 1])
                    put("sections_by_project", buildSectionsJson(req.sections))
                }
                val resp = transport.execute(
                    OnlineHttpRequest(
                        "POST", "$base/v1/tasks/extract",
                        headers = auth,
                        body = extractReq.toString().toByteArray(Charsets.UTF_8),
                        contentType = "application/json; charset=utf-8",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = 90000,
                    )
                )
                ensureOk(resp)
                JSONObject(stripFences(resp.body))
            }
            VoiceContract.verify(responseJson, verifyReq)
            return@withContext OnlineTaskRawResult(req.transcript, requestJson, responseJson, usedAudioStt = false)
        }

        // Direct OpenAI-compatible mode
        var effectiveTranscript = req.transcript
        var usedStt = false
        val rawWavChunks = if (config.sendAudio) wavChunks.filter { it.size > 44 } else emptyList()
        val activeChunks = if (config.sttModel.isNotBlank()) rawWavChunks else emptyList()
        if (activeChunks.isNotEmpty()) {
            val hint = buildSpeechHint(req.projects, req.aliases, req.sections, req.openTasks)
            val stt = transcribeChunksOpenAi(base, auth, config.sttModel.trim(), activeChunks, hint)
            if (stt.isNotBlank()) {
                effectiveTranscript = stt
                usedStt = true
            }
        }
        val multimodalAudioChunks = if (!usedStt && supportsDirectMultimodalAudio(base, config)) {
            selectMultimodalChunks(rawWavChunks)
        } else emptyList()
        requestJson.put("transcript", effectiveTranscript)
        val userPayload = JSONObject(requestJson.toString()).apply {
            put("offline_transcript", req.offlineTranscript)
            if (req.offlineAlternatives.isNotEmpty()) put("offline_alternatives", JSONArray(req.offlineAlternatives))
            if (req.cloudAlternatives.isNotEmpty()) put("speech_alternatives", JSONArray(req.cloudAlternatives.take(6)))
            put("today_solar", SolarDate.from(req.now.toLocalDate()).numeric())
            put("today_weekday", RelativeDates.days[req.now.dayOfWeek.value - 1])
            put("sections_by_project", buildSectionsJson(req.sections))
            if (multimodalAudioChunks.isNotEmpty()) put("has_audio_attachment", true)
            val completedArr = JSONArray()
            for (t in req.openTasks.filter { it.is_completed && it.deleted_at == null }.take(40)) {
                completedArr.put(JSONObject().put("id", t.id).put("title", t.title).put("project_id", t.project_id ?: JSONObject.NULL))
            }
            if (completedArr.length() > 0) put("completed_tasks_for_commands", completedArr)
            val trashedArr = JSONArray()
            for (t in req.openTasks.filter { it.deleted_at != null }.take(40)) {
                trashedArr.put(JSONObject().put("id", t.id).put("title", t.title).put("project_id", t.project_id ?: JSONObject.NULL))
            }
            if (trashedArr.length() > 0) put("trashed_tasks_for_commands", trashedArr)
            val archivedArr = JSONArray()
            for (p in req.projects.filter { it.is_archived && it.deleted_at == null }.take(40)) {
                archivedArr.put(JSONObject().put("id", p.id).put("name", p.name))
            }
            if (archivedArr.length() > 0) put("archived_projects", archivedArr)
            val sectionsArr = JSONArray()
            for (s in req.sections.take(120)) {
                sectionsArr.put(JSONObject().put("id", s.id).put("project_id", s.project_id).put("name", s.name).put("archived", s.archived))
            }
            if (sectionsArr.length() > 0) put("sections", sectionsArr)
            val vocabHints = buildVocabularyHintsJson(req.adaptiveWords, emptyMap())
            if (vocabHints.length() > 0) put("vocabulary_hints", vocabHints)
        }
        var lastFailure: Throwable? = null
        var parsed: JSONObject? = null
        var usedDirectAudio = false
        for (attempt in 0..1) {
            val sysPrompt = if (attempt == 0) TASK_SYSTEM_PROMPT else {
                TASK_SYSTEM_PROMPT + "\nخطای ساختاری پاسخ قبلی (${lastFailure?.message.orEmpty().take(180)}): فقط JSON معتبر دقیق مطابق schema_version=\"2.0\" و شناسه‌های ورودی برگردان و برای هر کار client_temp_id، title، confidence و source_span بگذار."
            }
            val audioForAttempt = if (attempt == 0) multimodalAudioChunks else emptyList()
            val (content, attemptAudio) = chatJsonWithAudio(
                base, auth, config.llmModel.trim(), sysPrompt, userPayload.toString(), audioForAttempt
            )
            if (attemptAudio) {
                usedStt = true
                usedDirectAudio = true
            }
            val candidateResult = runCatching {
                val obj = JSONObject(extractJsonObject(stripFences(content)))
                normalizeTaskResponseJson(obj)
                val audioTranscript = obj.optString("transcript").trim()
                    .replace('ي', 'ی').replace('ك', 'ک')
                if (attemptAudio && audioTranscript.isNotBlank()) {
                    effectiveTranscript = audioTranscript
                    requestJson.put("transcript", effectiveTranscript)
                    userPayload.put("transcript", effectiveTranscript)
                }
                verifyReq.put("transcript", effectiveTranscript)
                VoiceContract.verify(obj, verifyReq)
                obj
            }
            if (candidateResult.isSuccess) {
                parsed = candidateResult.getOrThrow()
                break
            }
            lastFailure = candidateResult.exceptionOrNull()
        }
        val finalParsed = parsed ?: throw (lastFailure ?: IllegalStateException("Invalid online task JSON"))
        if (usedDirectAudio) usedStt = true
        OnlineTaskRawResult(effectiveTranscript, requestJson, finalParsed, usedAudioStt = usedStt)
    }

    suspend fun enhanceNote(
        config: OnlineConfig,
        req: OnlineNoteRequest,
        wav: ByteArray?,
        wavChunks: List<ByteArray> = listOfNotNull(wav),
        cloudAlternatives: List<String> = emptyList(),
    ): OnlineNoteOutcome = withContext(Dispatchers.IO) {
        val base = config.cleanBaseUrl
        val auth = mapOf("Authorization" to "Bearer ${config.secret.trim()}")
        if (config.mode == OnlineMode.BACKEND) {
            val rid = UUID.randomUUID().toString()
            val activeChunks = if (config.sendAudio) wavChunks.filter { it.size > 44 } else emptyList()
            val payload = if (activeChunks.size == 1) {
                val ctx = buildNoteContextJson(req)
                val body = multipartBody(
                    boundary = "pm-${UUID.randomUUID()}",
                    parts = listOf(
                        MultipartPart.Text("request_id", rid),
                        MultipartPart.Text("context", ctx.toString()),
                        MultipartPart.Text("offline_transcript", req.offlineTranscript),
                        MultipartPart.File("audio", "note.wav", "audio/wav", activeChunks.first()),
                    )
                )
                val resp = transport.execute(
                    OnlineHttpRequest(
                        "POST", "$base/v1/notes/process",
                        headers = auth,
                        body = body.bytes,
                        contentType = "multipart/form-data; boundary=${body.boundary}",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = 120000,
                    )
                )
                ensureOk(resp)
                val outer = JSONObject(stripFences(resp.body))
                val inner = outer.getJSONObject("result")
                return@withContext HybridNoteMerger.parse(inner, req, usedAudioStt = true)
            } else if (activeChunks.size > 1) {
                val cloudText = transcribeChunksBackend(base, auth, rid, activeChunks).ifBlank { req.transcript }
                val body = buildNoteContextJson(req).apply {
                    put("transcript", cloudText)
                    if (req.offlineTranscript.isNotBlank()) put("offline_transcript", req.offlineTranscript)
                }
                val resp = transport.execute(
                    OnlineHttpRequest(
                        "POST", "$base/v1/notes/enhance",
                        headers = auth,
                        body = body.toString().toByteArray(Charsets.UTF_8),
                        contentType = "application/json; charset=utf-8",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = 90000,
                    )
                )
                ensureOk(resp)
                val inner = JSONObject(stripFences(resp.body))
                return@withContext HybridNoteMerger.parse(inner, req, usedAudioStt = true)
            } else {
                val body = buildNoteContextJson(req).apply {
                    put("transcript", req.transcript)
                    if (req.offlineTranscript.isNotBlank()) put("offline_transcript", req.offlineTranscript)
                }
                val resp = transport.execute(
                    OnlineHttpRequest(
                        "POST", "$base/v1/notes/enhance",
                        headers = auth,
                        body = body.toString().toByteArray(Charsets.UTF_8),
                        contentType = "application/json; charset=utf-8",
                        connectTimeoutMs = 15000,
                        readTimeoutMs = 90000,
                    )
                )
                ensureOk(resp)
                JSONObject(stripFences(resp.body))
            }
            return@withContext HybridNoteMerger.parse(payload, req, usedAudioStt = false)
        }

        // Direct OpenAI-compatible mode
        var effectiveTranscript = req.transcript
        var usedStt = false
        val rawWavChunks = if (config.sendAudio) wavChunks.filter { it.size > 44 } else emptyList()
        val activeChunks = if (config.sttModel.isNotBlank()) rawWavChunks else emptyList()
        if (activeChunks.isNotEmpty()) {
            val hint = (listOf(req.title, req.notebook) + req.dictionary.values + req.projects.map { it.name } + req.sections.map { it.name })
                .filter { it.isNotBlank() }.distinct().joinToString("، ").take(450)
            val stt = transcribeChunksOpenAi(base, auth, config.sttModel.trim(), activeChunks, hint)
            if (stt.isNotBlank()) {
                effectiveTranscript = stt
                usedStt = true
            }
        }
        val multimodalAudioChunks = if (!usedStt && supportsDirectMultimodalAudio(base, config)) {
            selectMultimodalChunks(rawWavChunks)
        } else emptyList()
        val payload = buildNoteContextJson(req).apply {
            put("transcript", effectiveTranscript)
            if (req.offlineTranscript.isNotBlank()) put("offline_transcript", req.offlineTranscript)
            if (cloudAlternatives.isNotEmpty()) put("speech_alternatives", JSONArray(cloudAlternatives.take(5)))
            if (multimodalAudioChunks.isNotEmpty()) put("has_audio_attachment", true)
        }
        var lastFailure: Throwable? = null
        var parsed: JSONObject? = null
        var usedDirectAudio = false
        for (attempt in 0..1) {
            val sysPrompt = if (attempt == 0) NOTE_SYSTEM_PROMPT else {
                NOTE_SYSTEM_PROMPT + "\nخطای ساختاری پاسخ قبلی (${lastFailure?.message.orEmpty().take(160)}): فقط JSON معتبر دقیق مطابق schema_version=\"1.0\" برگردان."
            }
            val audioForAttempt = if (attempt == 0) multimodalAudioChunks else emptyList()
            val (content, attemptAudio) = chatJsonWithAudio(
                base, auth, config.llmModel.trim(), sysPrompt, payload.toString(), audioForAttempt
            )
            if (attemptAudio) {
                usedStt = true
                usedDirectAudio = true
            }
            val candidate = runCatching {
                val obj = JSONObject(extractJsonObject(stripFences(content)))
                if (!obj.has("schema_version") && (obj.has("formatted_body") || obj.has("corrected_transcript"))) {
                    obj.put("schema_version", "1.0")
                }
                obj
            }
            if (candidate.isSuccess) {
                parsed = candidate.getOrThrow()
                break
            }
            lastFailure = candidate.exceptionOrNull()
        }
        val finalParsed = parsed ?: throw (lastFailure ?: IllegalStateException("Invalid online note JSON"))
        if (usedDirectAudio) usedStt = true
        HybridNoteMerger.parse(finalParsed, req, usedAudioStt = usedStt)
    }

    internal suspend fun analyzeTasksAuto(
        config: OnlineConfig?,
        req: OnlineTaskRequest,
        wav: ByteArray?,
        cloudAlternatives: List<String> = emptyList(),
        adaptiveWords: String = "",
        adaptiveProjects: Map<String, List<String>> = emptyMap(),
        currentProject: String? = null,
        defaultDay: LocalDate? = null,
        initialSection: String? = null,
        compact: Boolean = true,
        usedCloudMic: Boolean = false,
        adaptivePatterns: String = "",
        wavChunks: List<ByteArray> = listOfNotNull(wav),
    ): HybridTaskOutcome = withContext(Dispatchers.IO) {
        val today = req.now.toLocalDate()
        if (config != null && config.isValid()) {
            val groundedReq = if (req.adaptiveKeywords.isEmpty() && adaptiveProjects.isNotEmpty() || req.adaptiveWords.isBlank() && adaptiveWords.isNotBlank()) {
                req.copy(
                    adaptiveKeywords = req.adaptiveKeywords.ifEmpty { adaptiveProjects },
                    adaptiveWords = req.adaptiveWords.ifBlank { adaptiveWords },
                )
            } else req
            val raw = analyzeTasks(config, groundedReq, wav, wavChunks)
            val merged = HybridTaskMerger.merge(
                raw = raw,
                projects = req.projects,
                aliases = req.aliases,
                sections = req.sections,
                tasks = req.openTasks,
                today = today,
                zone = req.zone,
                currentProject = currentProject,
                defaultDay = defaultDay,
                initialSection = initialSection,
                compact = compact,
                schedulePrefs = req.schedulePrefs,
                adaptiveProjects = adaptiveProjects,
            )
            // If backend schema returned unsupported/needs_clarification for a project/section/trash/extended command,
            // handle it cleanly on the cloud-corrected transcript.
            if (merged.command == null && merged.suggestions.isEmpty() && config.mode == OnlineMode.BACKEND) {
                val localCmd = LocalCommand.parse(SpeechText.normalizeColloquial(merged.transcript), today, req.schedulePrefs)
                    ?.resolveDestination(req.projects, req.aliases, req.sections)
                if (localCmd != null) {
                    return@withContext HybridTaskOutcome(
                        transcript = merged.transcript,
                        command = localCmd,
                        commandTargets = if (localCmd.isProjectCommand || localCmd.isSectionCommand) emptyList() else localCmd.matches(req.openTasks, today),
                        projectTargets = if (localCmd.isProjectCommand) localCmd.matchesProjects(req.projects, req.aliases) else emptyList(),
                        sectionTargets = if (localCmd.isSectionCommand) localCmd.matchesSections(req.sections, req.projects, req.aliases) else emptyList(),
                        usedAudioStt = merged.usedAudioStt,
                    )
                }
            }
            return@withContext merged
        }
        val knownTerms = buildSet {
            req.projects.filter { it.deleted_at == null }.forEach {
                add(Persian.key(it.name))
                it.name.split(' ').filter { w -> w.length >= 2 }.forEach { w -> add(Persian.key(w)) }
            }
            req.aliases.forEach {
                add(Persian.key(it.alias))
                it.alias.split(' ').filter { w -> w.length >= 2 }.forEach { w -> add(Persian.key(w)) }
            }
            req.sections.filterNot { it.archived }.forEach {
                add(Persian.key(it.name))
                it.name.split(' ').filter { w -> w.length >= 2 }.forEach { w -> add(Persian.key(w)) }
            }
            req.openTasks.filter { it.deleted_at == null }.take(120).forEach { t ->
                t.title.split(' ').filter { w -> w.length >= 3 }.forEach { w -> add(Persian.key(w)) }
            }
        }
        val lexicallyResolved = resolveAlternatives(
            transcript = req.transcript,
            offlineAlternatives = req.offlineAlternatives,
            cloudAlternatives = cloudAlternatives,
            knownTerms = knownTerms,
            adaptiveWords = adaptiveWords,
        )
        val patternResolved = AdaptiveMemory.applyPatterns(lexicallyResolved, adaptivePatterns)
        val entityResolved = resolveWorkspaceEntities(patternResolved, req.projects, req.aliases, req.sections)
        val resolved = SpeechText.normalizeColloquial(entityResolved)
        val action = LocalCommand.parse(resolved, today, req.schedulePrefs)
            ?.resolveDestination(req.projects, req.aliases, req.sections)
        val vocab = ProjectVocabulary.build(req.projects, req.aliases, req.openTasks, adaptiveKeywords = adaptiveProjects)
        if (action != null) {
            val targets = if (action.isProjectCommand || action.isSectionCommand) emptyList() else action.matches(req.openTasks, today)
            val destOnlyUnmatched = action.intent == "update_task" &&
                targets.isEmpty() &&
                action.destinationProject != null &&
                !resolved.startsWith("کار ") &&
                !resolved.startsWith("تسک ")
            if (!destOnlyUnmatched) {
                return@withContext HybridTaskOutcome(
                    transcript = resolved,
                    command = action,
                    commandTargets = targets,
                    projectTargets = if (action.isProjectCommand) action.matchesProjects(req.projects, req.aliases) else emptyList(),
                    sectionTargets = if (action.isSectionCommand) action.matchesSections(req.sections, req.projects, req.aliases) else emptyList(),
                    usedAudioStt = usedCloudMic || cloudAlternatives.isNotEmpty(),
                )
            }
        }
        val parsed = QuickParser.parse(
            resolved, today, vocab, currentProject, defaultDay, req.sections, initialSection, compact,
            voice = true, now = req.now.toLocalTime(), schedulePrefs = req.schedulePrefs
        )
        if (parsed.isEmpty() && action != null) {
            return@withContext HybridTaskOutcome(
                transcript = resolved,
                command = action,
                commandTargets = emptyList(),
                usedAudioStt = usedCloudMic || cloudAlternatives.isNotEmpty(),
            )
        }
        HybridTaskOutcome(
            transcript = resolved,
            suggestions = parsed,
            usedAudioStt = usedCloudMic || cloudAlternatives.isNotEmpty(),
        )
    }

    suspend fun enhanceNoteAuto(
        config: OnlineConfig?,
        req: OnlineNoteRequest,
        wav: ByteArray?,
        cloudAlternatives: List<String> = emptyList(),
        adaptiveWords: String = "",
        adaptiveProjects: Map<String, List<String>> = emptyMap(),
        usedCloudMic: Boolean = false,
        wavChunks: List<ByteArray> = listOfNotNull(wav),
    ): OnlineNoteOutcome = withContext(Dispatchers.IO) {
        if (config != null && config.isValid()) {
            return@withContext enhanceNote(config, req, wav, wavChunks, cloudAlternatives)
        }
        val knownTerms = buildSet {
            req.projects.filterNot { it.is_archived }.forEach {
                add(Persian.key(it.name))
                it.name.split(' ').filter { w -> w.length >= 2 }.forEach { w -> add(Persian.key(w)) }
            }
            req.aliases.forEach {
                add(Persian.key(it.alias))
                it.alias.split(' ').filter { w -> w.length >= 2 }.forEach { w -> add(Persian.key(w)) }
            }
            req.sections.filterNot { it.archived }.forEach {
                add(Persian.key(it.name))
                it.name.split(' ').filter { w -> w.length >= 2 }.forEach { w -> add(Persian.key(w)) }
            }
            req.dictionary.values.forEach { add(Persian.key(it)) }
            adaptiveProjects.values.flatten().forEach { add(Persian.key(it)) }
        }
        val resolved = resolveAlternatives(
            transcript = req.transcript,
            offlineAlternatives = emptyList(),
            cloudAlternatives = cloudAlternatives,
            knownTerms = knownTerms,
            adaptiveWords = adaptiveWords,
            maxOnlineLookups = if (req.mode == "dictation" || req.transcript.length > 200) 2 else 5,
        )
        val entityResolved = resolveWorkspaceEntities(resolved, req.projects, req.aliases, req.sections)
        val cleaned = SpeechText.cleanForNote(entityResolved).ifBlank { entityResolved }
        val prefsWithAdaptive = req.prefs.toMutableMap().apply {
            if (adaptiveWords.isNotBlank() && get("adaptive.words").isNullOrEmpty()) put("adaptive.words", adaptiveWords)
        }
        val analysis = NoteIntelligence.analyze(
            rawBody = cleaned,
            title = req.title,
            notebookName = req.notebook,
            today = req.now.toLocalDate(),
            projects = req.projects,
            aliases = req.aliases,
            sections = req.sections,
            prefs = prefsWithAdaptive,
            prefix = req.precedingContext,
        )
        val formatted = analysis.formattedBody.ifBlank { NoteLanguage.spacing(cleaned) }
        val suggestedTitle = if (req.title.isBlank()) analysis.suggestedTitle else null
        val summary = if (req.mode == "summarize" || (req.mode == "dictation" && formatted.length >= 220)) {
            analysis.summary ?: buildExtractiveSummary(formatted)
        } else null
        val extracted = if (req.mode == "extract_tasks" || req.mode == "smart_format") analysis.extractedTasks else emptyList()
        OnlineNoteOutcome(
            correctedTranscript = cleaned,
            suggestedTitle = suggestedTitle,
            formattedBody = formatted,
            summary = summary,
            extractedTasks = extracted,
            usedAudioStt = usedCloudMic || cloudAlternatives.isNotEmpty(),
        )
    }

    internal fun resolveAlternatives(
        transcript: String,
        offlineAlternatives: List<String>,
        cloudAlternatives: List<String>,
        knownTerms: Set<String>,
        adaptiveWords: String,
        maxOnlineLookups: Int? = null,
    ): String {
        val raw = AdaptiveMemory.applyWords(transcript.replace('ي', 'ی').replace('ك', 'ک'), adaptiveWords).trim()
        if (raw.isBlank()) return raw

        val cleanedCloud = cloudAlternatives
            .map { AdaptiveMemory.applyWords(it.replace('ي', 'ی').replace('ك', 'ک').trim(), adaptiveWords) }
            .filter { it.isNotBlank() }

        val multiLine = '\n' in raw
        var queriesLeft = maxOnlineLookups ?: if (multiLine || raw.length > 80) 12 else 5

        fun resolveLine(initialLine: String): String {
            var base = initialLine.trim()
            if (base.isBlank()) return ""

            // 1. Prefer cloud ASR hypothesis for the utterance when it aligns and does not truncate the transcript.
            if (cleanedCloud.isNotEmpty()) {
                val baseTokens = base.split(Regex("\\s+")).filter { it.isNotBlank() }
                val baseKeys = baseTokens.map(Persian::key).toSet()
                val baseKnownHits = baseTokens.count { Persian.key(it) in knownTerms }
                val scopedCloud = if (!multiLine) {
                    cleanedCloud
                } else {
                    cleanedCloud.filter { cand ->
                        val candKeys = cand.split(Regex("\\s+")).filter { it.isNotBlank() }.map(Persian::key).toSet()
                        if (candKeys.isEmpty() || baseKeys.isEmpty()) false
                        else {
                            val overlap = candKeys.count { it in baseKeys }
                            overlap * 2 >= minOf(candKeys.size, baseKeys.size)
                        }
                    }
                }
                val bestCloud = scopedCloud.maxByOrNull { cand ->
                    val tokens = cand.split(Regex("\\s+")).filter { it.isNotBlank() }
                    val hits = tokens.count { Persian.key(it) in knownTerms }
                    val primaryBonus = if (Persian.key(cand) == Persian.key(cleanedCloud.first())) 3 else 0
                    hits * 10 + primaryBonus + minOf(tokens.size, 8)
                }
                if (!bestCloud.isNullOrBlank() && Persian.key(bestCloud) != Persian.key(base)) {
                    val cloudTokens = bestCloud.split(Regex("\\s+")).filter { it.isNotBlank() }
                    val cloudKnownHits = cloudTokens.count { Persian.key(it) in knownTerms }
                    val nonTruncating = if (multiLine) {
                        cloudTokens.size >= baseTokens.size
                    } else {
                        cloudTokens.size >= (baseTokens.size * 2) / 3 || baseTokens.size <= 3
                    }
                    val reasonableLength = (cloudTokens.size >= 2 || baseTokens.size <= 2) && nonTruncating
                    val shouldReplace = if (multiLine) {
                        cloudKnownHits > baseKnownHits && nonTruncating
                    } else {
                        (cloudKnownHits > baseKnownHits && nonTruncating) ||
                            (cloudKnownHits == baseKnownHits && reasonableLength)
                    }
                    if (shouldReplace) {
                        base = bestCloud
                    }
                }
            }

            // 2. Repair common split Persian compound words locally first
            base = repairLocalCompounds(base)

            // 3. Disambiguate uncertain token pairs from alternatives via local vocab + HTTPS Persian lookup
            val altCandidates = (offlineAlternatives + cleanedCloud).distinct().filter { it.isNotBlank() && it != base }
            val baseWords = base.split(Regex("[ \\t]+")).filter { it.isNotEmpty() }.toMutableList()
            for (alt in altCandidates) {
                if (queriesLeft <= 0) break
                val altWords = repairLocalCompounds(alt).split(Regex("[ \\t]+")).filter { it.isNotEmpty() }
                val alignedPairs: List<Pair<Int, String>> = if (altWords.size == baseWords.size) {
                    baseWords.indices.map { it to altWords[it] }
                } else if (kotlin.math.abs(altWords.size - baseWords.size) <= 2 && baseWords.size <= 30 && altWords.size <= 30) {
                    alignedReplacements(baseWords, altWords)
                } else emptyList()
                for ((idx, cand) in alignedPairs) {
                    if (queriesLeft <= 0) break
                    val cur = baseWords[idx]
                    if (cur == cand || cur.length < 2 || cand.length < 2) continue
                    if (cur.any(Char::isDigit) || cand.any(Char::isDigit)) continue
                    val curKey = Persian.key(cur)
                    val candKey = Persian.key(cand)
                    if ((candKey in knownTerms && curKey !in knownTerms) ||
                        (candKey in commonPersianTokens && curKey !in knownTerms && curKey !in commonPersianTokens && AdaptiveMemory.similarity(cur, cand) >= 0.65)
                    ) {
                        baseWords[idx] = cand
                        continue
                    }
                    if (curKey in knownTerms) continue
                    if (AdaptiveMemory.similarity(cur, cand) >= 0.45) {
                        val (sCur, errCur) = queryTermScoreSafe(cur)
                        if (errCur) { queriesLeft = 0; break }
                        val (sCand, errCand) = queryTermScoreSafe(cand)
                        if (errCand) { queriesLeft = 0; break }
                        queriesLeft -= 2
                        if (sCand > sCur * 2 && sCand >= 5) {
                            baseWords[idx] = cand
                        }
                    }
                }
            }

            // 4. Online opensearch spellcheck for single suspicious content words (zero score on Wikipedia)
            if (queriesLeft > 0) {
                val punct = "،.؟!؛:()«»"
                for (idx in baseWords.indices) {
                    if (queriesLeft <= 0) break
                    val rawWord = baseWords[idx]
                    val prefix = rawWord.takeWhile { it in punct }
                    val suffix = rawWord.drop(prefix.length).takeLastWhile { it in punct }
                    val word = rawWord.substring(prefix.length, rawWord.length - suffix.length)
                    if (word.length < 4 || word.any(Char::isDigit)) continue
                    val key = Persian.key(word)
                    if (key in knownTerms || key in commonPersianTokens) continue
                    val (wordScore, errScore) = queryTermScoreSafe(word)
                    if (errScore) { queriesLeft = 0; break }
                    if (wordScore == 0) {
                        queriesLeft--
                        val (suggestion, errSuggest) = suggestOpenSearchTermSafe(word)
                        if (errSuggest) { queriesLeft = 0; break }
                        if (suggestion != null && suggestion != word && AdaptiveMemory.similarity(word, suggestion) >= 0.78) {
                            baseWords[idx] = prefix + suggestion + suffix
                        }
                    }
                }
            }
            return baseWords.joinToString(" ")
        }

        return raw.split('\n').joinToString("\n") { line ->
            if (line.isBlank()) "" else resolveLine(line)
        }
    }

    private fun repairLocalCompounds(text: String): String {
        var out = text
        for ((splitForm, joinedForm) in compoundFixes) {
            out = out.replace(Regex("(?<![\\p{L}‌])${Regex.escape(splitForm)}(?![\\p{L}‌])"), joinedForm)
        }
        return out
    }

    private fun alignedReplacements(base: List<String>, alt: List<String>): List<Pair<Int, String>> {
        val m = base.size
        val n = alt.size
        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 1..m) {
            for (j in 1..n) {
                dp[i][j] = if (Persian.key(base[i - 1]) == Persian.key(alt[j - 1])) dp[i - 1][j - 1] + 1
                else maxOf(dp[i - 1][j], dp[i][j - 1])
            }
        }
        val anchors = mutableListOf<Pair<Int, Int>>()
        var i = m
        var j = n
        while (i > 0 && j > 0) {
            if (Persian.key(base[i - 1]) == Persian.key(alt[j - 1])) {
                anchors += (i - 1) to (j - 1)
                i--; j--
            } else if (dp[i - 1][j] >= dp[i][j - 1]) {
                i--
            } else {
                j--
            }
        }
        anchors.reverse()
        val pairs = mutableListOf<Pair<Int, String>>()
        val bounded = listOf(-1 to -1) + anchors + (m to n)
        for (k in 0 until bounded.size - 1) {
            val (ai, bi) = bounded[k]
            val (aj, bj) = bounded[k + 1]
            if (aj - ai == 2 && bj - bi == 2) {
                pairs += (ai + 1) to alt[bi + 1]
            }
        }
        return pairs
    }

    internal fun resolveWorkspaceEntities(
        text: String,
        projects: List<Project>,
        aliases: List<Alias>,
        sections: List<Section>,
    ): String {
        if (text.isBlank()) return text
        val projectNames = projects.filter { it.deleted_at == null }
            .flatMap { p -> listOf(p.name) + aliases.filter { it.project_id == p.id && it.kind == "alias" }.map { it.alias } }
            .map { it.trim() }.filter { it.length >= 3 }.distinct()
        val sectionNames = sections.filterNot { it.archived }.map { it.name.trim() }.filter { it.length >= 3 }.distinct()
        var out = text
        // Fuzzy-correct single-word near-misses right after explicit "پروژه " or "بخش / سکشن "
        if (projectNames.isNotEmpty()) {
            val pMarker = Regex("(?<!\\S)(پروژه(?: ی|ٔ)? )(\\S+(?: \\S+){0,2})")
            out = pMarker.replace(out) { m ->
                val prefix = m.groupValues[1]
                val cand = m.groupValues[2]
                val candWords = cand.split(' ')
                var fixed: String? = null
                for (len in candWords.size downTo 1) {
                    val sub = candWords.take(len).joinToString(" ")
                    val exact = projectNames.any { Persian.looseKey(it) == Persian.looseKey(sub) }
                    if (exact) break
                    val scored = projectNames.map { it to AdaptiveMemory.similarity(sub, it) }.filter { it.second >= 0.80 }
                    val best = scored.maxByOrNull { it.second }
                    if (best != null && scored.count { it.second >= best.second - 0.05 } == 1) {
                        val rest = candWords.drop(len).joinToString(" ")
                        fixed = prefix + best.first + (if (rest.isNotBlank()) " $rest" else "")
                        break
                    }
                }
                fixed ?: m.value
            }
        }
        if (sectionNames.isNotEmpty()) {
            val sMarker = Regex("(?<!\\S)(سکشن |بخش )(\\S+(?: \\S+)?)")
            out = sMarker.replace(out) { m ->
                val prefix = m.groupValues[1]
                val cand = m.groupValues[2]
                val candWords = cand.split(' ')
                var fixed: String? = null
                for (len in candWords.size downTo 1) {
                    val sub = candWords.take(len).joinToString(" ")
                    if (sectionNames.any { Persian.looseKey(it) == Persian.looseKey(sub) }) break
                    val scored = sectionNames.map { it to AdaptiveMemory.similarity(sub, it) }.filter { it.second >= 0.80 }
                    val best = scored.maxByOrNull { it.second }
                    if (best != null && scored.count { it.second >= best.second - 0.05 } == 1) {
                        val rest = candWords.drop(len).joinToString(" ")
                        fixed = prefix + best.first + (if (rest.isNotBlank()) " $rest" else "")
                        break
                    }
                }
                fixed ?: m.value
            }
        }
        return out
    }

    internal fun suggestOpenSearchTerm(term: String): String? = suggestOpenSearchTermSafe(term).first

    private fun suggestOpenSearchTermSafe(term: String): Pair<String?, Boolean> {
        val clean = term.trim().trim('،', '.', '؟', '!', '؛', ':')
        if (clean.length < 4) return null to false
        openSearchCache[clean]?.let { return it.ifEmpty { null } to false }
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val url = "https://fa.wikipedia.org/w/api.php?action=opensearch&limit=3&format=json&utf8=1&search=$encoded"
        var networkFailed = false
        val found = try {
            val resp = transport.execute(
                OnlineHttpRequest(
                    method = "GET",
                    url = url,
                    headers = mapOf("Accept" to "application/json", "User-Agent" to "ProjectManagerAndroid/1.0"),
                    connectTimeoutMs = 2000,
                    readTimeoutMs = 2500,
                )
            )
            if (resp.code !in 200..299) {
                if (resp.code >= 500 || resp.code == 429) networkFailed = true
                null
            } else {
                val trimmed = resp.body.trim()
                if (!trimmed.startsWith("[")) null else {
                    val arr = JSONArray(trimmed)
                    val titles = arr.optJSONArray(1)
                    var match: String? = null
                    if (titles != null) {
                        for (i in 0 until titles.length()) {
                            val cand = titles.optString(i).trim()
                            if (cand.isNotBlank() && ' ' !in cand && cand.length >= 4) {
                                if (AdaptiveMemory.similarity(clean, cand) >= 0.78) {
                                    match = cand
                                    break
                                }
                            }
                        }
                    }
                    match
                }
            }
        } catch (_: Throwable) {
            networkFailed = true
            null
        }
        if (!networkFailed && openSearchCache.size < 256) openSearchCache[clean] = found.orEmpty()
        return found to networkFailed
    }

    internal fun queryTermScore(term: String): Int = queryTermScoreSafe(term).first

    private fun queryTermScoreSafe(term: String): Pair<Int, Boolean> {
        val clean = term.trim().trim('،', '.', '؟', '!', '؛', ':')
        if (clean.length < 2) return 0 to false
        termScoreCache[clean]?.let { return it to false }
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val url = "https://fa.wikipedia.org/w/api.php?action=query&list=search&srlimit=2&format=json&utf8=1&srsearch=$encoded"
        var networkFailed = false
        val score = try {
            val resp = transport.execute(
                OnlineHttpRequest(
                    method = "GET",
                    url = url,
                    headers = mapOf("Accept" to "application/json", "User-Agent" to "ProjectManagerAndroid/1.0"),
                    connectTimeoutMs = 2500,
                    readTimeoutMs = 3500,
                )
            )
            if (resp.code !in 200..299) {
                if (resp.code >= 500 || resp.code == 429) networkFailed = true
                0
            } else {
                val json = JSONObject(resp.body)
                val query = json.optJSONObject("query")
                if (query == null) {
                    0
                } else {
                    val totalHits = query.optJSONObject("searchinfo")?.optInt("totalhits", 0) ?: 0
                    val results = query.optJSONArray("search")
                    var exactBoost = 0
                    if (results != null) {
                        val targetKey = Persian.key(clean)
                        for (i in 0 until results.length()) {
                            val title = results.optJSONObject(i)?.optString("title").orEmpty()
                            if (Persian.key(title) == targetKey) { exactBoost = 500; break }
                        }
                    }
                    totalHits + exactBoost
                }
            }
        } catch (_: Throwable) {
            networkFailed = true
            0
        }
        if (!networkFailed && termScoreCache.size < 256) termScoreCache[clean] = score
        return score to networkFailed
    }

    internal fun buildExtractiveSummary(body: String): String? {
        val sentences = body.split('\n', '.', '؟', '!', '؛')
            .map { it.trim().removePrefix("-").removePrefix("•").trim() }
            .filter { it.length >= 8 }
            .distinct()
        if (sentences.isEmpty()) return null
        val picked = sentences.take(3).joinToString("؛ ")
        return if (picked.length > 260) picked.take(257).trimEnd() + "…" else picked
    }

    private fun transcribeChunksOpenAi(
        base: String,
        auth: Map<String, String>,
        model: String,
        chunks: List<ByteArray>,
        basePrompt: String,
    ): String {
        if (chunks.size == 1) return transcribeOpenAi(base, auth, model, chunks.first(), basePrompt)
        val out = StringBuilder()
        for (chunk in chunks) {
            val tail = out.toString().takeLast(180).trim()
            val prompt = listOf(basePrompt, tail).filter { it.isNotBlank() }.joinToString(" | ").take(450)
            val part = transcribeOpenAi(base, auth, model, chunk, prompt)
            if (part.isNotBlank()) {
                if (out.isNotEmpty()) out.append(' ')
                out.append(part)
            }
        }
        return out.toString().trim()
    }

    private fun transcribeChunksBackend(
        base: String,
        auth: Map<String, String>,
        rid: String,
        chunks: List<ByteArray>,
    ): String {
        val out = StringBuilder()
        for ((index, chunk) in chunks.withIndex()) {
            val body = multipartBody(
                boundary = "pm-${UUID.randomUUID()}",
                parts = listOf(
                    MultipartPart.Text("request_id", rid),
                    MultipartPart.Text("segment_index", index.toString()),
                    MultipartPart.Text("segment_count", chunks.size.toString()),
                    MultipartPart.Text("language", "fa"),
                    MultipartPart.File("audio", "audio-$index.wav", "audio/wav", chunk),
                )
            )
            val resp = transport.execute(
                OnlineHttpRequest(
                    "POST", "$base/v1/speech/transcribe",
                    headers = auth + ("Idempotency-Key" to "$rid:$index"),
                    body = body.bytes,
                    contentType = "multipart/form-data; boundary=${body.boundary}",
                    connectTimeoutMs = 15000,
                    readTimeoutMs = 120000,
                )
            )
            ensureOk(resp)
            val part = JSONObject(stripFences(resp.body)).optString("transcript").trim()
                .replace('ي', 'ی').replace('ك', 'ک')
            if (part.isNotBlank()) {
                if (out.isNotEmpty()) out.append(' ')
                out.append(part)
            }
        }
        return out.toString().trim()
    }

    private fun transcribeOpenAi(base: String, auth: Map<String, String>, model: String, wav: ByteArray, prompt: String): String {
        fun call(targetModel: String): OnlineHttpResponse {
            val parts = mutableListOf(
                MultipartPart.Text("model", targetModel),
                MultipartPart.Text("language", "fa"),
                MultipartPart.File("file", "audio.wav", "audio/wav", wav),
            )
            if (prompt.isNotBlank()) parts += MultipartPart.Text("prompt", prompt)
            val body = multipartBody("pm-${UUID.randomUUID()}", parts)
            return transport.execute(
                OnlineHttpRequest(
                    "POST", "$base/audio/transcriptions",
                    headers = auth,
                    body = body.bytes,
                    contentType = "multipart/form-data; boundary=${body.boundary}",
                    connectTimeoutMs = 15000,
                    readTimeoutMs = 120000
                )
            )
        }
        var resp = call(model)
        if (resp.code in listOf(400, 404) && model in listOf("gpt-4o-transcribe", "gpt-4o-mini-transcribe")) {
            resp = call("whisper-1")
        }
        ensureOk(resp)
        val text = JSONObject(stripFences(resp.body)).optString("text").trim()
        return text.replace('ي', 'ی').replace('ك', 'ک')
    }

    private fun isReasoningModel(model: String): Boolean {
        val base = model.trim().lowercase().substringAfterLast('/')
        return base.startsWith("gpt-5") || base.startsWith("o1") || base.startsWith("o3") ||
            base.startsWith("o4") || base.startsWith("gemini-2.5") || base.startsWith("gemini-3") ||
            base.startsWith("deepseek-r") || base.startsWith("qwq") || "thinking" in base
    }

    private fun supportsDirectMultimodalAudio(base: String, config: OnlineConfig): Boolean {
        if (!config.sendAudio || config.sttModel.isNotBlank()) return false
        val b = base.lowercase()
        val m = config.llmModel.trim().lowercase().substringAfterLast('/')
        return "generativelanguage.googleapis.com" in b ||
            m.startsWith("gemini") ||
            "audio" in m ||
            "realtime" in m
    }

    private fun selectMultimodalChunks(chunks: List<ByteArray>): List<ByteArray> {
        if (chunks.isEmpty()) return emptyList()
        val out = mutableListOf<ByteArray>()
        var total = 0
        for (c in chunks) {
            if (c.size <= 44 || total + c.size > 3_500_000) break
            out += c
            total += c.size
        }
        return out
    }

    private fun executeWithTransientRetry(request: OnlineHttpRequest): OnlineHttpResponse {
        var resp = transport.execute(request)
        if (resp.code in listOf(429, 502, 503, 504)) {
            Thread.sleep(650)
            resp = transport.execute(request)
        }
        return resp
    }

    private fun chatJsonWithAudio(
        base: String,
        auth: Map<String, String>,
        model: String,
        system: String,
        user: String,
        audioChunks: List<ByteArray>,
    ): Pair<String, Boolean> {
        fun buildUserContent(withAudio: Boolean): Any {
            if (!withAudio || audioChunks.isEmpty()) return user
            val parts = JSONArray().put(JSONObject().put("type", "text").put("text", user))
            for (chunk in audioChunks) {
                parts.put(
                    JSONObject()
                        .put("type", "input_audio")
                        .put(
                            "input_audio",
                            JSONObject()
                                .put("data", Base64.getEncoder().encodeToString(chunk))
                                .put("format", "wav")
                        )
                )
            }
            return parts
        }

        fun buildBody(reasoning: Boolean, includeJsonFormat: Boolean, withAudio: Boolean): JSONObject {
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", buildUserContent(withAudio)))
            return JSONObject()
                .put("model", model)
                .apply {
                    if (reasoning) {
                        put("max_completion_tokens", 8192)
                    } else {
                        put("temperature", 0)
                        put("max_tokens", 6144)
                    }
                    if (includeJsonFormat) {
                        put("response_format", JSONObject().put("type", "json_object"))
                    }
                }
                .put("messages", messages)
        }

        fun postChat(body: JSONObject) = executeWithTransientRetry(
            OnlineHttpRequest(
                "POST", "$base/chat/completions",
                headers = auth,
                body = body.toString().toByteArray(Charsets.UTF_8),
                contentType = "application/json; charset=utf-8",
                connectTimeoutMs = 15000,
                readTimeoutMs = if (audioChunks.isNotEmpty()) 120000 else 90000,
            )
        )

        val preferReasoning = isReasoningModel(model)
        if (audioChunks.isNotEmpty()) {
            var audioResp = postChat(buildBody(preferReasoning, includeJsonFormat = true, withAudio = true))
            if (audioResp.code == 400 && preferReasoning) {
                audioResp = postChat(buildBody(reasoning = false, includeJsonFormat = true, withAudio = true))
            }
            if (audioResp.code == 400) {
                audioResp = postChat(buildBody(reasoning = false, includeJsonFormat = false, withAudio = true))
            }
            if (audioResp.code in 200..299) {
                val json = JSONObject(audioResp.body)
                val content = json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
                return content to true
            }
            if (audioResp.code !in listOf(400, 404, 415, 422)) {
                ensureOk(audioResp)
            }
        }

        var resp = postChat(buildBody(preferReasoning, includeJsonFormat = true, withAudio = false))
        if (resp.code == 400 && preferReasoning) {
            resp = postChat(buildBody(reasoning = false, includeJsonFormat = true, withAudio = false))
        }
        if (resp.code == 400) {
            resp = postChat(buildBody(reasoning = false, includeJsonFormat = false, withAudio = false))
        }
        ensureOk(resp)
        val json = JSONObject(resp.body)
        return json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content") to false
    }

    private fun chatJson(base: String, auth: Map<String, String>, model: String, system: String, user: String): String =
        chatJsonWithAudio(base, auth, model, system, user, emptyList()).first

    private fun ensureOk(resp: OnlineHttpResponse) {
        if (resp.code in 200..299) return
        throw OnlineException(resp.code, tr("Online service error (${resp.code}).", "خطای سرویس آنلاین (${resp.code})."))
    }

    private fun buildTaskContextJson(req: OnlineTaskRequest): JSONObject {
        val byProject = req.aliases.groupBy { it.project_id }
        val sectionNames = req.sections.associate { it.id to it.name }
        val projectsArr = JSONArray()
        for (p in req.projects.filterNot { it.is_archived }.take(200)) {
            val aliases = byProject[p.id].orEmpty().filter { it.kind == "alias" }.map { it.alias }
            val staticKeywords = byProject[p.id].orEmpty().filter { it.kind == "keyword" }.map { it.alias }
            val adaptive = req.adaptiveKeywords[p.id].orEmpty()
            val keywords = (staticKeywords + adaptive).filter { it.isNotBlank() }.distinct().take(24)
            projectsArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("aliases", JSONArray(aliases))
                    .put("keywords", JSONArray(keywords))
            )
        }
        val tasksArr = JSONArray()
        for (t in req.openTasks.filter { !it.is_completed && it.deleted_at == null }.take(100)) {
            val obj = JSONObject()
                .put("id", t.id)
                .put("title", t.title)
                .put("project_id", t.project_id ?: JSONObject.NULL)
                .put("due_date", t.due_date ?: JSONObject.NULL)
            if (!t.due_time.isNullOrBlank()) obj.put("due_time", t.due_time)
            if (t.priority != "none") obj.put("priority", t.priority)
            if (t.status != "INBOX") obj.put("status", t.status)
            t.section_id?.let { sid -> sectionNames[sid]?.let { obj.put("section_name", it) } }
            if (!t.recurrence_rule.isNullOrBlank()) obj.put("recurrence_rule", t.recurrence_rule)
            val subs = req.subtasksByTask[t.id].orEmpty()
            if (subs.isNotEmpty()) {
                val subArr = JSONArray()
                for (s in subs.take(15)) {
                    subArr.put(JSONObject().put("title", s.title).put("completed", s.is_completed))
                }
                obj.put("subtasks", subArr)
            }
            tasksArr.put(obj)
        }
        val root = JSONObject()
            .put("now_local", req.now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .put("timezone", req.zone.id)
            .put("today_solar", SolarDate.from(req.now.toLocalDate()).numeric())
            .put("today_weekday", RelativeDates.days[req.now.dayOfWeek.value - 1])
            .put("locale_calendar", "persian")
            .put("weekend_days", JSONArray().put("FR"))
            .put("projects", projectsArr)
            .put("open_tasks_for_commands", tasksArr)
            .put("settings", JSONObject(req.schedulePrefs))
            .put("transcript", req.transcript)
        if (!req.currentProjectId.isNullOrBlank()) root.put("current_project_id", req.currentProjectId)
        if (!req.currentSectionId.isNullOrBlank()) root.put("current_section_id", req.currentSectionId)
        if (req.defaultDate != null) root.put("default_due_date", req.defaultDate.toString())
        return root
    }

    private fun normalizeTaskResponseJson(obj: JSONObject) {
        if (!obj.has("tasks") && obj.optString("intent") != "create_tasks") {
            obj.put("tasks", JSONArray())
        }
        if (obj.has("transcript") && !obj.isNull("transcript")) {
            obj.put("transcript", obj.optString("transcript").replace('ي', 'ی').replace('ك', 'ک'))
        }
        val tasksArr = obj.optJSONArray("tasks") ?: return
        for (i in 0 until tasksArr.length()) {
            val t = tasksArr.optJSONObject(i) ?: continue
            if (t.has("title") && !t.isNull("title")) {
                t.put("title", t.optString("title").replace('ي', 'ی').replace('ك', 'ک').trim())
            }
            if (t.has("source_span") && !t.isNull("source_span")) {
                t.put("source_span", t.optString("source_span").replace('ي', 'ی').replace('ك', 'ک').trim())
            }
        }
    }

    private fun buildVocabularyHintsJson(adaptiveWords: String, dictionary: Map<String, String>): JSONObject {
        val out = JSONObject()
        for ((k, v) in dictionary) {
            if (k.isNotBlank() && v.isNotBlank()) out.put(k, v)
        }
        if (adaptiveWords.isNotBlank()) {
            for (entry in adaptiveWords.split('\n')) {
                val parts = entry.split('\t')
                if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                    out.put(parts[0].trim(), parts[1].trim())
                }
            }
        }
        return out
    }

    private fun appendExtendedTaskContext(target: JSONObject, req: OnlineTaskRequest) {
        val completedArr = JSONArray()
        for (t in req.openTasks.filter { it.is_completed && it.deleted_at == null }.take(40)) {
            completedArr.put(JSONObject().put("id", t.id).put("title", t.title).put("project_id", t.project_id ?: JSONObject.NULL))
        }
        if (completedArr.length() > 0) target.put("completed_tasks_for_commands", completedArr)
        val trashedArr = JSONArray()
        for (t in req.openTasks.filter { it.deleted_at != null }.take(40)) {
            trashedArr.put(JSONObject().put("id", t.id).put("title", t.title).put("project_id", t.project_id ?: JSONObject.NULL))
        }
        if (trashedArr.length() > 0) target.put("trashed_tasks_for_commands", trashedArr)
        val archivedArr = JSONArray()
        for (p in req.projects.filter { it.is_archived && it.deleted_at == null }.take(40)) {
            archivedArr.put(JSONObject().put("id", p.id).put("name", p.name))
        }
        if (archivedArr.length() > 0) target.put("archived_projects", archivedArr)
        val sectionsArr = JSONArray()
        for (s in req.sections.take(120)) {
            sectionsArr.put(JSONObject().put("id", s.id).put("project_id", s.project_id).put("name", s.name).put("archived", s.archived))
        }
        if (sectionsArr.length() > 0) target.put("sections", sectionsArr)
    }

    private fun buildNoteContextJson(req: OnlineNoteRequest): JSONObject {
        val byProject = req.aliases.groupBy { it.project_id }
        val projectsArr = JSONArray()
        for (p in req.projects.filterNot { it.is_archived }.take(200)) {
            val obj = JSONObject().put("id", p.id).put("name", p.name)
            val aliases = byProject[p.id].orEmpty().filter { it.kind == "alias" }.map { it.alias }
            val keywords = byProject[p.id].orEmpty().filter { it.kind == "keyword" }.map { it.alias }
            if (aliases.isNotEmpty()) obj.put("aliases", JSONArray(aliases))
            if (keywords.isNotEmpty()) obj.put("keywords", JSONArray(keywords))
            projectsArr.put(obj)
        }
        return JSONObject()
            .put("now_local", req.now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
            .put("timezone", req.zone.id)
            .put("today_solar", SolarDate.from(req.now.toLocalDate()).numeric())
            .put("today_weekday", RelativeDates.days[req.now.dayOfWeek.value - 1])
            .put("title", req.title.take(200))
            .put("notebook", req.notebook.take(120))
            .put("preceding_context", req.precedingContext.takeLast(3500))
            .put("mode", req.mode)
            .put("dictionary", JSONObject(req.dictionary))
            .put("projects", projectsArr)
            .put("sections_by_project", buildSectionsJson(req.sections))
    }

    private fun buildSectionsJson(sections: List<Section>): JSONObject {
        val obj = JSONObject()
        for ((pid, list) in sections.filterNot { it.archived }.groupBy { it.project_id }) {
            obj.put(pid, JSONArray(list.map { it.name }))
        }
        return obj
    }

    private fun buildSpeechHint(
        projects: List<Project>,
        aliases: List<Alias>,
        sections: List<Section>,
        tasks: List<Task> = emptyList(),
    ): String {
        val items = projects.filterNot { it.is_archived }.map { it.name } +
            sections.filterNot { it.archived }.map { it.name } +
            aliases.filter { it.kind == "alias" }.map { it.alias } +
            tasks.filter { !it.is_completed && it.deleted_at == null }.take(30).map { it.title }
        return items.filter { it.isNotBlank() }.distinct().joinToString("، ").take(450)
    }

    internal fun extractJsonObject(raw: String): String {
        val noThink = raw.replace(Regex("(?is)<think>.*?</think>"), "").trim()
        if (noThink.startsWith("{") && noThink.endsWith("}")) return noThink
        val start = noThink.indexOf('{')
        val end = noThink.lastIndexOf('}')
        return if (start >= 0 && end > start) noThink.substring(start, end + 1) else noThink
    }

    internal fun stripFences(raw: String): String {
        val noThink = raw.replace(Regex("(?is)<think>.*?</think>"), "").trim()
        if (!noThink.startsWith("```")) return noThink
        val firstNewline = noThink.indexOf('\n')
        val endFence = noThink.lastIndexOf("```")
        if (firstNewline <= 0 || endFence <= firstNewline) return noThink
        return noThink.substring(firstNewline + 1, endFence).trim()
    }

    private sealed class MultipartPart {
        class Text(val name: String, val value: String) : MultipartPart()
        class File(val name: String, val filename: String, val mime: String, val data: ByteArray) : MultipartPart()
    }

    private class MultipartBody(val boundary: String, val bytes: ByteArray)

    private fun multipartBody(boundary: String, parts: List<MultipartPart>): MultipartBody {
        val out = ByteArrayOutputStream()
        for (part in parts) {
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            when (part) {
                is MultipartPart.Text -> {
                    out.write("Content-Disposition: form-data; name=\"${part.name}\"\r\n\r\n".toByteArray(Charsets.UTF_8))
                    out.write(part.value.toByteArray(Charsets.UTF_8))
                }
                is MultipartPart.File -> {
                    out.write("Content-Disposition: form-data; name=\"${part.name}\"; filename=\"${part.filename}\"\r\n".toByteArray(Charsets.UTF_8))
                    out.write("Content-Type: ${part.mime}\r\n\r\n".toByteArray(Charsets.UTF_8))
                    out.write(part.data)
                }
            }
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        out.write("--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return MultipartBody(boundary, out.toByteArray())
    }

    companion object {
        private val termScoreCache = ConcurrentHashMap<String, Int>()
        private val openSearchCache = ConcurrentHashMap<String, String>()
        private val compoundFixes = listOf(
            "سوپر مارکت" to "سوپرمارکت",
            "دارو خانه" to "داروخانه",
            "دندان پزشکی" to "دندان‌پزشکی",
            "قرار داد" to "قرارداد",
            "فروش گاه" to "فروشگاه",
            "کتاب خانه" to "کتابخانه",
            "آزمایش گاه" to "آزمایشگاه",
            "بیمار ستان" to "بیمارستان",
            "دانش گاه" to "دانشگاه",
            "ثبت نام" to "ثبت‌نام",
            "برنامه ریزی" to "برنامه‌ریزی",
            "پشتیبان گیری" to "پشتیبان‌گیری",
            "تعمیر گاه" to "تعمیرگاه",
            "خواب گاه" to "خوابگاه",
            "درمان گاه" to "درمانگاه",
            "نمایش گاه" to "نمایشگاه",
            "ایست گاه" to "ایستگاه",
            "فرود گاه" to "فرودگاه",
            "کار خانه" to "کارخانه",
            "دفتر خانه" to "دفترخانه",
            "آشپز خانه" to "آشپزخانه",
            "چاپ خانه" to "چاپخانه",
            "آرایش گاه" to "آرایشگاه",
            "باش گاه" to "باشگاه",
            "آموزش گاه" to "آموزشگاه",
            "پژوهش گاه" to "پژوهشگاه",
            "گذر نامه" to "گذرنامه",
            "شناس نامه" to "شناسنامه",
            "گواهی نامه" to "گواهینامه",
            "نرم افزار" to "نرم‌افزار",
            "سخت افزار" to "سخت‌افزار",
            "وب سایت" to "وب‌سایت",
            "چک لیست" to "چک‌لیست",
            "به روز رسانی" to "به‌روزرسانی",
            "صورت جلسه" to "صورت‌جلسه",
            "نتیجه گیری" to "نتیجه‌گیری",
            "تصمیم گیری" to "تصمیم‌گیری",
            "زمان بندی" to "زمان‌بندی",
            "اولویت بندی" to "اولویت‌بندی",
            "دست بند" to "دستبند",
            "سر رسید" to "سررسید",
            "پیش نویس" to "پیش‌نویس",
            "پیش فاکتور" to "پیش‌فاکتور",
            "جا به جا" to "جابه‌جا",
            "جابه جا" to "جابه‌جا",
            "پیام رسان" to "پیام‌رسان",
            "ای میل" to "ایمیل",
            "تغییرنام" to "تغییر نام",
            "اس ام اس" to "پیامک",
            "هم اهنگ" to "هماهنگ",
            "یاد آوری" to "یادآوری",
            "زیر کار" to "زیرکار",
            "پیش فرض" to "پیش‌فرض",
            "پس فردا" to "پس‌فردا",
            "یک شنبه" to "یک‌شنبه",
            "سه شنبه" to "سه‌شنبه",
            "پنج شنبه" to "پنج‌شنبه",
            "در حال انجام" to "در حال انجام",
            "بی زحمت" to "بی‌زحمت",
        )
        private val commonPersianTokens = setOf(
            "امروز", "فردا", "پسفردا", "امشب", "دیروز", "ساعت", "دقیقه", "پروژه", "سکشن", "بخش",
            "شنبه", "یکشنبه", "دوشنبه", "سهشنبه", "چهارشنبه", "پنجشنبه", "جمعه",
            "گزارش", "فاکتور", "قرارداد", "پوستر", "لوگو", "تماس", "جلسه", "خرید", "پرداخت",
            "ارسال", "بررسی", "تمدید", "پیگیری", "هماهنگی", "بفرستم", "بخرم", "بگیرم", "بزنم",
            "بدم", "کنم", "دارم", "انجام", "ثبت", "تکمیل", "حذف", "فوری", "مهم", "اولویت",
            "یادآوری", "یادم", "بنداز", "میخوام", "میخواهم", "میخام", "باید", "لطفا", "سلام",
            "قبض", "برق", "تلفن", "اینترنت", "نان", "شیر", "دکتر", "پزشک", "دارو", "باشگاه",
            "بایگانی", "آرشیو", "کپی", "منتقل", "جابجا", "جابهجا", "ویرایش", "عنوان", "ورودی",
            "سطل", "زباله", "بازیابی", "برگردان", "برگردون", "خالی", "دوباره", "تکرار", "یادآور",
            "اسنوز", "تعویق", "زیرکار", "تگ", "برچسب", "وضعیت", "انتظار", "توضیحات", "رنگ", "پیشفرض",
            "بذار", "بگذار", "ببر", "عوض", "بکن", "بده", "بزن", "بردار", "بساز", "بگیر",
            "هرماه", "ماهانه", "هفتگی", "روزانه", "سالانه", "یکم", "اول", "آخر", "دوازدهم", "پانزدهم",
            "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
        )
        private const val TASK_SYSTEM_PROMPT = """فقط دادهٔ درخواست را تحلیل کن و یک شیء JSON با schema_version="2.0" برگردان.
انتخاب intent از میان:
create_tasks, update_task, copy_task, complete_task, reopen_task, delete_task, restore_task, purge_task, empty_trash, query_tasks,
create_project, rename_project, update_project, archive_project, unarchive_project, delete_project,
create_section, rename_section, move_section, duplicate_section, archive_section, unarchive_section, reorder_section, delete_section,
needs_clarification, unsupported.
اگر offline_transcript، offline_alternatives یا speech_alternatives همراه transcript آمده‌اند، یا فایل صوتی همراه پیام ارسال شده (has_audio_attachment=true)، صدا و متون را با توجه به نام پروژه‌ها، بخش‌ها و کارهای موجود برای درک دقیق‌ترین متن گفتاری با هم تلفیق کن (اگر صدا پیوست است، متنِ شنیده‌شده را در فیلد اختیاری transcript هم برگردان) و محاوره‌های روزمرهٔ ایرانی (مثل «یه کار بذار واسه فردا که...»، «یه یادآوری برای... بذار»، «تیکِ... رو بزن»، «بنداز پس‌فردا»، «ببرش تو پروژه...»، «عقب بنداز»، «تاریخشو عوض کن»، «کنسل کن») را دقیق بفهم.
قوانین مهم:
۱. فقط شناسه‌های projects، archived_projects، sections، open_tasks_for_commands، completed_tasks_for_commands و trashed_tasks_for_commands ورودی مجازند؛ هرگز ID جعلی نساز.
۲. تاریخ‌ها را نسبت به now_local (و today_solar/today_weekday) به YYYY-MM-DD میلادی تبدیل کن. اگر تاریخ گفته نشده due_date=null (مگر برای کارهای تکرارشونده که اولین رخداد آینده در تقویم شمسی را محاسبه می‌کنی). اگر کاربر گفت «اینجا» یا «همین پروژه» از current_project_id (و در صورت تناسب current_section_id) استفاده کن؛ اگر صراحتاً گفت «بدون پروژه» یا «ورودی»، project_id=null بگذار.
۳. اگر ساعت یا زمان مشخصی بیان نشده due_time و time_hint را حتماً null بگذار (هرگز ساعت پیش‌فرض یا ۰۹:۰۰ نساز). اگر ساعت بیان شده فرمت HH:MM بده. عبارت‌هایی مثل «یه ربع دیگه» (+15m) یا «هشت و بیست شب» (20:20) را دقیق محاسبه کن.
۴. اگر کار تکرارشونده است (مثل هر روز، هر هفته، هر ماه یکم، آخر هر ماه، هر سه ماه، هر سال) recurrence_rule را با فرمت RRULE بنویس؛ برای تکرارهای ماهانه یا سالانهٔ تقویم شمسی حتماً `;X-CAL=SOLAR` در انتهای آن بیاور (مثل `FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR` یا `FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR`) و due_date را اولین رخداد از now_local به بعد بگذار.
۵. اگر پروژه و بخش بیان شده section_name را دقیق از sections_by_project بگذار. اگر در گفتار زیرکار یا چک‌لیست («با زیرکارهای ...»، «با چک‌لیست ...»، «شامل مراحل ...») آمده، آرایه subtasks را پر کن و اگر برچسب گفتاری («با تگ ...»، «با برچسب ...») بیان شده tags را پر کن.
۶. اگر چند کار مستقل با جداکننده‌هایی مثل «بعدش» یا «کار بعدی» گفته شده هرکدام را جدا در tasks بیاور وگرنه یک کار یکپارچه بساز؛ برای هر کار client_temp_id یکتا، title تمیز (بدون پیشوندهای محاوره‌ای مثل یادم باشه/حواسم باشه)، source_span، confidence بین 0 تا 1، priority، tags، subtasks و reminder_offsets_minutes (فقط وقتی زمان گفته شده) بگذار.
۷. اگر کاربر قصد تغییر، تیک‌زدن، حذف، جابه‌جایی، کپی یا پرسش دربارهٔ یک کار/پروژه/بخش موجود را دارد (نه ساخت کار تازه)، هرگز create_tasks نده! برای ویرایش یا کپی کار (update_task / copy_task): command.action برابر update یا copy، target_task_id از open_tasks_for_commands و changes شامل فیلدهای تغییریافته (title, description, append_description, clear_description, priority, due_date, due_time, project_id, section_name, clear_date, clear_time, clear_project, clear_section, status, recurrence_rule, clear_repeat, reminder_offsets_minutes, clear_reminders, snooze_minutes, add_tags, remove_tags, clear_tags, add_subtasks, complete_subtask, reopen_subtask, remove_subtask, rename_subtask_from, rename_subtask_to, shift_days, shift_minutes) و tasks=[] باشد. برای query_tasks فیلد command.period یا command.filter را بگذار (today, tomorrow, week, overdue, undated, in_progress, waiting, urgent, high, completed, archived, project, all) و اگر پرسش مربوط به یک پروژهٔ مشخص است command.project_id را هم از projects بگذار.
۸. برای باز کردن کار تکمیل‌شده (reopen_task): target_task_id از completed_tasks_for_commands؛ برای بازیابی یا حذف همیشگی از سطل (restore_task, purge_task): target_task_id از trashed_tasks_for_commands؛ برای empty_trash فقط action="empty_trash" باشد.
۹. برای مدیریت پروژه: create_project با new_project_name؛ rename_project با target_project_id و new_project_name؛ update_project با target_project_id و فیلدهای تغییریافته (new_project_name, description, clear_description, color_index 0..4, is_default, add_aliases, remove_aliases, add_keywords, remove_keywords)؛ archive_project/delete_project با target_project_id از projects (و در delete_project اختیاری keep_tasks یا move_to_project_id)؛ unarchive_project با target_project_id از archived_projects.
۱۰. برای مدیریت بخش (section): create_section با new_section_name و project_id؛ سایر دستورات بخش با target_section_id از sections (یا target_section_name) و فیلد مربوطه (new_section_name، destination_project_id، reorder_delta) و tasks=[]."""

        private const val NOTE_SYSTEM_PROMPT = """تو دستیار تحلیل، ویرایش و ساختاردهی هوشمند یادداشت‌های فارسی هستی و فقط یک شیء JSON با schema_version="1.0" برمی‌گردانی:
{
  "schema_version": "1.0",
  "corrected_transcript": "متن اصلاح‌شدهٔ گفتار یا یادداشت با تلفیق transcript و offline_transcript و واژه‌نامه و زمینهٔ قبلی با حفظ دقیق منظور",
  "suggested_title": "عنوان کوتاه و گویای پیشنهادی (حداکثر ۶ کلمه) در صورت خالی بودن عنوان، وگرنه null",
  "formatted_body": "متن ویراسته‌شده با نیم‌فاصلهٔ دقیق فارسی، نشانه‌گذاری استاندارد (نقطه، ویرگول، علامت سؤال برای پرسش‌ها، دو نقطه)، تبدیل شمارش‌های گفتاری به فهرست تمیز و پاراگراف‌بندی/تیترگذاری منطقی",
  "summary": "خلاصهٔ دقیق بولت‌پوینتِ نکات کلیدی، تصمیمات و اقدامات (در mode=summarize یا یادداشت‌های بیش از ۲ جمله)، وگرنه null",
  "extracted_tasks": [
    {"title": "عنوان کار اقدام‌پذیر", "due_date": "YYYY-MM-DD یا null", "due_time": "HH:MM یا null", "priority": "none|low|normal|high|urgent", "project_id": "شناسهٔ پروژه از ورودی یا null", "section_name": "نام بخش از sections_by_project یا null", "recurrence_rule": "RRULE یا null", "tags": [], "subtasks": []}
  ]
}
قوانین: هیچ واقعیت، عدد، تاریخ یا ساعت جعلی نساز. اگر ساعت در متن بیان نشده due_time را حتماً null بگذار. برای تبدیل تاریخ شمسی یا روز هفته از now_local و today_solar و today_weekday استفاده کن. جملات گزارشیِ گذشته یا توصیفی را به‌عنوان کار استخراج نکن. در یادداشت‌های صورت‌جلسه، فهرست‌های بولت‌دار/شماره‌دار اقدام‌پذیر و تعهدات سوم‌شخص (مثل «قرار شد علی تا پنجشنبه گزارش را بفرستد»)، آن اقدام را همراه نام مسئول و موعد در extracted_tasks بیاور. اگر mode برابر extract_tasks یا smart_format است تمام کارهای اقدام‌پذیر و مشخص متن را استخراج کن."""
    }
}
