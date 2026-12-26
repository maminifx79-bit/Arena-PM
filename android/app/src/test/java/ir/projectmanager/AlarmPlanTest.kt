package ir.projectmanager

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AlarmPlanTest {
    private val now = 2_000_000_000_000L
    @Test fun oneWakeHandlesTenThousandRowsAndSimultaneousAlerts() {
        val rows = (1..10000).map { Ticket("t:$it",now + it*1000,"task:$it") } + Ticket("n:1",now+1000,"n:1")
        val initial = AlarmPlan.build(now,rows.reversed(),emptyMap())
        assertEquals(now+1000,initial.next)
        assertEquals(10001,initial.armed.size)
        val awake = AlarmPlan.build(now+1000,rows,initial.armed)
        assertEquals(setOf("n:1","t:1"),awake.due.map { it.key }.toSet())
        assertEquals(now+2000,awake.next)
        println("GOLDEN single wake for 10001 reminders, simultaneous task and note")
    }

    @Test fun immediatelyDueWriteDoesNotWaitForTheFirstObserver() {
        val ticket = Ticket("first",now-10,"task",now-250)
        assertEquals(listOf(ticket),AlarmPlan.build(now,listOf(ticket),emptyMap()).due)
        assertTrue(AlarmPlan.build(now,listOf(ticket),mapOf(ticket.key to -ticket.at)).due.isEmpty())
        assertTrue(AlarmPlan.build(now,listOf(ticket.copy(created=now-90_000)),emptyMap()).due.isEmpty())
    }

    @Test fun sameMinuteNoteAndNegativeOffsetRemindersFireInsteadOfDropping() {
        val noteDue = Ticket("n:42", now - 20_000L, "n:42", created = now - 5_000L)
        val negativeOffsetTask = Ticket("t:99", now - 45_000L, "task:99", created = now - 10_000L)
        val plan = AlarmPlan.build(now, listOf(noteDue, negativeOffsetTask), emptyMap())
        assertEquals(listOf("t:99", "n:42"), plan.due.map { it.key })
        assertEquals(mapOf("t:99" to negativeOffsetTask.at, "n:42" to noteDue.at), plan.armed)
    }

    @Test fun simultaneousBurstPreservesAllTicketsAcrossPartialDelivery() {
        val burst = (1..24).map { Ticket("t:$it", now - it * 10L, "task:$it", created = now - 1000L) }
        val firstPass = AlarmPlan.build(now, burst, emptyMap())
        assertEquals(24, firstPass.due.size)
        // Simulate 16 sent and 8 still pending in the next pass
        val afterFirst16 = firstPass.armed.toMutableMap()
        firstPass.due.take(16).forEach { afterFirst16[it.key] = -it.at }
        val secondPass = AlarmPlan.build(now + 2500L, burst, afterFirst16)
        assertEquals(8, secondPass.due.size)
        assertEquals(firstPass.due.drop(16).map { it.key }, secondPass.due.map { it.key })
    }
    @Test fun recoveryOnlyForPreviouslyArmedUnsentAlerts() {
        val rows = listOf(Ticket("old",now-AlarmPlan.GRACE-1,"old"),Ticket("first",now-5000,"task"),
            Ticket("last",now-4000,"task"),Ticket("sent",now-1000,"sent"),Ticket("early",now+1000,"early"))
        assertTrue(AlarmPlan.build(now,rows,emptyMap()).due.isEmpty())
        val armed = rows.associate { it.key to it.at } + ("sent" to -(now-1000))
        val retry = AlarmPlan.build(now,rows,armed)
        assertEquals(listOf("first","last"),retry.due.map { it.key })
        assertEquals(setOf("first","last","early"),retry.armed.keys)
        assertEquals(retry,AlarmPlan.build(now,rows,retry.armed))
        assertTrue(AlarmPlan.build(now+2000,rows.dropLast(1),mapOf("last" to -rows[2].at)).due.isEmpty())
        assertNull(AlarmPlan.build(now,emptyList(),armed).next)
    }
}
