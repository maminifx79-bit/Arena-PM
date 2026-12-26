package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
import kotlin.system.measureTimeMillis
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/**
 * Multi-method high-volume simulation and capacity benchmark:
 * 20,000 tasks + 500 projects + 1,000 sections + 2,500 aliases + 2,000 alarms.
 */
class HighVolumeSimulationTest {
    private val today = LocalDate.of(2026, 12, 13)

    private data class Workspace(
        val projects: List<Project>,
        val sections: List<Section>,
        val aliases: List<Alias>,
        val tasks: List<Task>,
    )

    private fun buildWorkspace(
        projectCount: Int = 500,
        sectionsPerProject: Int = 2,
        taskCount: Int = 20_000,
    ): Workspace {
        val projects = List(projectCount) { p ->
            Project(
                id = "p$p",
                name = if (p == 0) "آسمان" else "واحد عملیات $p",
                color = p % 5,
                is_archived = p >= projectCount - 20,
            )
        }
        val sections = buildList(projectCount * sectionsPerProject) {
            for (p in 0 until projectCount) {
                for (s in 0 until sectionsPerProject) {
                    add(
                        Section(
                            id = "s_${p}_$s",
                            project_id = "p$p",
                            name = if (s == 0) "بخش مالی $p" else "اجرا $p",
                            position = s,
                            archived = (p == 1 && s == 1),
                        )
                    )
                }
            }
        }
        val aliases = buildList(projectCount * 5) {
            for (p in 0 until projectCount) {
                add(Alias(project_id = "p$p", alias = "پروژک$p", normalized_key = Persian.key("پروژک$p"), kind = "alias"))
                add(Alias(project_id = "p$p", alias = "واژه$p", normalized_key = Persian.key("واژه$p"), kind = "keyword"))
            }
        }
        val tasks = List(taskCount) { i ->
            val pid = if (i % 25 == 0) null else "p${i % (projectCount - 20)}"
            val sid = if (pid != null && i % 3 == 0) "s_${i % (projectCount - 20)}_0" else null
            val dayOffset = (i % 45) - 5
            Task(
                id = "t$i",
                project_id = pid,
                section_id = sid,
                title = when (i % 5) {
                    0 -> "بررسی قرارداد پیمانکار شماره $i"
                    1 -> "تماس با مهندس رضایی بابت فاکتور $i"
                    2 -> "ارسال گزارش هفتگی تیم $i"
                    3 -> "خرید تجهیزات اداری ردیف $i"
                    else -> "پیگیری مجوز پروژه کد $i"
                },
                description = if (i % 4 == 0) "توضیح تکمیلی پرونده $i" else "",
                due_date = if (i % 7 == 0) null else today.plusDays(dayOffset.toLong()).toString(),
                due_time = if (i % 7 == 0) null else String.format("%02d:30", 8 + (i % 10)),
                priority = when (i % 10) {
                    0 -> "urgent"
                    1, 2 -> "high"
                    3, 4, 5 -> "normal"
                    else -> "low"
                },
                is_completed = i % 9 == 0,
                deleted_at = if (i % 97 == 0) 1_700_000_000_000L else null,
            )
        }
        return Workspace(projects, sections, aliases, tasks)
    }

    @Test
    fun indexingSearchAndFilteringScaleToTwentyThousandTasksAndFiveHundredProjects() {
        val ws = buildWorkspace()
        val projMap = ws.projects.associateBy { it.id }
        val secMap = ws.sections.associateBy { it.id }

        lateinit var index: TaskIndex
        val indexMs = measureTimeMillis {
            index = TaskIndex(ws.tasks, ws.sections, showArchived = false)
        }
        lateinit var keys: List<String>
        val keysMs = measureTimeMillis {
            keys = index.searchKeys(projMap, secMap)
        }
        lateinit var found: List<Task>
        val searchMs = measureTimeMillis {
            found = index.search(keys, "فاکتور ۱۹۹۹۶")
        }
        val projectHits = index.search(keys, "واحد عملیات ۴۷۹")

        assertTrue(index.active.size > 19_000)
        assertTrue(index.open.size > 16_000)
        assertEquals(listOf("t19996"), found.map { it.id })
        assertTrue(projectHits.size >= 30)
        assertTrue(indexMs < 1500, "TaskIndex took ${indexMs}ms")
        assertTrue(keysMs < 2500, "searchKeys took ${keysMs}ms")
        assertTrue(searchMs < 250, "search took ${searchMs}ms")
        println("GOLDEN 20k scale index=${indexMs}ms keys=${keysMs}ms search=${searchMs}ms")
    }

