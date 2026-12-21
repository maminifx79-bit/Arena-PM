package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LocalCommandTest {
    private val today = LocalDate.of(2026, 12, 13)
    private val zone = ZoneId.of("Asia/Tehran")
    private val projects = listOf(
        Project(id = "p1", name = "کاری"),
        Project(id = "p2", name = "مالی"),
        Project(id = "p3", name = "بازاریابی", is_archived = true),
    )
    private val sections = listOf(
        Section(id = "s1", project_id = "p2", name = "حسابرسی"),
        Section(id = "s2", project_id = "p1", name = "فوری"),
    )
    private val tasks = listOf(
        Task(id = "t1", title = "ارسال گزارش فروش", project_id = "p1"),
        Task(id = "t2", title = "تماس با علی", project_id = "p1", is_completed = true),
        Task(id = "t3", title = "پرداخت فاکتور برق", project_id = "p2"),
    )

    @Test fun richTaskEditMoveCopyReopenAndCompoundParsing() {
        val rename = LocalCommand.parse("اسم کار ارسال گزارش فروش رو عوض کن به گزارش فصلی", today)!!
        assertEquals("update_task", rename.intent)
        assertEquals("گزارش فصلی", rename.newTitle)
        assertEquals(listOf("t1"), rename.matches(tasks).map { it.id })

        val desc = LocalCommand.parse("توضیحات کار ارسال گزارش فروش رو بذار بررسی ارقام سه‌ماهه", today)!!
        assertEquals("update_task", desc.intent)
        assertEquals("بررسی ارقام سه‌ماهه", desc.newDescription)

        val moveProj = LocalCommand.parse("کار ارسال گزارش فروش رو ببر به پروژه مالی سکشن حسابرسی", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("update_task", moveProj.intent)
        assertEquals("p2", moveProj.destinationProjectId)
        assertEquals("s1", moveProj.destinationSectionId)

        val moveInbox = LocalCommand.parse("کار پرداخت فاکتور برق رو ببر به ورودی", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertTrue(moveInbox.clearProject)
        assertNull(moveInbox.destinationProjectId)

        val copy = LocalCommand.parse("از کار ارسال گزارش فروش کپی بگیر توی پروژه مالی", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("copy_task", copy.intent)
        assertEquals("p2", copy.destinationProjectId)
        assertEquals(listOf("t1"), copy.matches(tasks).map { it.id })

        val reopen = LocalCommand.parse("کار تماس با علی رو باز کن", today)!!
        assertEquals("reopen_task", reopen.intent)
        assertEquals(listOf("t2"), reopen.matches(tasks).map { it.id })

        val clearTime = LocalCommand.parse("ساعت کار ارسال گزارش فروش رو حذف کن", today)!!
        assertTrue(clearTime.clearTime)

        val compound = LocalCommand.parse(
            "کار ارسال گزارش فروش رو ببر به پروژه مالی و تاریخش رو بذار دوشنبه ساعت ده صبح و اولویتش رو فوری کن",
            today
        )!!.resolveDestination(projects, emptyList(), sections)
        assertEquals("update_task", compound.intent)
        assertEquals("p2", compound.destinationProjectId)
        assertEquals(LocalDate.of(2026, 12, 14), compound.date)
        assertEquals(LocalTime.of(10, 0), compound.time)
        assertEquals("urgent", compound.priority)
    }

    @Test fun fuzzyMatchingHandlesVoiceMisspellings() {
        val cmd = LocalCommand.parse("کار ارسال گزارس فروس رو حذف کن", today)!!
        assertEquals(listOf("t1"), cmd.matches(tasks).map { it.id })
    }

    @Test fun projectLifecycleCommandsAndTaskCreationGuard() {
        val create = LocalCommand.parse("یه پروژه جدید به نام تبلیغات بساز", today)!!
        assertEquals("create_project", create.intent)
        assertEquals("تبلیغات", create.newProjectName)

        val rename = LocalCommand.parse("اسم پروژه کاری رو عوض کن به عملیات", today)!!
        assertEquals("rename_project", rename.intent)
        assertEquals("عملیات", rename.newProjectName)
        assertEquals(listOf("p1"), rename.matchesProjects(projects).map { it.id })

        val archive = LocalCommand.parse("پروژه مالی رو بایگانی کن", today)!!
        assertEquals("archive_project", archive.intent)
        assertEquals(listOf("p2"), archive.matchesProjects(projects).map { it.id })

        val unarchive = LocalCommand.parse("پروژه بازاریابی رو از بایگانی دربیار", today)!!
        assertEquals("unarchive_project", unarchive.intent)
        assertEquals(listOf("p3"), unarchive.matchesProjects(projects).map { it.id })

        val deleteKeep = LocalCommand.parse("پروژه مالی رو حذف کن", today)!!
        assertEquals("delete_project", deleteKeep.intent)
        assertTrue(deleteKeep.keepTasksOnDelete)

        val deleteAll = LocalCommand.parse("پروژه مالی رو با کارهاش حذف کن", today)!!
        assertEquals("delete_project", deleteAll.intent)
        assertFalse(deleteAll.keepTasksOnDelete)

        // Combined project creation + task spoken together must still parse as task creation
        assertNull(LocalCommand.parse("پروژه جدید به اسم ساحل بساز و برای اون پروژه فردا با سارا تماس بگیرم", today))
    }

    @Test fun pausesInsideSingleTaskDoNotSplitWithoutExplicitCue() {
        val vocab = ProjectVocabulary.build(projects, emptyList(), emptyList())
        val pausedSingle = "با علی تماس بگیرم\nدرباره قرارداد پروژه\nفردا ساعت ده صبح\nاولویت فوری"
        val singleRows = QuickParser.parse(pausedSingle, today, vocab, voice = true)
        assertEquals(1, singleRows.size, singleRows.toString())
        assertEquals("urgent", singleRows.single().priority)
        assertEquals(LocalTime.of(10, 0), singleRows.single().time)

        val pausedDetails = "گزارش فروش رو آماده کنم\nبرای پروژه مالی\nو ساعت چهار عصر بفرستم"
        val detailRows = QuickParser.parse(pausedDetails, today, vocab, voice = true)
        assertEquals(1, detailRows.size, detailRows.toString())
        assertEquals("p2", detailRows.single().project)

        val explicitSplit = "گزارش فروش رو آماده کنم\nبعدش\nشیر بخرم\nکار بعدی\nبا سارا تماس بگیرم"
        val multiRows = QuickParser.parse(explicitSplit, today, vocab, voice = true)
        assertEquals(3, multiRows.size, multiRows.toString())
    }

    @Test fun adaptivePatternsAndOnlineToOfflineLearning() = runBlocking {
        val client = OnlineClient { OnlineHttpResponse(404, "{}") }
        val req = OnlineTaskRequest(
            now = ZonedDateTime.of(today, LocalTime.of(10, 0), zone),
            zone = zone,
            transcript = "کار ارسال گزاراش فروش رو ببر به پروژ مالی",
            offlineTranscript = "کار ارسال گزاراش فروش رو ببر به پروژ مالی",
            offlineAlternatives = listOf("کار ارسال گزارش فروش رو ببر به پروژه مالی"),
            projects = projects,
            aliases = emptyList(),
            sections = sections,
            openTasks = tasks,
            schedulePrefs = emptyMap(),
        )
        val out = client.analyzeTasksAuto(config = null, req = req, wav = null)
        assertNotNull(out.command)
        assertEquals("update_task", out.command?.intent)
        assertEquals("p2", out.command?.destinationProjectId)
        assertEquals(listOf("t1"), out.commandTargets.map { it.id })

        // Distill alignment + pattern into AdaptiveMemory and verify offline mode applies them directly
        val (learnedWords, pairs) = AdaptiveMemory.learnFromAlignment("", req.offlineTranscript, out.transcript)
        assertTrue(pairs.isNotEmpty())
        val learnedPatterns = AdaptiveMemory.learnPattern("", "پروژه مالیه", "پروژه مالی")
        val prefs = mapOf(AdaptiveMemory.KEY_WORDS to learnedWords, AdaptiveMemory.KEY_PATTERNS to learnedPatterns)
        val offlineFixed = AdaptiveMemory.applyAll("کار ارسال گزاراش فروش رو ببر به پروژه مالیه", prefs)
        val offlineCmd = LocalCommand.parse(offlineFixed, today)!!.resolveDestination(projects, emptyList(), sections)
        assertEquals("p2", offlineCmd.destinationProjectId)
        assertEquals(listOf("t1"), offlineCmd.matches(tasks).map { it.id })
    }

    @Test fun voiceContractAndHybridMergerSupportExpandedCommands() {
        val request = JSONObject(
            """{
              "projects":[{"id":"p1","name":"کاری"},{"id":"p2","name":"مالی"}],
              "archived_projects":[{"id":"p3","name":"بازاریابی"}],
              "open_tasks_for_commands":[{"id":"t1","title":"ارسال گزارش فروش"}],
              "completed_tasks_for_commands":[{"id":"t2","title":"تماس با علی"}]
            }"""
        )
        val copyResp = JSONObject(
            """{"schema_version":"2.0","intent":"copy_task","tasks":[],"command":{"action":"copy","target_task_id":"t1","changes":{"project_id":"p2","section_name":"حسابرسی","priority":"high"}}}"""
        )
        VoiceContract.verify(copyResp, request)
        val mergedCopy = HybridTaskMerger.merge(
            raw = OnlineTaskRawResult("کپی", request, copyResp, false),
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
            schedulePrefs = emptyMap(),
        )
        assertEquals("copy_task", mergedCopy.command?.intent)
        assertEquals("p2", mergedCopy.command?.destinationProjectId)
        assertEquals("s1", mergedCopy.command?.destinationSectionId)
        assertEquals("high", mergedCopy.command?.priority)

        val projResp = JSONObject(
            """{"schema_version":"2.0","intent":"unarchive_project","tasks":[],"command":{"action":"unarchive_project","target_project_id":"p3"}}"""
        )
        VoiceContract.verify(projResp, request)
        val mergedProj = HybridTaskMerger.merge(
            raw = OnlineTaskRawResult("بازیابی", request, projResp, false),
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
            schedulePrefs = emptyMap(),
        )
        assertEquals("unarchive_project", mergedProj.command?.intent)
        assertEquals(listOf("p3"), mergedProj.projectTargets.map { it.id })
    }

    @Test fun taskMarkerPreventsProjectDeletionAndSupportsSolarDatesInCommands() {
        val guarded = LocalCommand.parse("پروژه اراضی کار صورت وضعیت رو حذف کن", today)
        assertNotEquals("delete_project", guarded?.intent)

        val querySolar = LocalCommand.parse("۱ دی چه کارهایی دارم", today)!!
        assertEquals("query_tasks", querySolar.intent)
        assertEquals(LocalDate.of(2026, 12, 22), querySolar.date)

        val rescheduleSolar = LocalCommand.parse("موعد کار ارسال گزارش فروش رو بنداز یکم دی ساعت ۱۰ صبح", today)!!
        assertEquals("update_task", rescheduleSolar.intent)
        assertEquals(LocalDate.of(2026, 12, 22), rescheduleSolar.date)
        assertEquals(LocalTime.of(10, 0), rescheduleSolar.time)
    }

    @Test fun extendedTaskProjectSectionAndTrashCommands() {
        val statusCmd = LocalCommand.parse("وضعیت کار ارسال گزارش فروش رو بذار روی در حال انجام", today)!!
        assertEquals("update_task", statusCmd.intent)
        assertEquals("IN_PROGRESS", statusCmd.newStatus)
        assertEquals(listOf("t1"), statusCmd.matches(tasks, today).map { it.id })

        val repeatCmd = LocalCommand.parse("تکرار کار پرداخت فاکتور برق رو بذار هر ماه یکم", today)!!
        assertEquals("update_task", repeatCmd.intent)
        assertEquals("FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR", repeatCmd.newRepeat)

        val snoozeCmd = LocalCommand.parse("یادآور کار ارسال گزارش فروش رو ۱۵ دقیقه عقب بنداز", today)!!
        assertEquals("update_task", snoozeCmd.intent)
        assertEquals(15, snoozeCmd.snoozeMinutes)

        val tagCmd = LocalCommand.parse("به کار ارسال گزارش فروش برچسب فوری و مالی اضافه کن", today)!!
        assertEquals("update_task", tagCmd.intent)
        assertEquals(listOf("فوری", "مالی"), tagCmd.addTags)

        val subAdd = LocalCommand.parse("به کار ارسال گزارش فروش زیرکارهای بررسی ارقام و امضا اضافه کن", today)!!
        assertEquals("update_task", subAdd.intent)
        assertEquals(listOf("بررسی ارقام", "امضا"), subAdd.addSubtasks)

        val subDone = LocalCommand.parse("زیرکار امضا از کار ارسال گزارش فروش رو تیک بزن", today)!!
        assertEquals("update_task", subDone.intent)
        assertEquals("امضا", subDone.completeSubtask)

        val shiftCmd = LocalCommand.parse("کار ارسال گزارش فروش رو ۲ روز بنداز عقب", today)!!
        assertEquals("update_task", shiftCmd.intent)
        assertEquals(2, shiftCmd.shiftDays)

        val bareCompound = LocalCommand.parse("ارسال گزارش فروش رو ببر به پروژه مالی و اولویتش رو فوری کن", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("update_task", bareCompound.intent)
        assertEquals("p2", bareCompound.destinationProjectId)
        assertEquals("urgent", bareCompound.priority)

        val projColor = LocalCommand.parse("رنگ پروژه کاری رو بذار آبی", today)!!
        assertEquals("update_project", projColor.intent)
        assertEquals(3, projColor.projectColor)
        assertEquals(listOf("p1"), projColor.matchesProjects(projects).map { it.id })

        val projMoveDelete = LocalCommand.parse("پروژه کاری رو حذف کن و کارهاش رو ببر به پروژه مالی", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("delete_project", projMoveDelete.intent)
        assertEquals("p2", projMoveDelete.deleteProjectMoveToId)

        val createSec = LocalCommand.parse("توی پروژه کاری سکشن پیگیری بساز", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("create_section", createSec.intent)
        assertEquals("پیگیری", createSec.newSectionName)
        assertEquals("p1", createSec.sectionProjectId)

        val renameSec = LocalCommand.parse("اسم سکشن حسابرسی رو عوض کن به ممیزی", today)!!
        assertEquals("rename_section", renameSec.intent)
        assertEquals("ممیزی", renameSec.newSectionName)
        assertEquals(listOf("s1"), renameSec.matchesSections(sections, projects).map { it.id })

        val archiveSec = LocalCommand.parse("سکشن فوری رو بایگانی کن", today)!!
        assertEquals("archive_section", archiveSec.intent)
        assertEquals(listOf("s2"), archiveSec.matchesSections(sections, projects).map { it.id })

        val trashedList = tasks + Task(id = "t4", title = "قرارداد قدیمی", deleted_at = 1000L)
        val restoreCmd = LocalCommand.parse("کار قرارداد قدیمی رو از سطل برگردون", today)!!
        assertEquals("restore_task", restoreCmd.intent)
        assertEquals(listOf("t4"), restoreCmd.matches(trashedList, today).map { it.id })

        val emptyTrashCmd = LocalCommand.parse("سطل بازیابی رو خالی کن", today)!!
        assertEquals("empty_trash", emptyTrashCmd.intent)

        val queryOverdue = LocalCommand.parse("کارهای عقب افتاده رو نشون بده", today)!!
        assertEquals("query_tasks", queryOverdue.intent)
        assertEquals("overdue", queryOverdue.queryFilter)
    }

    @Test fun weekQueryPoliteWrapperAndStopwordTargetMatching() {
        val weekTasks = listOf(
            Task(id = "w1", title = "گزارش هفتگی", due_date = "2026-12-15"),
            Task(id = "w2", title = "جلسه ماهانه", due_date = "2026-12-28"),
        )
        val q1 = LocalCommand.parse("کارهای این هفته چیه", today)!!
        assertEquals("query_tasks", q1.intent)
        assertEquals("week", q1.queryFilter)
        assertEquals(listOf("w1"), q1.matches(weekTasks, today).map { it.id })

        val q2 = LocalCommand.parse("بی‌زحمت این هفته چه کارهایی دارم لطفاً", today)!!
        assertEquals("query_tasks", q2.intent)
        assertEquals("week", q2.queryFilter)
        assertEquals(listOf("w1"), q2.matches(weekTasks, today).map { it.id })

        val politeDone = LocalCommand.parse("بی‌زحمت کار ارسال گزارش فروش رو تیک بزن ممنون", today)!!
        assertEquals("complete_task", politeDone.intent)
        assertEquals(listOf("t1"), politeDone.matches(tasks, today).map { it.id })
        val politeDel = LocalCommand.parse("بی‌زحمت کار ارسال گزارش فروش رو حذف کن لطفاً", today)!!
        assertEquals("delete_task", politeDel.intent)
        assertEquals(listOf("t1"), politeDel.matches(tasks, today).map { it.id })
        assertNull(LocalCommand.parse("بی‌زحمت کار ارسال گزارش فروش خیلی مهمه ممنون", today))
    }

    @Test fun combinedProjectFilterQueriesAndNaturalPriorityIncrements() {
        val proj = Project(id = "p1", name = "کاری")
        val otherProj = Project(id = "p2", name = "شخصی")
        val scopedTasks = listOf(
            Task(id = "a1", title = "ارسال فاکتور", project_id = "p1", priority = "urgent", due_date = "2026-12-13"),
            Task(id = "a2", title = "مرور کد", project_id = "p1", priority = "normal", due_date = "2026-12-14"),
            Task(id = "a3", title = "خرید دارو", project_id = "p2", priority = "urgent", due_date = "2026-12-13"),
        )

        val urgentWork = LocalCommand.parse("کارهای فوری پروژه کاری چیه؟", today)!!
            .resolveDestination(listOf(proj, otherProj), emptyList(), emptyList())
        assertEquals("query_tasks", urgentWork.intent)
        assertEquals("urgent", urgentWork.queryFilter)
        assertEquals("p1", urgentWork.queryProjectId)
        assertEquals(listOf("a1"), urgentWork.matches(scopedTasks, today).map { it.id })

        val todayPersonal = LocalCommand.parse("کارهای امروز پروژه شخصی رو نشون بده", today)!!
            .resolveDestination(listOf(proj, otherProj), emptyList(), emptyList())
        assertEquals("query_tasks", todayPersonal.intent)
        assertEquals("today", todayPersonal.queryFilter)
        assertEquals("p2", todayPersonal.queryProjectId)
        assertEquals(listOf("a3"), todayPersonal.matches(scopedTasks, today).map { it.id })

        val raisePrio = LocalCommand.parse("اولویت کار ارسال فاکتور رو بالا ببر", today)!!
        assertEquals("update_priority", raisePrio.intent)
        assertEquals("high", raisePrio.priority)
        assertEquals(listOf("a1"), raisePrio.matches(scopedTasks, today).map { it.id })

        val lowerPrio = LocalCommand.parse("اولویت مرور کد رو کم کن", today)!!
        assertEquals("update_priority", lowerPrio.intent)
        assertEquals("low", lowerPrio.priority)

        val makeMoreUrgent = LocalCommand.parse("کار ارسال فاکتور رو فوری‌تر کن", today)!!
        assertEquals("update_priority", makeMoreUrgent.intent)
        assertEquals("urgent", makeMoreUrgent.priority)
    }

    @Test fun flexibleConversationalCommandsAndMultiTaskGuard() {
        val compFlex = LocalCommand.parse("سلام، ببین اون کار ارسال گزارش فروش که دیروز ثبت کردم رو تیکش رو بزن لطفاً", today)!!
        assertEquals("complete_task", compFlex.intent)
        assertEquals(listOf("t1"), compFlex.matches(tasks, today).map { it.id })

        val delFlex = LocalCommand.parse("اگه میشه کار پرداخت فاکتور برق رو دیگه لازم نیست کنسلش کن", today)!!
        assertEquals("delete_task", delFlex.intent)
        assertEquals(listOf("t3"), delFlex.matches(tasks, today).map { it.id })

        val moveFlex = LocalCommand.parse("کار ارسال گزارش فروش رو تاریخش رو بنداز پس‌فردا ساعت ۵ عصر", today)!!
        assertEquals("update_task", moveFlex.intent)
        assertEquals(today.plusDays(2), moveFlex.date)
        assertEquals(LocalTime.of(17, 0), moveFlex.time)
        assertEquals(listOf("t1"), moveFlex.matches(tasks, today).map { it.id })

        val shiftFlex = LocalCommand.parse("موعد کار پرداخت فاکتور برق رو دو روز عقب بنداز", today)!!
        assertEquals("update_task", shiftFlex.intent)
        assertEquals(2, shiftFlex.shiftDays)
        assertEquals(listOf("t3"), shiftFlex.matches(tasks, today).map { it.id })

        val queryProjFlex = LocalCommand.parse("بگو ببینم توی پروژه مالی چه کارایی مونده؟", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("query_tasks", queryProjFlex.intent)
        assertEquals("p2", queryProjFlex.queryProjectId)
        assertEquals(listOf("t3"), queryProjFlex.matches(tasks, today).map { it.id })

        val queryOverdueFlex = LocalCommand.parse("کارای عقب‌افتاده چیا هستن؟", today)!!
        assertEquals("query_tasks", queryOverdueFlex.intent)
        assertEquals("overdue", queryOverdueFlex.queryFilter)

        // Multi-task creation must remain task creation, not a command
        assertNull(LocalCommand.parse("سلام فردا شیر بخرم بعدش با علی تماس بگیرم", today))
        assertNull(LocalCommand.parse("به علی زنگ بزن و بگو فایل رو بفرسته", today))
    }

    @Test fun colloquialCliticsAndCommandsWithoutLiteralTaskWord() {
        val dateShift = LocalCommand.parse("ارسال گزارش فروش تاریخشو بنداز فردا", today)!!
        assertEquals("update_task", dateShift.intent)
        assertEquals(today.plusDays(1), dateShift.date)
        assertEquals(listOf("t1"), dateShift.matches(tasks, today).map { it.id })

        val timeShift = LocalCommand.parse("پرداخت فاکتور برق ساعتشو بکن ۵ عصر", today)!!
        assertEquals("update_task", timeShift.intent)
        assertEquals(LocalTime.of(17, 0), timeShift.time)
        assertEquals(listOf("t3"), timeShift.matches(tasks, today).map { it.id })

        val prioRaise = LocalCommand.parse("ارسال گزارش فروش اولویتشو بکن فوری", today)!!
        assertEquals("update_priority", prioRaise.intent)
        assertEquals("urgent", prioRaise.priority)
        assertEquals(listOf("t1"), prioRaise.matches(tasks, today).map { it.id })

        val closeVerb = LocalCommand.parse("فاکتور برق رو ببند", today)!!
        assertEquals("complete_task", closeVerb.intent)
        assertEquals(listOf("t3"), closeVerb.matches(tasks, today).map { it.id })

        val finishClitic = LocalCommand.parse("ارسال گزارش فروش رو تمومش کن", today)!!
        assertEquals("complete_task", finishClitic.intent)
        assertEquals(listOf("t1"), finishClitic.matches(tasks, today).map { it.id })

        val delNatural = LocalCommand.parse("پرداخت فاکتور برق رو دیگه نمیخوام حذفش کن", today)!!
        assertEquals("delete_task", delNatural.intent)
        assertEquals(listOf("t3"), delNatural.matches(tasks, today).map { it.id })

        val queryPlan = LocalCommand.parse("برنامم چیه", today)!!
        assertEquals("query_tasks", queryPlan.intent)
        assertEquals("today", queryPlan.queryFilter)

        val queryProj = LocalCommand.parse("کارام توی پروژه مالی چیاست", today)!!
            .resolveDestination(projects, emptyList(), sections)
        assertEquals("query_tasks", queryProj.intent)
        assertEquals("p2", queryProj.queryProjectId)

        // Creation phrases with dates/meetings must NOT be hijacked into updates
        assertNull(LocalCommand.parse("فردا ساعت ۴ عصر با دکتر قرار بذار", today))
        assertNull(LocalCommand.parse("پنج‌شنبه جلسه بذار با تیم فروش", today))
    }
}
