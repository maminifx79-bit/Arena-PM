package ir.projectmanager

import java.time.LocalDate
import java.time.format.DateTimeFormatter

object Recurrence {
    private val days = listOf("MO","TU","WE","TH","FR","SA","SU")
    fun weekday(date: LocalDate) = days[date.dayOfWeek.value-1]
    fun next(date: LocalDate, rule: String): Pair<LocalDate,String>? {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val interval = (parts["INTERVAL"] ?: "1").toLongOrNull()?.takeIf { it in 1..73050L } ?: return null
        val count = parts["COUNT"]?.let { it.toIntOrNull() ?: return null }
        if (count != null && count <= 1) return null
        val next = when (parts["FREQ"]) {
            "DAILY" -> date.plusDays(interval)
            "YEARLY" -> {
                // Skip nonexistent 29 February occurrences, just as for month ends.
                var year = date.year + interval.toInt()
                val monthDay = java.time.MonthDay.from(date)
                while (!monthDay.isValidYear(year)) {
                    if (year > 2121) return null
                    year += interval.toInt()
                }
                monthDay.atYear(year)
            }
            "WEEKLY" -> {
                val target = days.indexOf(parts["BYDAY"]) + 1
                if (target == 0) return null
                val delta = (target - date.dayOfWeek.value + 7) % 7
                date.plusDays(if (delta > 0) delta.toLong() else 7L * interval)
            }
            "MONTHLY" -> {
                val day = parts["BYMONTHDAY"]?.toIntOrNull() ?: return null
                if (day !in 1..31) return null
                var month = date.withDayOfMonth(1).plusMonths(interval)
                while (month.lengthOfMonth() < day) {
                    if (!SolarDate.supports(month)) return null
                    month = month.plusMonths(interval)
                }
                month.withDayOfMonth(day)
            }
            else -> return null
        }
        if (!SolarDate.supports(next)) return null
        val end = parts["UNTIL"]
        if (end != null && next.format(DateTimeFormatter.BASIC_ISO_DATE) > end) return null
        return next to if (count == null) rule else rule.replace("COUNT=${parts["COUNT"]}", "COUNT=${count-1}")
    }
}