    @Test
    fun parserVocabularyAndDuplicateIndexStayFastWithFiveHundredProjectsAndTwentyThousandTasks() {
        val ws = buildWorkspace()
        lateinit var vocab: List<Vocabulary>
        val vocabMs = measureTimeMillis {
            vocab = ProjectVocabulary.build(ws.projects, ws.aliases, ws.tasks)
        }
        lateinit var dupIndex: DuplicateIndex
        val dupMs = measureTimeMillis {
            dupIndex = DuplicateIndex(ws.tasks)
        }
        val batchInput = (1..20).joinToString(" و ") { idx ->
            val pIdx = idx * 17
            "پروژه واحد عملیات $pIdx گزارش شماره $idx فردا ساعت ۱۰ صبح بفرستم"
        }
        lateinit var parsed: List<Suggestion>
        val parseMs = measureTimeMillis {
            parsed = QuickParser.parse(
                batchInput,
                today,
                vocab,
                sections = ws.sections,
                voice = true,
                now = LocalTime.of(9, 0),
            )
        }
        val autoOk = canAutoFile(parsed, dupIndex)

        assertEquals(20, parsed.size)
        parsed.forEachIndexed { idx, suggestion ->
            assertEquals("p${(idx + 1) * 17}", suggestion.project)
        }
        assertTrue(autoOk)
        assertTrue(dupIndex.contains("p1", today.plusDays(-4).toString(), "تماس با مهندس رضایی بابت فاکتور 1"))
        assertFalse(dupIndex.contains("p1", today.plusDays(-4).toString(), "کار کاملا جدید و متمایز"))
        assertTrue(vocabMs < 3500, "ProjectVocabulary.build took ${vocabMs}ms")
        assertTrue(dupMs < 2500, "DuplicateIndex took ${dupMs}ms")
        assertTrue(parseMs < 1500, "QuickParser 20-task batch across 500 projects took ${parseMs}ms")
        println("GOLDEN 500p/20k vocab=${vocabMs}ms dup=${dupMs}ms batchParse=${parseMs}ms")
    }

    @Test
    fun localCommandMatchingAndDestinationResolutionScaleToTwentyThousandTasks() {
        val ws = buildWorkspace()
        val exactCmd = LocalCommand.parse("کار بررسی قرارداد پیمانکار شماره 19995 رو انجام دادم", today)
            ?.resolveDestination(ws.projects, ws.aliases, ws.sections)
        assertNotNull(exactCmd)
        lateinit var exactMatches: List<Task>
        val exactMs = measureTimeMillis {
            exactMatches = exactCmd!!.matches(ws.tasks, today)
        }
        assertEquals(listOf("t19995"), exactMatches.map { it.id })

        val moveCmd = LocalCommand.parse("کار ارسال گزارش هفتگی تیم 19992 رو ببر به پروژه واحد عملیات 450", today)
            ?.resolveDestination(ws.projects, ws.aliases, ws.sections)
        assertNotNull(moveCmd)
        assertEquals("p450", moveCmd!!.destinationProjectId)
        assertEquals(listOf("t19992"), moveCmd.matches(ws.tasks, today).map { it.id })

        val fuzzyCmd = LocalCommand.parse("کار تماس با مهندس رضایی بابت فکتور 19996 رو انجام دادم", today)
        assertNotNull(fuzzyCmd)
        lateinit var fuzzyMatches: List<Task>
        val fuzzyMs = measureTimeMillis {
            fuzzyMatches = fuzzyCmd!!.matches(ws.tasks, today)
        }
        assertTrue(fuzzyMatches.isNotEmpty())
        assertTrue(exactMs < 500, "Exact LocalCommand.matches took ${exactMs}ms")
        assertTrue(fuzzyMs < 2500, "Fuzzy LocalCommand.matches took ${fuzzyMs}ms")
        println("GOLDEN LocalCommand 20k exact=${exactMs}ms fuzzy=${fuzzyMs}ms")
    }

    @Test
    fun twoThousandSimultaneousAlarmsBuildAndSettleCleanly() {
        val now = 2_000_000_000_000L
        val tickets = List(2000) { i ->
            Ticket("t:$i", now - (i % 5) * 1000L, "task:$i", created = now - 500L)
        }
        lateinit var plan: AlarmPlan
        val planMs = measureTimeMillis {
            plan = AlarmPlan.build(now, tickets, emptyMap())
        }
        assertEquals(2000, plan.due.size)
        assertTrue(planMs < 500, "AlarmPlan.build(2000) took ${planMs}ms")
    }
}
