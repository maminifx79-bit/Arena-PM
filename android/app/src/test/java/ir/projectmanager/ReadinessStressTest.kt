package ir.projectmanager

import java.time.LocalDate
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class ReadinessStressTest {
    @Test fun longRepetitionsStayWithinTheInputLimitWithoutPhantomTasks() {
        val day = LocalDate.of(2026,12,13)
        assertEquals("",SpeechText.taskSegment("ما ".repeat(3000)))
        assertEquals("نه",SpeechText.clean("نه ".repeat(3000),true))
        assertEquals("ساعت نه نه",SpeechText.clean("ساعت نه نه",true))
        assertEquals("بار باران",SpeechText.clean("بار بار باران",true))
        assertEquals("ما",SpeechText.clean("ما",false))
        assertTrue(QuickParser.parse("و ".repeat(4500),day,emptyList()).isEmpty())
        val action = "گزارش بنویسم"
        for (noise in listOf("خب ".repeat(2900),"حالا ".repeat(1750))) {
            assertEquals(action,QuickParser.parse(noise+action,day,emptyList()).single().title)
        }
        assertEquals(action,QuickParser.parse(action+" و".repeat(4400),day,emptyList()).single().title)
        val joined = List(1100) { "مداد" }.joinToString(" و ")
        assertEquals(joined,QuickParser.parse(joined,day,emptyList(),compact=false).single().title)
    }

    @Test fun fullSolarRangeAndSeriesBoundaries() {
        var day = SolarDate(1300,1,1).iso()
        val end = SolarDate(1499,12,1).nextMonth()
        var count = 0
        while (day < end) {
            assertEquals(day,SolarDate.from(day).iso())
            assertTrue(SolarDate.supports(day))
            day = day.plusDays(1)
            count++
        }
        assertFalse(SolarDate.supports(end))
        assertEquals(end.toString(),end.displayDate())
        assertNull(Recurrence.next(end.minusDays(1),"FREQ=DAILY"))
        val leap = LocalDate.of(2024,2,29)
        assertEquals(LocalDate.of(2028,2,29),Recurrence.next(leap,"FREQ=YEARLY")?.first)
        assertEquals(leap.plusDays(3),Recurrence.next(leap,"FREQ=DAILY;INTERVAL=3")?.first)
        assertEquals(leap.plusWeeks(3),Recurrence.next(leap,"FREQ=WEEKLY;BYDAY=TH;INTERVAL=3")?.first)
        assertEquals(leap.plusMonths(2),Recurrence.next(leap,"FREQ=MONTHLY;INTERVAL=2;BYMONTHDAY=29")?.first)
        assertNull(Recurrence.next(leap,"FREQ=MONTHLY;INTERVAL=12;BYMONTHDAY=31"))
        assertNull(Recurrence.next(leap,"FREQ=YEARLY;INTERVAL=0"))
        println("GOLDEN solar round trips=$count and recurrence edges")
    }

    @Test fun deterministicAlarmRecovery() {
        val random = Random(10519)
        val now = 2_000_000_000_000L
        repeat(2000) { batch ->
            val tickets = List(100) { i -> Ticket("$batch:$i",now+random.nextLong(-100000000L,100000000L),"owner:${i/4}") }
            val previous = tickets.associate { it.key to when(random.nextInt(4)) {
                0 -> -it.at
                1 -> it.at+1
                else -> it.at
            } }
            val plan = AlarmPlan.build(now,tickets,previous)
            val recoverable = tickets.filter { it.at in (now-AlarmPlan.GRACE)..now && previous[it.key]==it.at }
            val expected = recoverable.groupBy { it.owner }.values.map { rows -> rows.maxBy { it.at } }
            assertEquals(expected.toSet(),plan.due.toSet())
            assertEquals(expected.size,plan.due.size)
            val future = tickets.filter { it.at > now && previous[it.key]!=-it.at }
            assertEquals(future.minOfOrNull { it.at },plan.next)
            assertEquals((future+expected).associate { it.key to it.at },plan.armed)
            val sent = plan.armed + plan.due.associate { it.key to -it.at }
            assertTrue(AlarmPlan.build(now,tickets,sent).due.isEmpty())
        }
        println("GOLDEN 200000 synthetic alarm tickets across 2000 recovery cycles")
    }

    @Test fun thirtySpokenTasksAcrossSixDestinations() {
        val names = listOf("کاری","خانه","خرید","شخصی","آبی","سبز")
        val projects = names.map { Vocabulary(it,listOf(it)) }
        val random = Random(902)
        val separators = listOf(" و "," بعدش ","، ","\nما\n"," ")
        repeat(100) {
            val owners = List(30) { names.random(random) }
            val words = owners.mapIndexed { i,name -> "پروژه $name گزارش ${i+1} بفرستم" }
            val text = words.joinToString(separators[it%separators.size])
            val rows = QuickParser.parse(text,LocalDate.of(2026,12,13),projects,voice=true)
            assertEquals(owners,rows.map { row -> row.project })
            assertTrue(canAutoFile(rows,emptyList()))
            assertFalse(canAutoFile(rows + rows.first().copy(title="extra"),emptyList()))
        }
        println("GOLDEN 3000 routed tasks in 100 full batches")
    }
}
