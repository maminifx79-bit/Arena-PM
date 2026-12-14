package ir.projectmanager

import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RecurrenceTest {
    @Test fun everyOtherTuesday() {
        val first = LocalDate.of(2026,12,15)
        val rule = "FREQ=WEEKLY;INTERVAL=2;BYDAY=TU"
        assertEquals(LocalDate.of(2026,12,29), Recurrence.next(first,rule)?.first)
        assertNull(Recurrence.next(first,"$rule;COUNT=1"))
        assertNull(Recurrence.next(first,"$rule;UNTIL=20261228"))
        assertEquals("$rule;COUNT=1",Recurrence.next(first,"$rule;COUNT=2")?.second)
    }
}
