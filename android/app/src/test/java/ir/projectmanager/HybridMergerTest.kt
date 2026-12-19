package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class HybridMergerTest {
    private val zone = ZoneId.of("Asia/Tehran")
    private val today = LocalDate.of(2026, 12, 13)
    private val now = ZonedDateTime.of(2026, 12, 13, 10, 0, 0, 0, zone)
    private val projects = listOf(Project(id = "p1", name = "کاری"), Project(id = "p2", name = "شخصی"))
    private val sections = listOf(
        Section(id = "s1", project_id = "p1", name = "گزارش ها"),
        Section(id = "s2", project_id = "p2", name = "خرید"),
    )
    private val tasks = listOf(
        Task(id = "t1", title = "ارسال فاکتور", project_id = "p1", due_date = "2026-12-13"),
        Task(id = "t2", title = "خرید نان", project_id = "p2", due_date = "2026-12-13"),
    )

    @Test fun mergesMultiTasksResolvesSectionsAndKeepsUntimedInvariant() {
        val responseJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray()
                .put(
                    JSONObject()
                        .put("client_temp_id", "1")
                        .put("title", "ارسال گزارش فروش")
                        .put("source_span", "فردا گزارش فروش")
                        .put("confidence", 0.94)
                        .put("project", JSONObject().put("project_id", "p1").put("project_name", "کاری"))
                        .put("section_name", "گزارش‌ها")
                        .put("due_date", "2026-12-14")
                        .put("due_time", JSONObject.NULL)
                        .put("time_hint", JSONObject.NULL)
                        .put("priority", "high")
                        .put("tags", JSONArray().put("@فروش"))
                )
                .put(
                    JSONObject()
                        .put("client_temp_id", "2")
                        .put("title", "خرید شیر")
                        .put("source_span", "فردا عصر خرید شیر")
                        .put("confidence", 0.55)
                        .put("project", JSONObject().put("project_id", "p2").put("project_name", "شخصی"))
                        .put("section_name", "خرید")
                        .put("due_date", "2026-12-14")
                        .put("due_time", JSONObject.NULL)
                        .put("time_hint", "evening")
                        .put("priority", "none")
                        .put("reminder_offsets_minutes", JSONArray().put(-30))
                )
            )
        val raw = OnlineTaskRawResult(
            transcript = "فردا گزارش فروش و فردا عصر خرید شیر",
            requestJson = JSONObject(),
            responseJson = responseJson,
            usedAudioStt = true,
        )
        val outcome = HybridTaskMerger.merge(
            raw = raw,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            tasks = tasks,
            today = today,
            zone = zone,
            currentProject = null,
            defaultDay = null,
            initialSection = null,
            compact = true,
            schedulePrefs = mapOf("undated" to "off", "clock.evening" to "19:00", "automatic" to "-10"),
        )
        assertEquals(2, outcome.suggestions.size)
        val first = outcome.suggestions[0]
        assertEquals("p1", first.project)
        assertEquals("s1", first.section)
        assertEquals(LocalDate.of(2026, 12, 14), first.date)
        assertNull(first.time)
        assertNull(first.reminder)
        assertEquals(listOf("فروش"), first.tags)
        assertFalse(first.needsReview)

        val second = outcome.suggestions[1]
        assertEquals("p2", second.project)
        assertEquals("s2", second.section)
        assertEquals(LocalTime.of(19, 0), second.time)
        assertEquals(-30, second.reminder)
        assertTrue(second.needsReview)
    }

    @Test fun mapsCommandIntentToTargetTask() {
        val responseJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "complete_task")
            .put("tasks", JSONArray())
            .put("command", JSONObject().put("action", "complete").put("target_task_id", "t1"))
        val raw = OnlineTaskRawResult("ارسال فاکتور انجام شد", JSONObject(), responseJson, false)
        val outcome = HybridTaskMerger.merge(
            raw, projects, emptyList(), sections, tasks, today, zone, null, null, null, true, emptyMap()
        )
        assertEquals("complete_task", outcome.command?.intent)
        assertEquals(listOf("t1"), outcome.commandTargets.map { it.id })
    }

    @Test fun parsesOnlineNoteOutcomeAndStripsHallucinatedIds() {
        val json = JSONObject()
            .put("schema_version", "1.0")
            .put("corrected_transcript", "می نویسم و برنامه ریزی می کنم.")
            .put("suggested_title", "گزارش هفتگی")
            .put("formatted_body", "می نویسم و برنامه ریزی می کنم.")
            .put("summary", "نوشتن گزارش هفتگی")
            .put("extracted_tasks", JSONArray()
                .put(
                    JSONObject()
                        .put("title", "نوشتن گزارش")
                        .put("due_date", "2026-12-14")
                        .put("due_time", JSONObject.NULL)
                        .put("priority", "high")
                        .put("project_id", "p1")
                        .put("section_name", "گزارش‌ها")
                )
                .put(
                    JSONObject()
                        .put("title", "کار نامعتبر")
                        .put("due_date", "invalid")
                        .put("due_time", "09:00")
                        .put("project_id", "fake-id")
                )
            )
        val req = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "smart_format",
            transcript = "می نویسم و برنامه ریزی می کنم.",
            offlineTranscript = "می نویسم و برنامه ریزی می کنم.",
            title = "",
            notebook = "",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = projects,
            sections = sections,
            prefs = mapOf("note.spacing" to "true", "automatic" to "-15"),
        )
        val parsed = HybridNoteMerger.parse(json, req, usedAudioStt = true)
        assertTrue(parsed.usedAudioStt)
        assertEquals("گزارش هفتگی", parsed.suggestedTitle)
        assertTrue(parsed.formattedBody.contains("می‌نویسم"))
        assertTrue(parsed.formattedBody.contains("برنامه‌ریزی"))
        assertEquals(2, parsed.extractedTasks.size)

        val validTask = parsed.extractedTasks[0]
        assertEquals("p1", validTask.project)
        assertEquals("s1", validTask.section)
        assertNull(validTask.time)
        assertNull(validTask.reminder)

        val sanitizedTask = parsed.extractedTasks[1]
        assertNull(sanitizedTask.project)
        assertNull(sanitizedTask.date)
        assertNull(sanitizedTask.time)
        assertNull(sanitizedTask.reminder)
    }

    @Test fun solarRecurrenceAndDateFallbackWhenCloudOmitsThem() {
        val responseJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray().put(
                JSONObject()
                    .put("client_temp_id", "1")
                    .put("title", "صورت وضعیت بزنم")
                    .put("source_span", "هرماه یکم صبح ساعت ۸ صورت وضعیت بزنم")
                    .put("confidence", 0.92)
                    .put("project", JSONObject().put("project_id", "p1").put("project_name", "کاری"))
                    .put("due_date", JSONObject.NULL)
                    .put("due_time", "08:00")
                    .put("time_hint", JSONObject.NULL)
                    .put("priority", "none")
            ))
        val raw = OnlineTaskRawResult(
            transcript = "پروژه کاری هرماه یکم صبح ساعت ۸ صورت وضعیت بزنم",
            requestJson = JSONObject(),
            responseJson = responseJson,
            usedAudioStt = false,
        )
        val outcome = HybridTaskMerger.merge(
            raw = raw,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            tasks = tasks,
            today = today,
            zone = zone,
            currentProject = null,
            defaultDay = null,
            initialSection = null,
            compact = true,
            schedulePrefs = mapOf("automatic" to "0"),
        )
        val row = outcome.suggestions.single()
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR", row.repeat)
        assertEquals(LocalDate.of(2026, 12, 22), row.date)
        assertEquals(LocalTime.of(8, 0), row.time)
        assertEquals(0, row.reminder)
    }

    @Test fun mergesSubtasksAndSectionCommands() {
        val createJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray().put(
                JSONObject()
                    .put("client_temp_id", "1")
                    .put("title", "آماده‌سازی گزارش")
                    .put("source_span", "آماده‌سازی گزارش با زیرکارهای جمع‌آوری داده و ارسال")
                    .put("confidence", 0.95)
                    .put("subtasks", JSONArray().put("جمع‌آوری داده").put("ارسال"))
            ))
        val created = HybridTaskMerger.merge(
            OnlineTaskRawResult("آماده‌سازی گزارش با زیرکارهای جمع‌آوری داده و ارسال", JSONObject(), createJson, false),
            projects, emptyList(), sections, tasks, today, zone, null, null, null, true, emptyMap()
        )
        assertEquals(listOf("جمع‌آوری داده", "ارسال"), created.suggestions.single().subtasks)

        val secJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "rename_section")
            .put("tasks", JSONArray())
            .put("command", JSONObject().put("action", "rename_section").put("target_section_id", "s1").put("new_section_name", "گزارش‌های ماهانه"))
        val secOutcome = HybridTaskMerger.merge(
            OnlineTaskRawResult("تغییر نام بخش", JSONObject(), secJson, false),
            projects, emptyList(), sections, tasks, today, zone, null, null, null, true, emptyMap()
        )
        assertEquals("rename_section", secOutcome.command?.intent)
        assertEquals(listOf("s1"), secOutcome.sectionTargets.map { it.id })
        assertEquals("گزارش‌های ماهانه", secOutcome.command?.newSectionName)
    }

    @Test fun mergesProjectScopedQueriesAndNoteFallbackEnrichment() {
        val queryJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "query_tasks")
            .put("tasks", JSONArray())
            .put("command", JSONObject()
                .put("action", "query")
                .put("period", "today")
                .put("project_id", "p1"))
        val qOutcome = HybridTaskMerger.merge(
            OnlineTaskRawResult("کارهای امروز پروژه کاری چیه", JSONObject(), queryJson, false),
            projects, emptyList(), sections, tasks, today, zone, null, null, null, true, emptyMap()
        )
        assertEquals("query_tasks", qOutcome.command?.intent)
        assertEquals("today", qOutcome.command?.queryFilter)
        assertEquals("p1", qOutcome.command?.queryProjectId)
        assertEquals(listOf("t1"), qOutcome.commandTargets.map { it.id })

        val createFallbackJson = JSONObject()
            .put("schema_version", "2.0")
            .put("intent", "create_tasks")
            .put("command", JSONObject.NULL)
            .put("tasks", JSONArray().put(
                JSONObject()
                    .put("client_temp_id", "1")
                    .put("title", "ارسال فاکتور")
                    .put("source_span", "ارسال فاکتور با تگ مالی فوری")
                    .put("confidence", 0.91)
                    .put("priority", "none")
            ))
        val cOutcome = HybridTaskMerger.merge(
            OnlineTaskRawResult("ارسال فاکتور با تگ مالی فوری", JSONObject(), createFallbackJson, false),
            projects, emptyList(), sections, tasks, today, zone, null, null, null, true, emptyMap()
        )
        val created = cOutcome.suggestions.single()
        assertEquals("urgent", created.priority)
        assertEquals(listOf("مالی"), created.tags)

        val noteJson = JSONObject()
            .put("schema_version", "1.0")
            .put("corrected_transcript", "در این جلسه تصمیم گرفتیم روی گزارش ماهانه تمرکز کنیم.")
            .put("suggested_title", JSONObject.NULL)
            .put("formatted_body", "در این جلسه تصمیم گرفتیم روی گزارش ماهانه تمرکز کنیم.\n• ارسال گزارش تا فردا")
            .put("summary", JSONObject.NULL)
            .put("extracted_tasks", JSONArray())
        val noteReq = OnlineNoteRequest(
            now = now,
            zone = zone,
            mode = "extract_tasks",
            transcript = "در این جلسه تصمیم گرفتیم روی گزارش ماهانه تمرکز کنیم.",
            offlineTranscript = "در این جلسه تصمیم گرفتیم روی گزارش ماهانه تمرکز کنیم.",
            title = "",
            notebook = "کاری",
            precedingContext = "",
            dictionary = emptyMap(),
            projects = projects,
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        val noteOutcome = HybridNoteMerger.parse(noteJson, noteReq, usedAudioStt = false)
        assertFalse(noteOutcome.suggestedTitle.isNullOrBlank())
        assertEquals(1, noteOutcome.extractedTasks.size)
        assertEquals("p1", noteOutcome.extractedTasks.single().project)
        assertEquals(today.plusDays(1), noteOutcome.extractedTasks.single().date)
    }
}
