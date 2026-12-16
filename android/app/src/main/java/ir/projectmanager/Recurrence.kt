package ir.projectmanager

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters.nextOrSame

object Recurrence {
    private val days = listOf("MO","TU","WE","TH","FR","SA","SU")
    private val persianDays = mapOf(
        "MO" to "دوشنبه", "TU" to "سه‌شنبه", "WE" to "چهارشنبه",
        "TH" to "پنجشنبه", "FR" to "جمعه", "SA" to "شنبه", "SU" to "یکشنبه"
    )
    private val englishDays = mapOf(
        "MO" to "Monday", "TU" to "Tuesday", "WE" to "Wednesday",
        "TH" to "Thursday", "FR" to "Friday", "SA" to "Saturday", "SU" to "Sunday"
    )

    fun weekday(date: LocalDate) = days[date.dayOfWeek.value-1]

    fun isSolar(rule: String): Boolean = rule.split(';').any { it == "X-CAL=SOLAR" }

    fun firstOnOrAfter(today: LocalDate, rule: String, now: LocalTime? = null, dueTime: LocalTime? = null): LocalDate? {
        if (!SolarDate.supports(today)) return null
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val passedToday = now != null && dueTime != null && dueTime <= now
        val solarCal = parts["X-CAL"] == "SOLAR"
        return when (parts["FREQ"]) {
            "DAILY" -> {
                val cand = if (passedToday) today.plusDays(1) else today
                cand.takeIf { SolarDate.supports(it) }
            }
            "WEEKLY" -> {
                val target = days.indexOf(parts["BYDAY"]) + 1
                if (target == 0) {
                    val cand = if (passedToday) today.plusDays(1) else today
                    cand.takeIf { SolarDate.supports(it) }
                } else {
                    val same = today.with(nextOrSame(DayOfWeek.of(target)))
                    val cand = if (same == today && passedToday) same.plusWeeks(1) else same
                    cand.takeIf { SolarDate.supports(it) }
                }
            }
            "MONTHLY" -> if (solarCal) {
                val s = SolarDate.from(today)
                val targetDay = parts["BYMONTHDAY"]?.toIntOrNull() ?: s.day
                if (targetDay != -1 && targetDay !in 1..31) return null
                for (offset in 0L..120L) {
                    val (y, m) = SolarDate.addMonths(s.year, s.month, offset) ?: return null
                    val len = SolarDate.monthLength(y, m)
                    val d = if (targetDay == -1) len else targetDay
                    if (d in 1..len) {
                        val cand = SolarDate(y, m, d).iso()
                        if (cand > today || (cand == today && !passedToday)) return cand
                    }
                }
                null
            } else {
                val targetDay = parts["BYMONTHDAY"]?.toIntOrNull()
                if (targetDay == null || targetDay !in 1..31) {
                    (if (passedToday) today.plusDays(1) else today).takeIf { SolarDate.supports(it) }
                } else {
                    var month = today.withDayOfMonth(1)
                    repeat(60) {
                        if (month.lengthOfMonth() >= targetDay) {
                            val cand = month.withDayOfMonth(targetDay)
                            if ((cand > today || (cand == today && !passedToday)) && SolarDate.supports(cand)) return cand
                        }
                        month = month.plusMonths(1)
                    }
                    null
                }
            }
            "YEARLY" -> if (solarCal) {
                val s = SolarDate.from(today)
                val tm = parts["BYMONTH"]?.toIntOrNull()?.takeIf { it in 1..12 } ?: s.month
                val td = parts["BYMONTHDAY"]?.toIntOrNull() ?: s.day
                if (td != -1 && td !in 1..31) return null
                for (y in s.year..minOf(1499, s.year + 12)) {
                    val len = SolarDate.monthLength(y, tm)
                    val d = if (td == -1) len else td
                    if (d in 1..len) {
                        val cand = SolarDate(y, tm, d).iso()
                        if (cand > today || (cand == today && !passedToday)) return cand
                    }
                }
                null
            } else {
                (if (passedToday) today.plusDays(1) else today).takeIf { SolarDate.supports(it) }
            }
            else -> null
        }
    }

