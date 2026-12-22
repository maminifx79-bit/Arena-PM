package ir.projectmanager

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OnlineProtocolTest {
    private val zone = ZoneId.of("Asia/Tehran")
    private val now = ZonedDateTime.of(2026, 12, 13, 10, 0, 0, 0, zone)
    private val projects = listOf(Project(id = "p1", name = "کاری"))
    private val sections = listOf(Section(id = "s1", project_id = "p1", name = "گزارش"))
    private val tasks = listOf(Task(id = "t1", title = "تماس با سارا", project_id = "p1", due_date = "2026-12-13"))

    private fun openAiConfig(sendAudio: Boolean = true) = OnlineConfig(
        mode = OnlineMode.OPENAI,
        baseUrl = "https://api.example.test/v1",
        secret = "unit-test-bearer-credential-value",
        sttModel = "whisper-1",
        llmModel = "gpt-4.1-mini",
        sendAudio = sendAudio,
    )

    private fun backendConfig(sendAudio: Boolean = true) = OnlineConfig(
        mode = OnlineMode.BACKEND,
        baseUrl = "https://pm.example.test",
        secret = "0123456789abcdef0123456789abcdef",
        sendAudio = sendAudio,
    )

    @Test fun validatesHttpsUrlsAndConfig() {
        assertTrue(CloudVault.isValidHttpsUrl("https://api.openai.com/v1"))
        assertFalse(CloudVault.isValidHttpsUrl("http://api.openai.com/v1"))
        assertFalse(CloudVault.isValidHttpsUrl("not-a-url"))
        assertTrue(openAiConfig().isValid())
        assertFalse(openAiConfig().copy(baseUrl = "http://api.example.test/v1").isValid())
        assertFalse(openAiConfig().copy(secret = "").isValid())
        assertFalse(openAiConfig().copy(llmModel = "").isValid())
        assertTrue(backendConfig().isValid())
        assertFalse(backendConfig().copy(secret = "short").isValid())
        assertFalse(CloudVault.isEnabled(emptyMap()))
        assertFalse(CloudVault.isEnabled(mapOf("online.assist" to "false")))
        assertTrue(CloudVault.isEnabled(mapOf("online.assist" to "true")))
    }

    @Test fun testConnectionHandlesOpenAiAndBackend() = runBlocking {
        val seen = mutableListOf<OnlineHttpRequest>()
        val client = OnlineClient { req ->
            seen += req
            when {
                req.url.endsWith("/models") -> OnlineHttpResponse(200, "{}")
                req.url.endsWith("/v1/health") -> OnlineHttpResponse(200, "{\"status\":\"ok\"}")
                req.url.endsWith("/v1/providers") -> OnlineHttpResponse(200, "{}")
                else -> OnlineHttpResponse(401, "{}")
            }
        }
        assertTrue(client.testConnection(openAiConfig()).ok)
        assertTrue(client.testConnection(backendConfig()).ok)
        assertEquals(listOf(
            "https://api.example.test/v1/models",
            "https://pm.example.test/v1/health",
            "https://pm.example.test/v1/providers"
        ), seen.map { it.url })

        val rejected = OnlineClient { OnlineHttpResponse(401, "unauthorized") }
        assertFalse(rejected.testConnection(openAiConfig()).ok)
    }

    @Test fun openAiTaskAnalysisRunsAudioSttAndValidatesContract() = runBlocking {
        val calls = mutableListOf<String>()
        val contractReply = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray().put(
                JSONObject()
                    .put("client_temp_id", "tmp-1")
                    .put("title", "ارسال گزارش فروش")
                    .put("source_span", "فردا گزارش فروش")
                    .put("confidence", 0.96)
                    .put("project", JSONObject().put("project_id", "p1").put("project_name", "کاری").put("confidence", 0.95).put("match_reason", "explicit"))
                    .put("section_name", "گزارش")
                    .put("due_date", "2026-12-14")
                    .put("due_time", JSONObject.NULL)
                    .put("time_hint", JSONObject.NULL)
                    .put("priority", "high")
                    .put("reminder_offsets_minutes", JSONArray())
                    .put("tags", JSONArray().put("فروش"))
                    .put("ambiguities", JSONArray())
            ))
        val client = OnlineClient { req ->
            calls += req.url
            when {
                req.url.endsWith("/audio/transcriptions") -> {
                    val bodyText = String(req.body ?: ByteArray(0), Charsets.UTF_8)
                    assertTrue(bodyText.contains("audio/wav"))
                    assertTrue(bodyText.contains("کاری"))
                    OnlineHttpResponse(200, JSONObject().put("text", "کاری فردا گزارش فروش بفرستم").toString())
                }
                req.url.endsWith("/chat/completions") -> {
                    val reqObj = JSONObject(String(req.body!!, Charsets.UTF_8))
                    val userJson = JSONObject(reqObj.getJSONArray("messages").getJSONObject(1).getString("content"))
                    assertEquals("کاری فردا گزارش فروش بفرستم", userJson.getString("transcript"))
                    assertEquals("کار فردا گزارش فروش", userJson.getString("offline_transcript"))
                    OnlineHttpResponse(
                        200,
                        JSONObject().put(
                            "choices",
                            JSONArray().put(
                                JSONObject().put(
                                    "message",
                                    JSONObject().put("content", "```json\n$contractReply\n```")
                                )
                            )
                        ).toString()
                    )
                }
                else -> error("Unexpected url: ${req.url}")
            }
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "کار فردا گزارش فروش",
            offlineTranscript = "کار فردا گزارش فروش",
            offlineAlternatives = listOf("کاری فردا گزارش"),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = mapOf("undated" to "off"),
        )
        val wav = Wav.header(3200) + ByteArray(3200)
        val result = client.analyzeTasks(openAiConfig(), req, wav)
        assertTrue(result.usedAudioStt)
        assertEquals("کاری فردا گزارش فروش بفرستم", result.transcript)
        assertEquals(listOf("https://api.example.test/v1/audio/transcriptions", "https://api.example.test/v1/chat/completions"), calls)
    }

    @Test fun backendNoteProcessAndEnhanceWork() = runBlocking {
        val calls = mutableListOf<String>()
        val noteJson = JSONObject()
            .put("schema_version", "1.0")
            .put("corrected_transcript", "امروز با تیم فنی جلسه داشتیم.")
            .put("suggested_title", "جلسه فنی")
            .put("formatted_body", "امروز با تیم فنی جلسه داشتیم.")
            .put("summary", "جلسه با تیم فنی")
            .put("extracted_tasks", JSONArray())
        val client = OnlineClient { req ->
            calls += req.url
            when {
                req.url.endsWith("/v1/notes/process") -> OnlineHttpResponse(
                    200,
                    JSONObject().put("transcript", "امروز با تیم فنی جلسه داشتیم").put("result", noteJson).toString()
                )
                req.url.endsWith("/v1/notes/enhance") -> OnlineHttpResponse(200, noteJson.toString())
                else -> OnlineHttpResponse(500, "{}")
            }
        }
        val noteReq = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "smart_format",
            transcript = "امروز با تیم فنی جلسه داشتیم",
            offlineTranscript = "امروز با تیم فنی جلسه داشتیم",
            title = "",
            notebook = "کار",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = projects,
            sections = sections,
            prefs = mapOf("note.spacing" to "false"),
        )
        val voiceNote = client.enhanceNote(backendConfig(), noteReq, Wav.header(3200) + ByteArray(3200))
        assertTrue(voiceNote.usedAudioStt)
        assertEquals("جلسه فنی", voiceNote.suggestedTitle)

        val textNote = client.enhanceNote(backendConfig(), noteReq, null)
        assertFalse(textNote.usedAudioStt)
        assertEquals(listOf("https://pm.example.test/v1/notes/process", "https://pm.example.test/v1/notes/enhance"), calls)
    }

    @Test fun httpErrorThrowsOnlineException() = runBlocking {
        val client = OnlineClient { OnlineHttpResponse(429, "rate limited") }
        val req = OnlineNoteRequest(now, zone, "summarize", "سلام", "سلام", "", "", "", emptyMap(), projects, sections, emptyMap())
        val ex = assertThrows(OnlineException::class.java) {
            runBlocking { client.enhanceNote(openAiConfig(sendAudio = false), req, null) }
        }
        assertEquals(429, ex.code)
    }

    @Test fun keylessAutoTaskAnalysisUsesCloudAndWikiDisambiguation() = runBlocking {
        val client = OnlineClient { req ->
            assertTrue(req.url.startsWith("https://fa.wikipedia.org/w/api.php"))
            when {
                req.url.contains("%D8%A7%D8%B1%D9%85%D8%A7%D9%86") -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":2},"search":[]}}"""
                )
                else -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":1200},"search":[{"title":"آرمان"}]}}"""
                )
            }
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا تماس با ارمان",
            offlineTranscript = "فردا تماس با ارمان",
            offlineAlternatives = listOf("فردا تماس با آرمان"),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        val out = client.analyzeTasksAuto(
            config = null,
            req = req,
            wav = null,
            cloudAlternatives = emptyList(),
            adaptiveWords = "",
            adaptiveProjects = emptyMap(),
        )
        assertEquals("فردا تماس با آرمان", out.transcript)
        assertEquals(1, out.suggestions.size)
        assertTrue(out.suggestions.first().title.contains("آرمان"))
    }

    @Test fun keylessNoteAutoSummarizesAndExtractsTasksEvenWhenWikiOffline() = runBlocking {
        val client = OnlineClient { throw java.io.IOException("offline") }
        val noteReq = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "extract_tasks",
            transcript = "فردا گزارش مالی را ارسال کنم.\nجلسه با تیم فنی خیلی خوب بود.",
            offlineTranscript = "فردا گزارش مالی را ارسال کنم.\nجلسه با تیم فنی خیلی خوب بود.",
            title = "",
            notebook = "کار",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = projects,
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        val out = client.enhanceNoteAuto(config = null, req = noteReq, wav = null)
        assertFalse(out.suggestedTitle.isNullOrBlank())
        assertTrue(out.extractedTasks.isNotEmpty())
        val sumOut = client.enhanceNoteAuto(config = null, req = noteReq.copy(mode = "summarize"), wav = null)
        assertFalse(sumOut.summary.isNullOrBlank())
    }

    @Test fun keylessAutoAcceptsFullCloudTranscriptWithDifferentLengthAndRepairsCompounds() = runBlocking {
        val client = OnlineClient { req ->
            when {
                req.url.contains("action=opensearch") -> OnlineHttpResponse(
                    200,
                    """["پایتون",["پایتون"],[""],["https://fa.wikipedia.org/wiki/%D9%BE%D8%A7%DB%8C%D8%AA%D9%88%D9%86"]]"""
                )
                else -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":2500},"search":[{"title":"گزارش"}]}}"""
                )
            }
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا ساعت سه بعد از ظهر برم سوپر مارکت",
            offlineTranscript = "فردا سه ظهر",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        val out = client.analyzeTasksAuto(
            config = null,
            req = req,
            wav = null,
            cloudAlternatives = listOf("فردا ساعت سه بعد از ظهر برم سوپر مارکت شیر بخرم"),
            usedCloudMic = true,
        )
        assertTrue(out.usedAudioStt)
        assertTrue(out.transcript.contains("سوپرمارکت"))
        assertTrue(out.transcript.contains("شیر"))
        assertEquals(1, out.suggestions.size)
        assertEquals(java.time.LocalTime.of(15, 0), out.suggestions.first().time)
    }

    @Test fun keylessAutoUsesOpenSearchRepairForNearMissWords() = runBlocking {
        val client = OnlineClient { req ->
            when {
                req.url.contains("action=opensearch") -> OnlineHttpResponse(
                    200,
                    """["تلگرام",["تلگرام"],[""],["https://fa.wikipedia.org/wiki/%D8%AA%D9%84%DA%AF%D8%B1%D8%A7%D9%85"]]"""
                )
                req.url.contains("list=search") && req.url.contains("srsearch=%D8%AA%D9%84%DA%AF%D8%B1%D8%A7%D9%85") -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":900},"search":[{"title":"تلگرام"}]}}"""
                )
                req.url.contains("list=search") -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":0},"search":[]}}"""
                )
                else -> OnlineHttpResponse(200, "{}")
            }
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا پیام در تلکرام بفرستم",
            offlineTranscript = "فردا پیام در تلکرام بفرستم",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        val out = client.analyzeTasksAuto(config = null, req = req, wav = null)
        assertTrue(out.transcript.contains("تلگرام"), "Expected opensearch fix in ${out.transcript}")
    }

    @Test fun keylessNoteExtractTasksSkipsPastNarrative() = runBlocking {
        val client = OnlineClient { throw java.io.IOException("offline") }
        val noteReq = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "extract_tasks",
            transcript = "امروز با تیم فنی جلسه داشتیم و صحبت کردیم.\nفردا گزارش نهایی را ارسال کنم.",
            offlineTranscript = "امروز با تیم فنی جلسه داشتیم و صحبت کردیم.\nفردا گزارش نهایی را ارسال کنم.",
            title = "",
            notebook = "کار",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = projects,
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        val out = client.enhanceNoteAuto(config = null, req = noteReq, wav = null)
        assertEquals(1, out.extractedTasks.size)
        assertTrue(out.extractedTasks.first().title.contains("گزارش"))
    }

    @Test fun resolveAlternativesPreservesMultilineNotesAndIgnoresPartialCloud() = runBlocking {
        val client = OnlineClient { req ->
            when {
                req.url.contains("action=opensearch") -> OnlineHttpResponse(
                    200,
                    """["تلگرام",["تلگرام"],[""],["https://fa.wikipedia.org/wiki/%D8%AA%D9%84%DA%AF%D8%B1%D8%A7%D9%85"]]"""
                )
                req.url.contains("list=search") && req.url.contains("srsearch=%D8%AA%D9%84%DA%AF%D8%B1%D8%A7%D9%85") -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":900},"search":[{"title":"تلگرام"}]}}"""
                )
                req.url.contains("list=search") -> OnlineHttpResponse(
                    200,
                    """{"query":{"searchinfo":{"totalhits":0},"search":[]}}"""
                )
                else -> OnlineHttpResponse(200, "{}")
            }
        }
        val multiLine = "جلسه با تیم فنی در تلکرام.\nفردا ساعت نه گزارش را بفرستیم و پیگیری کنیم."
        val resolved = client.resolveAlternatives(
            transcript = multiLine,
            offlineAlternatives = emptyList(),
            cloudAlternatives = listOf("جلسه با تیم فنی"),
            knownTerms = emptySet(),
            adaptiveWords = "",
        )
        assertTrue(resolved.contains('\n'), "Newlines must be preserved: $resolved")
        assertTrue(resolved.contains("تلگرام."), "Trailing punctuation must be preserved: $resolved")
        assertTrue(resolved.contains("گزارش را بفرستیم"), "Later lines must not be dropped: $resolved")
    }

    @Test fun transcribeFallbacksFromGpt4oTranscribeAndReasoningModelUsesCompletionTokens() = runBlocking {
        val sttModels = mutableListOf<String>()
        var chatBody = ""
        val contractReply = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray().put(
                JSONObject()
                    .put("client_temp_id", "t1")
                    .put("title", "ارسال فاکتور")
                    .put("source_span", "فردا ارسال فاکتور")
                    .put("confidence", 0.95)
                    .put("due_date", "2026-12-14")
                    .put("due_time", JSONObject.NULL)
                    .put("priority", "normal")
            ))
        val client = OnlineClient { req ->
            when {
                req.url.endsWith("/audio/transcriptions") -> {
                    val bodyText = String(req.body ?: ByteArray(0), Charsets.UTF_8)
                    val modelLine = Regex("name=\"model\"\\r\\n\\r\\n([^\\r\\n]+)").find(bodyText)?.groupValues?.get(1).orEmpty()
                    sttModels += modelLine
                    if (modelLine == "gpt-4o-transcribe") OnlineHttpResponse(404, "{\"error\":\"model not found\"}")
                    else OnlineHttpResponse(200, JSONObject().put("text", "فردا ارسال فاکتور").toString())
                }
                req.url.endsWith("/chat/completions") -> {
                    chatBody = String(req.body ?: ByteArray(0), Charsets.UTF_8)
                    OnlineHttpResponse(
                        200,
                        JSONObject().put(
                            "choices",
                            JSONArray().put(JSONObject().put("message", JSONObject().put("content", contractReply.toString())))
                        ).toString()
                    )
                }
                else -> error("Unexpected url")
            }
        }
        val cfg = OnlineConfig(
            mode = OnlineMode.OPENAI,
            baseUrl = "https://api.example.test/v1",
            secret = "test-secret",
            sttModel = "gpt-4o-transcribe",
            llmModel = "gpt-5",
            sendAudio = true,
        )
        val req = OnlineTaskRequest(now, zone, "فردا ارسال فاکتور", "فردا ارسال فاکتور", emptyList(), projects, emptyList(), sections, tasks, emptyMap())
        val wav = Wav.wrapPcm(ByteArray(3200))
        val res = client.analyzeTasks(cfg, req, wav)
        assertEquals(listOf("gpt-4o-transcribe", "whisper-1"), sttModels)
        assertTrue(res.usedAudioStt)
        val chatJson = JSONObject(chatBody)
        assertTrue(chatJson.has("max_completion_tokens"))
        assertFalse(chatJson.has("temperature"))
    }

    @Test fun multiChunkAudioTranscribesSequentiallyWithPromptContinuity() = runBlocking {
        val sttPrompts = mutableListOf<String>()
        var chunkIdx = 0
        val noteJson = JSONObject()
            .put("schema_version", "1.0")
            .put("corrected_transcript", "بخش اول یادداشت. بخش دوم یادداشت.")
            .put("suggested_title", "خلاصه جلسه")
            .put("formatted_body", "بخش اول یادداشت.\nبخش دوم یادداشت.")
            .put("summary", "• نکته اول")
            .put("extracted_tasks", JSONArray())
        val client = OnlineClient { req ->
            when {
                req.url.endsWith("/audio/transcriptions") -> {
                    val bodyText = String(req.body ?: ByteArray(0), Charsets.UTF_8)
                    val prompt = Regex("name=\"prompt\"\\r\\n\\r\\n([^\\r\\n]+)").find(bodyText)?.groupValues?.get(1).orEmpty()
                    sttPrompts += prompt
                    chunkIdx++
                    OnlineHttpResponse(200, JSONObject().put("text", if (chunkIdx == 1) "بخش اول یادداشت." else "بخش دوم یادداشت.").toString())
                }
                req.url.endsWith("/chat/completions") -> {
                    val bodyObj = JSONObject(String(req.body!!, Charsets.UTF_8))
                    val userObj = JSONObject(bodyObj.getJSONArray("messages").getJSONObject(1).getString("content"))
                    assertTrue(userObj.has("sections_by_project"))
                    assertEquals("بخش اول یادداشت. بخش دوم یادداشت.", userObj.getString("transcript"))
                    OnlineHttpResponse(
                        200,
                        JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", noteJson.toString())))).toString()
                    )
                }
                else -> error("Unexpected url")
            }
        }
        val cfg = OnlineConfig(OnlineMode.OPENAI, "https://api.example.test/v1", "test-secret", "gpt-4o-transcribe", "gpt-4.1", true)
        val noteReq = OnlineNoteRequest(now, zone, "smart_format", "متن آفلاین", "متن آفلاین", "", "کاری", "", emptyMap(), projects, sections, emptyMap())
        val c1 = Wav.wrapPcm(ByteArray(3200))
        val c2 = Wav.wrapPcm(ByteArray(3200))
        val out = client.enhanceNote(cfg, noteReq, c1, wavChunks = listOf(c1, c2))
        assertTrue(out.usedAudioStt)
        assertEquals(2, sttPrompts.size)
        assertTrue(sttPrompts[1].contains("بخش اول یادداشت."), sttPrompts.toString())
    }

    @Test fun backendTaskExtractIncludesSolarContextAndNoteIncludesAliases() = runBlocking {
        var taskExtractJson: JSONObject? = null
        var noteEnhanceJson: JSONObject? = null
        val contractReply = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray())
        val noteReply = JSONObject()
            .put("schema_version", "1.0")
            .put("corrected_transcript", "گزارش فایننس آماده بشه.")
            .put("suggested_title", "گزارش")
            .put("formatted_body", "گزارش فایننس آماده بشه.")
            .put("summary", JSONObject.NULL)
            .put("extracted_tasks", JSONArray())
        val client = OnlineClient { req ->
            when {
                req.url.endsWith("/v1/tasks/extract") -> {
                    taskExtractJson = JSONObject(String(req.body!!, Charsets.UTF_8))
                    OnlineHttpResponse(200, contractReply.toString())
                }
                req.url.endsWith("/v1/notes/enhance") -> {
                    noteEnhanceJson = JSONObject(String(req.body!!, Charsets.UTF_8))
                    OnlineHttpResponse(200, noteReply.toString())
                }
                else -> error("Unexpected url: ${req.url}")
            }
        }
        val aliases = listOf(Alias(project_id = "p1", alias = "آفیس", normalized_key = "آفیس", kind = "alias"))
        val taskReq = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا گزارش",
            offlineTranscript = "فردا گزارش",
            offlineAlternatives = listOf("فردا گزارش مالی"),
            projects = projects,
            aliases = aliases,
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        client.analyzeTasks(backendConfig(sendAudio = false), taskReq, null)
        assertNotNull(taskExtractJson)
        assertTrue(taskExtractJson!!.has("today_solar"))
        assertTrue(taskExtractJson!!.has("today_weekday"))
        assertTrue(taskExtractJson!!.has("sections_by_project"))
        assertTrue(taskExtractJson!!.has("offline_alternatives"))

        val noteReq = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "extract_tasks",
            transcript = "تا فردا گزارش آفیس ارسال بشه.",
            offlineTranscript = "تا فردا گزارش آفیس ارسال بشه.",
            title = "",
            notebook = "",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = projects,
            sections = sections,
            prefs = emptyMap(),
            aliases = aliases,
        )
        client.enhanceNote(backendConfig(sendAudio = false), noteReq, null)
        val projAliases = noteEnhanceJson!!.getJSONArray("projects").getJSONObject(0).getJSONArray("aliases")
        assertEquals("آفیس", projAliases.getString(0))

        val offlineAuto = client.enhanceNoteAuto(config = null, req = noteReq, wav = null)
        assertEquals("p1", offlineAuto.extractedTasks.single().project)
    }

    @Test fun richTaskContextAndHybridMergerIsolationAndInboxOverride() = runBlocking {
        var capturedPayload: JSONObject? = null
        val reply = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put(
                "tasks",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("client_temp_id", "t-1")
                            .put("title", "ارسال فاکتور")
                            .put("source_span", "فردا برای کاری فاکتور بفرستم")
                            .put("confidence", 0.95)
                            .put("project", JSONObject().put("project_id", "p1"))
                            .put("due_date", "2026-12-14")
                            .put("due_time", JSONObject.NULL)
                            .put("priority", "normal")
                    )
                    .put(
                        JSONObject()
                            .put("client_temp_id", "t-2")
                            .put("title", "خرید نان")
                            .put("source_span", "بعدش بدون پروژه نان بخرم")
                            .put("confidence", 0.92)
                            .put("project", JSONObject.NULL)
                            .put("due_date", "2026-12-14")
                            .put("due_time", JSONObject.NULL)
                            .put("priority", "normal")
                    )
            )
        val client = OnlineClient { req ->
            when {
                req.url.endsWith("/v1/tasks/extract") -> {
                    capturedPayload = JSONObject(String(req.body!!, Charsets.UTF_8))
                    OnlineHttpResponse(200, reply.toString())
                }
                else -> error("Unexpected url")
            }
        }
        val richTask = Task(
            id = "t1",
            title = "تماس با سارا",
            project_id = "p1",
            section_id = "s1",
            due_date = "2026-12-13",
            due_time = "11:30",
            priority = "high",
            status = "IN_PROGRESS",
            recurrence_rule = "FREQ=WEEKLY;BYDAY=SU",
        )
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا برای کاری فاکتور بفرستم بعدش بدون پروژه نان بخرم",
            offlineTranscript = "فردا برای کاری فاکتور بفرستم",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = listOf(richTask),
            schedulePrefs = mapOf("undated" to "on", "clock.default" to "09:00"),
            currentProjectId = "p1",
            currentSectionId = "s1",
            defaultDate = java.time.LocalDate.of(2026, 12, 13),
            subtasksByTask = mapOf("t1" to listOf(Subtask(task_id = "t1", title = "آماده کردن شماره", position = 0))),
        )
        val raw = client.analyzeTasks(backendConfig(sendAudio = false), req, null)
        assertEquals("p1", capturedPayload!!.optString("current_project_id"))
        assertEquals("s1", capturedPayload!!.optString("current_section_id"))
        val firstTaskObj = capturedPayload!!.getJSONArray("open_tasks_for_commands").getJSONObject(0)
        assertEquals("11:30", firstTaskObj.getString("due_time"))
        assertEquals("high", firstTaskObj.getString("priority"))
        assertEquals("گزارش", firstTaskObj.getString("section_name"))
        assertEquals(1, firstTaskObj.getJSONArray("subtasks").length())

        val merged = HybridTaskMerger.merge(
            raw = raw,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            tasks = listOf(richTask),
            today = java.time.LocalDate.of(2026, 12, 13),
            zone = zone,
            currentProject = "p1",
            defaultDay = null,
            initialSection = "s1",
            compact = true,
            schedulePrefs = req.schedulePrefs,
        )
        assertEquals(2, merged.suggestions.size)
        assertEquals("p1", merged.suggestions[0].project)
        assertNull(merged.suggestions[1].project)
        assertNull(merged.suggestions[1].section)
        assertEquals(java.time.LocalTime.of(9, 0), merged.suggestions[1].time)
        assertTrue(merged.suggestions[1].defaultedTime)
    }

    @Test fun enhanceNoteAutoOfflineResolvesAliasesAndWorkspaceEntities() = runBlocking {
        val client = OnlineClient { error("no network expected") }
        val req = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "extract_tasks",
            transcript = "فردا ساعت ۹ صبح برای پروژه کارییا بخش فروش گزارش ارسال کنم",
            offlineTranscript = "فردا ساعت ۹ صبح برای پروژه کارییا بخش فروش گزارش ارسال کنم",
            title = "",
            notebook = "",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = listOf(Project(id = "p1", name = "کاری")),
            sections = listOf(Section(id = "s1", project_id = "p1", name = "فروش")),
            prefs = mapOf("note.spacing" to "true"),
            aliases = listOf(Alias(project_id = "p1", alias = "آفیس", normalized_key = Persian.key("آفیس"), kind = "alias")),
        )
        val outcome = client.enhanceNoteAuto(
            config = null,
            req = req,
            wav = null,
            cloudAlternatives = listOf("فردا ساعت ۹ صبح برای پروژه کاری بخش فروش گزارش ارسال کنم"),
        )
        assertTrue(outcome.correctedTranscript.contains("پروژه کاری"))
        assertFalse(outcome.suggestedTitle.isNullOrBlank())
        assertEquals(1, outcome.extractedTasks.size)
        assertEquals("p1", outcome.extractedTasks.single().project)
        assertEquals("s1", outcome.extractedTasks.single().section)
    }

    @Test fun chatJsonFallsBackWithoutResponseFormatAndExtractsProseWrappedJson() = runBlocking {
        var calls = 0
        val contractReply = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray().put(
                JSONObject()
                    .put("client_temp_id", "1")
                    .put("title", "خرید شیر")
                    .put("source_span", "فردا شیر بخرم")
                    .put("confidence", 0.95)
            ))
        val client = OnlineClient { req ->
            calls++
            val body = JSONObject(String(req.body!!, Charsets.UTF_8))
            if (body.has("response_format")) {
                OnlineHttpResponse(400, "{\"error\":\"response_format unsupported\"}")
            } else {
                OnlineHttpResponse(
                    200,
                    JSONObject().put(
                        "choices",
                        JSONArray().put(
                            JSONObject().put(
                                "message",
                                JSONObject().put("content", "Here is the JSON:\n$contractReply")
                            )
                        )
                    ).toString()
                )
            }
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا شیر بخرم",
            offlineTranscript = "فردا شیر بخرم",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
            cloudAlternatives = listOf("فردا شیر بخرم"),
        )
        val raw = client.analyzeTasks(openAiConfig(sendAudio = false), req, null)
        assertEquals(2, calls)
        assertEquals("create_tasks", raw.responseJson.getString("intent"))
    }

    @Test fun dualEngineFusionAndLongNoteAudioSafety() {
        // Long >15s note audio must not throw IllegalArgumentException in NoteAudio.filter
        val samples = ShortArray(16000 * 20) { i -> ((i % 200) * 40).toShort() }
        val filtered = NoteAudio.filter(samples, samples.size)
        assertEquals(samples.size, filtered.size)

        // Colloquial Shenava overrides Vosk function-word noise
        val fused = DualEngineFusion.merge(
            voskTokens = listOf(VoskToken("ما", 0.95), VoskToken("بریم", 0.90), VoskToken("گزارش", 0.99)),
            voskText = "ما بریم گزارش",
            shenavaText = "می‌خوام گزارش",
        )
        assertTrue(fused.contains("می‌خوام"), fused)
        assertTrue(fused.contains("گزارش"), fused)
    }

    @Test fun enhanceNoteAutoCapsWikiLookupsOnLongDictation() = runBlocking {
        var httpCalls = 0
        val client = OnlineClient {
            httpCalls++
            OnlineHttpResponse(200, "{\"query\":{\"searchinfo\":{\"totalhits\":0},\"search\":[]}}")
        }
        val longText = (1..20).joinToString(" ") { "کلمهتستی$it" }
        val req = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "dictation",
            transcript = longText,
            offlineTranscript = longText,
            title = "",
            notebook = "",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = emptyList(),
            sections = emptyList(),
            prefs = emptyMap(),
        )
        client.enhanceNoteAuto(config = null, req = req, wav = null)
        assertTrue(httpCalls <= 4, "Expected bounded lookups on long dictation, got $httpCalls")
    }

    @Test fun geminiDirectMultimodalAudioAndThinkingStripping() = runBlocking {
        var sawInputAudio = false
        val client = OnlineClient { req ->
            val body = JSONObject(String(req.body ?: ByteArray(0), Charsets.UTF_8))
            val userContent = body.getJSONArray("messages").getJSONObject(1).get("content")
            if (userContent is JSONArray) {
                sawInputAudio = (0 until userContent.length()).any {
                    userContent.getJSONObject(it).optString("type") == "input_audio"
                }
            }
            OnlineHttpResponse(
                200,
                JSONObject().put(
                    "choices",
                    JSONArray().put(
                        JSONObject().put(
                            "message",
                            JSONObject().put(
                                "content",
                                """<think>analyzing Persian audio</think>
                                ```json
                                {
                                  "schema_version":"2.0",
                                  "intent":"create_tasks",
                                  "transcript":"فردا ارسال گزارش مالی",
                                  "tasks":[{"client_temp_id":"g1","title":"ارسال گزارش مالی","due_date":"2026-12-14","priority":"normal","source_span":"فردا ارسال گزارش مالی","confidence":0.97}],
                                  "questions":[]
                                }
                                ```"""
                            )
                        )
                    )
                ).toString()
            )
        }
        val geminiCfg = OnlineConfig(
            mode = OnlineMode.OPENAI,
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            secret = "unit-test-gemini-credential-value",
            sttModel = "",
            llmModel = "gemini-2.5-flash",
            sendAudio = true,
        )
        val wav = ByteArray(128) { 1 }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا ارسال گزازش مالی",
            offlineTranscript = "فردا ارسال گزازش مالی",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        val raw = client.analyzeTasks(geminiCfg, req, wav)
        assertTrue(sawInputAudio)
        assertTrue(raw.usedAudioStt)
        assertEquals("فردا ارسال گزارش مالی", raw.transcript)
        assertEquals("ارسال گزارش مالی", raw.responseJson.getJSONArray("tasks").getJSONObject(0).getString("title"))
    }

    @Test fun keylessMultiLineCloudAlternativesImproveMatchingLines() = runBlocking {
        val client = OnlineClient {
            OnlineHttpResponse(200, "{\"query\":{\"searchinfo\":{\"totalhits\":0},\"search\":[]}}")
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا شیر بخرم\nشنبه گزارش کار رو بفرستم",
            offlineTranscript = "فردا شیر بخرم\nشنبه گزارش کار رو بفرستم",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        val out = client.analyzeTasksAuto(
            config = null,
            req = req,
            wav = null,
            cloudAlternatives = listOf(
                "فردا شیر بخرم",
                "شنبه گزارش کاری رو بفرستم",
            ),
            usedCloudMic = true,
        )
        assertEquals(2, out.suggestions.size)
        assertEquals("p1", out.suggestions[1].project)
    }

    @Test fun repairsMalformedContractOnSecondPassAndPreservesAdaptiveGrounding() = runBlocking {
        var attempt = 0
        var sawAdaptiveKeyword = false
        val client = OnlineClient { req ->
            attempt++
            val body = JSONObject(String(req.body!!, Charsets.UTF_8))
            val messages = body.getJSONArray("messages")
            val userJson = JSONObject(messages.getJSONObject(1).getString("content"))
            val projArr = userJson.getJSONArray("projects")
            if (projArr.length() > 0) {
                val kws = projArr.getJSONObject(0).optJSONArray("keywords")
                if (kws != null && (0 until kws.length()).any { kws.getString(it) == "فاکتور" }) {
                    sawAdaptiveKeyword = true
                }
            }
            val content = if (attempt == 1) {
                // Missing required source_span triggers VoiceContract.verify failure -> 2nd repair pass
                """{"schema_version":"2.0","intent":"create_tasks","tasks":[{"client_temp_id":"t1","title":"خرید نان","confidence":0.9}]}"""
            } else {
                """{"schema_version":"2.0","intent":"create_tasks","tasks":[{"client_temp_id":"t1","title":"خرید نان","source_span":"فردا خرید نان","due_date":"2026-12-14","confidence":0.95}]}"""
            }
            OnlineHttpResponse(
                200,
                JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)))).toString()
            )
        }
        val req = OnlineTaskRequest(
            now = now,
            zone = zone,
            transcript = "فردا خرید نان",
            offlineTranscript = "فردا خرید نان",
            offlineAlternatives = emptyList(),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
            adaptiveKeywords = mapOf("p1" to listOf("فاکتور")),
            adaptiveWords = "نان = نان",
        )
        val raw = client.analyzeTasks(openAiConfig(sendAudio = false), req, null)
        assertEquals(2, attempt)
        assertTrue(sawAdaptiveKeyword)
        assertEquals("خرید نان", raw.responseJson.getJSONArray("tasks").getJSONObject(0).getString("title"))
    }

    @Test fun wikiLookupShortCircuitsOnNetworkDropWithoutPoisoningCache() {
        var calls = 0
        val offlineClient = OnlineClient {
            calls++
            throw java.io.IOException("network dropped")
        }
        val rescued = offlineClient.resolveAlternatives(
            transcript = "فردا تماس با زرتشتپنجم و فریدوننهم",
            offlineAlternatives = emptyList(),
            cloudAlternatives = emptyList(),
            knownTerms = emptySet(),
            adaptiveWords = "",
        )
        assertEquals(1, calls, "Expected immediate abort after first IOException")
        assertTrue(rescued.contains("زرتشتپنجم"))

        // Subsequent online call must NOT observe poisoned cached 0 score
        val onlineClient = OnlineClient { req ->
            if (req.url.contains("action=query")) {
                OnlineHttpResponse(200, """{"query":{"searchinfo":{"totalhits":1200},"search":[{"title":"زرتشتپنجم"}]}}""")
            } else {
                OnlineHttpResponse(200, """["",[],[],[]]""")
            }
        }
        assertEquals(1700, onlineClient.queryTermScore("زرتشتپنجم"))
    }

    @Test fun onlineFailoverPolicyHandlesMidSpeechDropAndStall() {
        // Mid-speech network drop aborts immediately unless user already stopped
        assertTrue(OnlineFailoverPolicy.shouldAbortForNetwork(stopped = false, networkLostFlag = true, hasNetwork = true))
        assertTrue(OnlineFailoverPolicy.shouldAbortForNetwork(stopped = false, networkLostFlag = false, hasNetwork = false))
        assertFalse(OnlineFailoverPolicy.shouldAbortForNetwork(stopped = true, networkLostFlag = true, hasNetwork = false))

        // Post-end-of-speech and uncommitted-partial stall watchdogs
        assertTrue(
            OnlineFailoverPolicy.isStalled(
                stopped = false,
                nowMs = 5000L,
                endOfSpeechAtMs = 1500L,
                lastPartialAtMs = 1500L,
                hasUncommittedPartial = true,
            )
        )
        assertTrue(
            OnlineFailoverPolicy.isStalled(
                stopped = false,
                nowMs = 7000L,
                endOfSpeechAtMs = 0L,
                lastPartialAtMs = 2000L,
                hasUncommittedPartial = true,
            )
        )
        assertFalse(
            OnlineFailoverPolicy.isStalled(
                stopped = false,
                nowMs = 3500L,
                endOfSpeechAtMs = 0L,
                lastPartialAtMs = 2000L,
                hasUncommittedPartial = true,
            )
        )

        // Fallback happens on network loss or non-recoverable speech errors, never after explicit stop
        assertTrue(
            OnlineFailoverPolicy.shouldFallbackOnFailure(
                stopped = false,
                errorCode = android.speech.SpeechRecognizer.ERROR_NETWORK,
                networkLost = true,
                hasNetwork = false,
            )
        )
        assertTrue(
            OnlineFailoverPolicy.shouldFallbackOnFailure(
                stopped = false,
                errorCode = android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                networkLost = true,
                hasNetwork = false,
            )
        )
        assertFalse(
            OnlineFailoverPolicy.shouldFallbackOnFailure(
                stopped = false,
                errorCode = android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                networkLost = false,
                hasNetwork = true,
            )
        )
        assertFalse(
            OnlineFailoverPolicy.shouldFallbackOnFailure(
                stopped = true,
                errorCode = android.speech.SpeechRecognizer.ERROR_NETWORK,
                networkLost = true,
                hasNetwork = false,
            )
        )
    }
}
