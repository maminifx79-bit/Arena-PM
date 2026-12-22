package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class NoteIntelligenceTest {
    private val today = LocalDate.of(2026, 12, 13)
    private val projects = listOf(
        Project(id = "p1", name = "کاری"),
        Project(id = "p2", name = "مالی"),
    )
    private val sections = listOf(
        Section(id = "s1", project_id = "p2", name = "حسابرسی"),
    )

    @Test fun formatsSpokenEnumeratedListsAndTopicTransitions() {
        val raw = "موضوعات جلسه اول اینکه بودجه سه ماهه بررسی بشه، دوم اینکه گزارش فروش آماده بشه، سوم اینکه با تیم فنی هماهنگ کنیم. جمع‌بندی جلسه با مدیرعامل مطرح می‌شود."
        val formatted = NoteIntelligence.structureParagraphs(NoteLanguage.spacing(raw))
        assertTrue(formatted.contains("۱) "), formatted)
        assertTrue(formatted.contains("۲) "), formatted)
        assertTrue(formatted.contains("۳) "), formatted)
        assertTrue(formatted.contains("\n\nجمع‌بندی"), formatted)
    }

    @Test fun refinesColloquialTextAndSuggestsCleanTitle() {
        val raw = "اممم امروز درباره برنامه ریزی پروژه کاری و بودجه مالی صحبت کردیم. فردا حتما گزارش فروش را ارسال کنم."
        val analysis = NoteIntelligence.analyze(
            rawBody = raw,
            title = "",
            notebookName = "کاری",
            today = today,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        assertTrue(analysis.formattedBody.contains("برنامه‌ریزی"), analysis.formattedBody)
        assertFalse(analysis.formattedBody.contains("اممم"), analysis.formattedBody)
        assertFalse(analysis.suggestedTitle.isNullOrBlank())
        assertFalse(analysis.suggestedTitle!!.startsWith("امروز"))
    }

    @Test fun summarizesLongNotesAndExtractsOnlyActionableTasks() {
        val note = """
            دیروز جلسه با تیم فروش خیلی خوب بود و درباره گزارش قبلی صحبت کردیم.
            قرار شد فردا ساعت ده صبح گزارش فصلی برای پروژه مالی بخش حسابرسی ارسال کنم.
            همچنین باید پس‌فردا با علی تماس بگیرم.
            هوا هم دیروز بارانی بود.
        """.trimIndent()
        val analysis = NoteIntelligence.analyze(
            rawBody = note,
            title = "یادداشت جلسه",
            notebookName = "",
            today = today,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            prefs = emptyMap(),
        )
        assertNull(analysis.suggestedTitle)
        assertFalse(analysis.summary.isNullOrBlank())
        val titles = analysis.extractedTasks.map { it.title }
        assertTrue(titles.any { it.contains("گزارش") }, titles.toString())
        assertTrue(titles.any { it.contains("علی") }, titles.toString())
        assertFalse(titles.any { it.contains("بارانی") || it.contains("خیلی خوب") }, titles.toString())
        val reportTask = analysis.extractedTasks.first { it.title.contains("گزارش") }
        assertEquals("p2", reportTask.project)
        assertEquals("s1", reportTask.section)
        assertEquals(LocalDate.of(2026, 12, 14), reportTask.date)
        assertEquals(LocalTime.of(10, 0), reportTask.time)
    }

    @Test fun extractsMultipleTasksFromCompoundSentenceAndPassiveAction() {
        val note = "فردا فاکتور خرید را پرداخت کنم و شنبه با سارا تماس بگیرم. ضمناً طراحی صفحه اول تا آخر هفته تکمیل بشه."
        val analysis = NoteIntelligence.analyze(
            rawBody = note,
            title = "کارهای هفته",
            notebookName = "",
            today = today,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            prefs = emptyMap(),
        )
        val titles = analysis.extractedTasks.map { it.title }
        assertTrue(titles.any { it.contains("فاکتور") }, titles.toString())
        assertTrue(titles.any { it.contains("سارا") }, titles.toString())
        assertTrue(titles.any { it.contains("طراحی") }, titles.toString())
    }

    @Test fun extractsThirdPersonMeetingMinutesAndMatchesProjectAliases() {
        val note = """
            امروز جلسه خیلی خوبی داشتیم و درباره وضعیت کلی صحبت کردیم.
            قرار است علی تا فردا گزارش فروش را برای فایننس ارسال کند و سارا با مشتری تماس بگیرد.
        """.trimIndent()
        val aliases = listOf(Alias(project_id = "p2", alias = "فایننس", normalized_key = Persian.key("فایننس"), kind = "alias"))
        val analysis = NoteIntelligence.analyze(
            rawBody = note,
            title = "صورت‌جلسه",
            notebookName = "",
            today = today,
            projects = projects,
            aliases = aliases,
            sections = sections,
            prefs = emptyMap(),
        )
        val titles = analysis.extractedTasks.map { it.title }
        assertEquals(2, analysis.extractedTasks.size, titles.toString())
        assertTrue(titles.any { it.contains("گزارش") }, titles.toString())
        assertTrue(titles.any { it.contains("سارا") }, titles.toString())
        assertEquals("p2", analysis.extractedTasks.first { it.title.contains("گزارش") }.project)
    }

    @Test fun keepsLeadingDateBeforeObligationAndExtractsActionLabels() {
        val note = """
            فردا ساعت ۱۰ صبح باید گزارش مالی را برای سارا بفرستم.
            یادآوری: پس‌فردا با بانک تماس بگیرم.
            توافق شد تا شنبه قرارداد جدید آماده شود.
        """.trimIndent()
        val analysis = NoteIntelligence.analyze(
            rawBody = note,
            title = "پیگیری‌ها",
            notebookName = "",
            today = today,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        val report = analysis.extractedTasks.firstOrNull { it.title.contains("گزارش") }
        assertNotNull(report, analysis.extractedTasks.toString())
        assertEquals(LocalDate.of(2026, 12, 14), report!!.date)
        assertEquals(LocalTime.of(10, 0), report.time)
        assertTrue(analysis.extractedTasks.any { it.title.contains("بانک") }, analysis.extractedTasks.toString())
        assertTrue(analysis.extractedTasks.any { it.title.contains("قرارداد") }, analysis.extractedTasks.toString())
    }

    @Test fun extractsBulletActionListThirdPersonDeadlineAndNotebookProjectFallback() {
        val note = """
            امروز درباره وضعیت پشتیبانی مشتریان صحبت کردیم.
            • ارسال پیش‌فاکتور تا فردا
            • تماس با وکیل
            محمد تا سه‌شنبه قرارداد جدید را آماده کند.
        """.trimIndent()
        val analysis = NoteIntelligence.analyze(
            rawBody = note,
            title = "",
            notebookName = "مالی",
            today = today,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        assertFalse(analysis.suggestedTitle.isNullOrBlank())
        assertFalse(analysis.suggestedTitle!!.startsWith("امروز"))
        val titles = analysis.extractedTasks.map { it.title }
        assertTrue(titles.any { it.contains("پیش‌فاکتور") }, titles.toString())
        assertTrue(titles.any { it.contains("وکیل") }, titles.toString())
        assertTrue(titles.any { it.contains("قرارداد") }, titles.toString())
        assertTrue(analysis.extractedTasks.all { it.project == "p2" }, analysis.extractedTasks.toString())
    }

    @Test fun extractsCommaSeparatedMeetingCommitments() {
        val note = "تصمیمات جلسه: علی گزارش فروش را تا سه‌شنبه ارسال کند، سارا فاکتورها را بررسی کند و من قرارداد را فردا امضا کنم."
        val analysis = NoteIntelligence.analyze(
            rawBody = note,
            title = "تصمیمات",
            notebookName = "",
            today = today,
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            prefs = mapOf("note.spacing" to "true"),
        )
        val titles = analysis.extractedTasks.map { it.title }
        assertTrue(titles.any { it.contains("گزارش") }, titles.toString())
        assertTrue(titles.any { it.contains("فاکتور") }, titles.toString())
        assertTrue(titles.any { it.contains("قرارداد") }, titles.toString())
    }
}
