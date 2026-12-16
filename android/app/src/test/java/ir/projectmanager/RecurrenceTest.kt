package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime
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

    @Test fun solarMonthlyAndYearlyRecurrenceAcrossMonthLengthsAndLeapYears() {
        // 1 Dey 1405 -> 1 Bahman -> 1 Esfand -> 1 Farvardin 1406
        val monthlyFirst = "FREQ=MONTHLY;BYMONTHDAY=1;X-CAL=SOLAR"
        val dey1 = LocalDate.of(2026, 12, 22)
        val bahman1 = Recurrence.next(dey1, monthlyFirst)!!
        assertEquals(LocalDate.of(2027, 1, 21), bahman1.first)
        val esfand1 = Recurrence.next(bahman1.first, bahman1.second)!!
        assertEquals(LocalDate.of(2027, 2, 20), esfand1.first)
        val farvardin1 = Recurrence.next(esfand1.first, esfand1.second)!!
        assertEquals(LocalDate.of(2027, 3, 21), farvardin1.first)

        // Last day of Solar month (-1): 30 Azar -> 30 Dey -> 30 Bahman -> 29 Esfand 1405 -> 31 Farvardin 1406
        val monthlyLast = "FREQ=MONTHLY;BYMONTHDAY=-1;X-CAL=SOLAR"
        val azar30 = LocalDate.of(2026, 12, 21)
        val dey30 = Recurrence.next(azar30, monthlyLast)!!
        assertEquals(LocalDate.of(2026, 12, 21).plusDays(30), dey30.first) // 1405/10/30 = 2027-01-20
        val bahman30 = Recurrence.next(dey30.first, dey30.second)!!
        assertEquals(LocalDate.of(2027, 2, 19), bahman30.first)
        val esfand29 = Recurrence.next(bahman30.first, bahman30.second)!!
        assertEquals(LocalDate.of(2027, 3, 20), esfand29.first)
        val farvardin31 = Recurrence.next(esfand29.first, esfand29.second)!!
        assertEquals(LocalDate.of(2027, 4, 20), farvardin31.first)

        // Day 30 in non-leap 1405 skips Esfand (29 days) and lands on 30 Farvardin 1406
        val monthly30 = "FREQ=MONTHLY;BYMONTHDAY=30;X-CAL=SOLAR"
        assertEquals(LocalDate.of(2027, 4, 19), Recurrence.next(LocalDate.of(2027, 2, 19), monthly30)?.first)

        // Day 31 skips months 7..12 and lands on 31 Farvardin 1406
        val monthly31 = "FREQ=MONTHLY;BYMONTHDAY=31;X-CAL=SOLAR"
        assertEquals(LocalDate.of(2027, 4, 20), Recurrence.next(LocalDate.of(2026, 9, 22), monthly31)?.first)

        // Quarterly (INTERVAL=3) Solar 1st: 1 Dey 1405 -> 1 Farvardin 1406
        val quarterlyFirst = "FREQ=MONTHLY;INTERVAL=3;BYMONTHDAY=1;X-CAL=SOLAR"
        assertEquals(LocalDate.of(2027, 3, 21), Recurrence.next(dey1, quarterlyFirst)?.first)

        // Yearly Solar on 30 Esfand 1403 (leap) skips non-leap years until next leap year
        val yearlyLeap = Recurrence.next(LocalDate.of(2025, 3, 20), "FREQ=YEARLY;X-CAL=SOLAR")!!
        assertEquals(12, SolarDate.from(yearlyLeap.first).month)
        assertEquals(30, SolarDate.from(yearlyLeap.first).day)

        // firstOnOrAfter computes upcoming Solar 1st from today (22 Azar 1405 -> 1 Dey 1405)
        assertEquals(dey1, Recurrence.firstOnOrAfter(LocalDate.of(2026, 12, 13), monthlyFirst, LocalTime.of(14, 0), LocalTime.of(8, 0)))
        // On 1 Dey 1405 at 07:00, due 08:00 stays on 1 Dey 1405; at 09:00 moves to 1 Bahman 1405
        assertEquals(dey1, Recurrence.firstOnOrAfter(dey1, monthlyFirst, LocalTime.of(7, 0), LocalTime.of(8, 0)))
        assertEquals(bahman1.first, Recurrence.firstOnOrAfter(dey1, monthlyFirst, LocalTime.of(9, 0), LocalTime.of(8, 0)))
    }
}
