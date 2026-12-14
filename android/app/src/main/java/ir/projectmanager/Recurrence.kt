package ir.projectmanager

import java.time.LocalDate
import java.time.format.DateTimeFormatter

object Recurrence {
    private val days = listOf("MO","TU","WE","TH","FR","SA","SU")
    fun weekday(date: LocalDate) = days[date.dayOfWeek.value-1]
    fun next(date: LocalDate, rule: String): Pair<LocalDate,String>? {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val count = parts["COUNT"]?.toIntOrNull()
        if (count != null && count <= 1) return null
        val next = when (parts["FREQ"]) {
            "DAILY" -> date.plusDays(1)
            "YEARLY" -> date.plusYears(1)
            "WEEKLY" -> {
                val target = days.indexOf(parts["BYDAY"]) + 1
                if (target == 0) return null
                val delta = (target - date.dayOfWeek.value + 7) % 7
                date.plusDays(if (delta > 0) delta.toLong() else if (parts["INTERVAL"] == "2") 14L else 7L)
            }
            "MONTHLY" -> {
                val day = parts["BYMONTHDAY"]?.toIntOrNull() ?: return null
                if (day !in 1..31) return null
                var month = date.withDayOfMonth(1).plusMonths(1)
                while (month.lengthOfMonth() < day) month = month.plusMonths(1)
                month.withDayOfMonth(day)
            }
            else -> return null
        }
        val end = parts["UNTIL"]
        if (end != null && next.format(DateTimeFormatter.BASIC_ISO_DATE) > end) return null
        return next to if (count == null) rule else rule.replace("COUNT=$count", "COUNT=${count-1}")
    }
}
