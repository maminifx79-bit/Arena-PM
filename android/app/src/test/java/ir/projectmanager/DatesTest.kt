package ir.projectmanager

import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import org.json.JSONArray
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class DatesTest {
    @Test fun conversions() {
        val rows = JSONArray(File(System.getProperty("testData"), "date-cases.json").readText())
        require(rows.length() >= 120)
        repeat(rows.length()) {
            val row = rows.getJSONObject(it)
            val date = LocalDate.parse(row.getString("iso"))
            val text = row.getString("jalali").replace('-', '/')
            assertEquals(text, SolarDate.from(date).numeric())
            assertEquals(date, SolarDate.parse(text.faDigits()))
        }
        assertNull(SolarDate.parse("۱۴۰۴/۱۲/۳۰"))
        assertNull(SolarDate.parse("۱۴۰۵/۰۷/۳۱"))
    }

    @Test fun relativeDates() {
        val today = LocalDate.of(2026, 12, 13)
        fun resolve(input: String) = RelativeDates.resolve(input, today)
        assertEquals(DateHint(today, hint = "night"), resolve("امشب"))
        assertEquals(today.plusDays(6), resolve("شنبه").day)
        assertEquals(today.plusDays(9), resolve("اول ماه بعد").day)
        assertEquals(today.plusDays(6), resolve("هفته آینده").day)
        assertEquals(today.plusDays(12), resolve("هفته آینده").through)
        assertNotNull(resolve("ساعت ۹").question)
        assertNull(resolve("ساعت ۹").time)
        assertEquals(LocalTime.of(21, 0), resolve("ساعت ۹ شب").time)
        assertEquals(today.plusDays(2), resolve("پس‌فردا").day)
        assertEquals(today.plusDays(3), resolve("بیست‌وپنجم ماه").day)
        assertEquals(today.plusDays(5), resolve("تا آخر هفته").day)
        assertNull(resolve("تا اخر هفته").question)
        assertEquals(today.plusDays(5), resolve("تا اخر هفته").day)
        assertEquals(today.plusDays(6), resolve("هفته بعد").day)
        assertEquals(today.plusDays(12), resolve("هفته بعد").through)
        assertEquals(today.plusDays(8), resolve("تا اخر ماه").day)

        // Preview 18 solar month, daypart, and ordinal day additions
        assertEquals(today.plusDays(9), resolve("یکم ماه بعد").day)
        assertEquals(today.plusDays(9), resolve("اول ماه دیگه").day)
        assertEquals(LocalDate.of(2026, 12, 21), resolve("سی‌ام این ماه").day)
        assertEquals(LocalDate.of(2026, 12, 21), resolve("آخر این ماه").day)
        assertEquals(DateHint(today.plusDays(1), hint = "morning"), resolve("فردا صبح"))
        assertEquals(DateHint(today, hint = "evening"), resolve("امروز عصر"))
        assertEquals(DateHint(today.plusDays(2), hint = "night"), resolve("پسفردا شب"))
        assertTrue(SolarDate.isLeapYear(1403))
        assertFalse(SolarDate.isLeapYear(1405))
        assertEquals(30, SolarDate.monthLength(1403, 12))
        assertEquals(29, SolarDate.monthLength(1405, 12))
    }
}