    fun next(date: LocalDate, rule: String): Pair<LocalDate,String>? {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val interval = (parts["INTERVAL"] ?: "1").toLongOrNull()?.takeIf { it in 1..73050L } ?: return null
        val count = parts["COUNT"]?.let { it.toIntOrNull() ?: return null }
        if (count != null && count <= 1) return null
        val solarCal = parts["X-CAL"] == "SOLAR"
        val next = when (parts["FREQ"]) {
            "DAILY" -> date.plusDays(interval)
            "YEARLY" -> if (solarCal && SolarDate.supports(date)) {
                val solar = SolarDate.from(date)
                val targetMonth = parts["BYMONTH"]?.toIntOrNull()?.takeIf { it in 1..12 } ?: solar.month
                val targetDay = parts["BYMONTHDAY"]?.toIntOrNull() ?: solar.day
                if (targetDay != -1 && targetDay !in 1..31) return null
                var year = solar.year + interval.toInt()
                if (targetDay == -1) {
                    if (year !in 1300..1499) return null
                    SolarDate(year, targetMonth, SolarDate.monthLength(year, targetMonth)).iso()
                } else {
                    while (year in 1300..1499 && SolarDate.monthLength(year, targetMonth) < targetDay) {
                        year += interval.toInt()
                    }
                    if (year !in 1300..1499) return null
                    SolarDate(year, targetMonth, targetDay).iso()
                }
            } else {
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
                if (target == 0) date.plusWeeks(interval) else {
                    val delta = (target - date.dayOfWeek.value + 7) % 7
                    date.plusDays(if (delta > 0) delta.toLong() else 7L * interval)
                }
            }
            "MONTHLY" -> if (solarCal && SolarDate.supports(date)) {
                val solar = SolarDate.from(date)
                val day = parts["BYMONTHDAY"]?.toIntOrNull() ?: solar.day
                if (day != -1 && day !in 1..31) return null
                var ym = SolarDate.addMonths(solar.year, solar.month, interval) ?: return null
                if (day == -1) {
                    SolarDate(ym.first, ym.second, SolarDate.monthLength(ym.first, ym.second)).iso()
                } else {
                    while (SolarDate.monthLength(ym.first, ym.second) < day) {
                        ym = SolarDate.addMonths(ym.first, ym.second, interval) ?: return null
                    }
                    SolarDate(ym.first, ym.second, day).iso()
                }
            } else {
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

    fun describe(rule: String): String {
        val parts = rule.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val interval = parts["INTERVAL"]?.toIntOrNull() ?: 1
        val solar = parts["X-CAL"] == "SOLAR"
        return when (parts["FREQ"]) {
            "DAILY" -> when (interval) {
                1 -> tr("Every day", "هر روز")
                2 -> tr("Every other day", "یک روز در میان")
                else -> tr("Every $interval days", "هر $interval روز").faDigits()
            }
            "WEEKLY" -> {
                val dayCode = parts["BYDAY"]
                val dayLabel = if (dayCode != null) tr(englishDays[dayCode] ?: dayCode, persianDays[dayCode] ?: dayCode) else ""
                when (interval) {
                    1 -> if (dayLabel.isNotEmpty()) tr("Every $dayLabel", "هر هفته $dayLabel") else tr("Every week", "هر هفته")
                    2 -> if (dayLabel.isNotEmpty()) tr("Every 2 weeks ($dayLabel)", "هر دو هفته $dayLabel") else tr("Every 2 weeks", "هر دو هفته")
                    else -> if (dayLabel.isNotEmpty()) tr("Every $interval weeks ($dayLabel)", "هر $interval هفته $dayLabel").faDigits()
                    else tr("Every $interval weeks", "هر $interval هفته").faDigits()
                }
            }
            "MONTHLY" -> {
                val day = parts["BYMONTHDAY"]?.toIntOrNull()
                if (day == -1) {
                    when (interval) {
                        1 -> tr("Last day of every month", "آخر هر ماه")
                        else -> tr("Last day every $interval months", "آخر هر $interval ماه").faDigits()
                    }
                } else if (day != null && solar) {
                    when (interval) {
                        1 -> tr("Monthly on day $day (Solar)", "هر ماه روز $day").faDigits()
                        3 -> tr("Quarterly on day $day", "هر فصل روز $day").faDigits()
                        else -> tr("Every $interval months on day $day", "هر $interval ماه روز $day").faDigits()
                    }
                } else if (day != null) {
                    when (interval) {
                        1 -> tr("Monthly on day $day (Gregorian)", "هر ماه روز $day (میلادی)").faDigits()
                        else -> tr("Every $interval months on day $day (Gregorian)", "هر $interval ماه روز $day (میلادی)").faDigits()
                    }
                } else {
                    if (interval == 1) tr("Every month", "هر ماه") else tr("Every $interval months", "هر $interval ماه").faDigits()
                }
            }
            "YEARLY" -> {
                val bm = parts["BYMONTH"]?.toIntOrNull()
                val bd = parts["BYMONTHDAY"]?.toIntOrNull()
                if (solar && bm != null && bm in 1..12 && bd != null) {
                    val mName = SolarDate(1405, bm, 1).monthLabel()
                    val dLabel = if (bd == -1) tr("last day", "آخر") else bd.toString().faDigits()
                    if (interval == 1) tr("Every year on $mName $dLabel", "هر سال $dLabel $mName")
                    else tr("Every $interval years on $mName $dLabel", "هر $interval سال $dLabel $mName").faDigits()
                } else {
                    if (interval == 1) tr("Every year", "هر سال") else tr("Every $interval years", "هر $interval سال").faDigits()
                }
            }
            else -> tr("Repeat", "تکرار")
        }
    }
}
