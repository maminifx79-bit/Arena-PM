package ir.projectmanager

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters.nextOrSame
import java.util.Locale

fun String.faDigits() = if (!UiLanguage.persian) this else map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")

// Arithmetic fallback for contemporary dates, shared by JVM tests and the editor.
data class SolarDate(val year: Int, val month: Int, val day: Int) {
    companion object {
        private val englishMonths = listOf("Farvardin", "Ordibehesht", "Khordad", "Tir", "Mordad", "Shahrivar", "Mehr", "Aban", "Azar", "Dey", "Bahman", "Esfand")
        val months = listOf("فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور", "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند")
        private fun start(y: Int): LocalDate {
            fun leaps(year: Int) = (8L * year + 21) / 33
            return LocalDate.of(2026, 3, 21).plusDays(365L * (y - 1405) + leaps(y) - leaps(1405))
        }
        fun supports(date: LocalDate) = date >= start(1300) && date < start(1500)
        fun from(date: LocalDate): SolarDate {
            var y = date.year - 621
            if (date < start(y)) y--
            val index = ChronoUnit.DAYS.between(start(y), date).toInt()
            return if (index < 186) SolarDate(y, index / 31 + 1, index % 31 + 1)
            else SolarDate(y, (index - 186) / 30 + 7, (index - 186) % 30 + 1)
        }
        fun parse(text: String): LocalDate? = runCatching {
            val parts = Persian.normalize(text).split('/').map { it.toInt() }
            require(parts.size == 3)
            SolarDate(parts[0], parts[1], parts[2]).iso()
        }.getOrNull()
    }
    init {
        require(year in 1300..1499 && month in 1..12 && day in 1..31)
        require(day <= when (month) {
            in 1..6 -> 31
            12 -> ChronoUnit.DAYS.between(start(year), start(year + 1)).toInt() - 336
            else -> 30
        })
    }
    fun iso(): LocalDate = start(year).plusDays(30L * (month - 1) + minOf(6, month - 1) + day - 1)
    fun numeric(): String = String.format(Locale.ROOT, "%04d/%02d/%02d", year, month, day)
    fun monthLabel() = tr(englishMonths[month - 1], months[month - 1])
    fun display() = "$day ${monthLabel()} $year".faDigits()
    fun nextMonth() = if (month == 12) start(year + 1) else copy(month = month + 1,day = 1).iso()
}

// Offsets and zone conversions can cross the editor's calendar bounds.
internal fun LocalDate.displayDate() = if (SolarDate.supports(this)) SolarDate.from(this).display() else toString()

data class DateHint(
    val day: LocalDate? = null,
    val through: LocalDate? = null,
    val hint: String? = null,
    val time: LocalTime? = null,
    val question: String? = null,
)

object RelativeDates {
    val days = listOf("دوشنبه", "سه‌شنبه", "چهارشنبه", "پنجشنبه", "جمعه", "شنبه", "یکشنبه")
    fun resolve(phrase: String, recorded: LocalDate, weekend: DayOfWeek = DayOfWeek.FRIDAY): DateHint {
        val outside = DateHint(question = "تاریخ را بررسی کنید")
        if (!SolarDate.supports(recorded)) return outside
        val hint = resolveSupported(phrase,recorded,weekend)
        return if (hint.day?.let { !SolarDate.supports(it) } == true ||
            hint.through?.let { !SolarDate.supports(it) } == true) outside else hint
    }

    private fun resolveSupported(phrase: String, recorded: LocalDate, weekend: DayOfWeek): DateHint {
        val key = Persian.key(phrase)
        val solar = SolarDate.from(recorded)
        val nextWeek = recorded.plusDays(1).with(nextOrSame(DayOfWeek.SATURDAY))
        val weekday = days.indexOfFirst { Persian.key(it) == key }
        if (weekday >= 0) {
            val date = recorded.with(nextOrSame(DayOfWeek.of(weekday + 1)))
            return DateHint(date, question = if (date == recorded) "منظور امروز است؟" else null)
        }
        val loose = Persian.looseKey(phrase)
        val thisWeekday = days.indexOfFirst { d ->
            val dk = Persian.looseKey(d)
            loose == "${dk}اینهفته"
        }
        if (thisWeekday >= 0) {
            val date = recorded.with(nextOrSame(DayOfWeek.of(thisWeekday + 1)))
            return DateHint(date, question = if (date == recorded) "منظور امروز است؟" else null)
        }
        val nextWeekday = days.indexOfFirst { d ->
            val dk = Persian.looseKey(d)
            loose.startsWith(dk) && loose.removePrefix(dk) in setOf(
                "اینده","بعد","بعدی","دیگه","دیگر",
                "هفتهبعد","هفتهاینده","هفتهیبعد","هفتهایبعد","هفتهدیگه","هفتهدیگر","هفتهیدیگه"
            )
        }
        if (nextWeekday >= 0) {
            return DateHint(nextWeek.with(nextOrSame(DayOfWeek.of(nextWeekday + 1))))
        }
        fun followingMonth(): SolarDate? = solar.nextMonth().takeIf { SolarDate.supports(it) }?.let { SolarDate.from(it) }
        val hour = Regex("ساعت([0-9]{1,2})(صبح|شب|عصر)?").matchEntire(key)
        if (hour != null) {
            val h = hour.groupValues[1].toInt()
            val period = hour.groupValues[2]
            if (h > 23 || (period.isNotEmpty() && h !in 1..12)) return DateHint(question = "ساعت معتبر چیست؟")
            if (h in 1..12 && period.isEmpty()) return DateHint(question = "صبح یا شب؟")
            val absolute = when (period) {
                "صبح" -> h % 12
                "شب", "عصر" -> if (h == 12 && period == "شب") 0 else h % 12 + 12
                else -> h
            }
            return DateHint(time = LocalTime.of(absolute, 0))
        }
        return when (Persian.looseKey(phrase)) {
            "امروز" -> DateHint(recorded)
            "فردا" -> DateHint(recorded.plusDays(1))
            "پسفردا" -> DateHint(recorded.plusDays(2))
            "امشب", "امروزشب" -> DateHint(recorded, hint = "night")
            "فرداصبح" -> DateHint(recorded.plusDays(1), hint = "morning")
            "بیستوپنجمماه", "25ماه" -> DateHint(solar.copy(day = 25).iso().takeUnless { it < recorded }
                ?: followingMonth()?.copy(day = 25)?.iso() ?: return DateHint(question = "تاریخ را بررسی کنید"))
            "اولماهبعد" -> DateHint(solar.nextMonth())
            "هفتهاینده", "هفتهبعد", "هفتهایبعد", "هفتهیبعد", "هفتهدیگه", "هفتهدیگر", "هفتهیدیگه" -> DateHint(nextWeek, nextWeek.plusDays(6), question = "کدام روز؟")
            "ماهاینده", "ماهبعد", "ماهیبعد" -> followingMonth()?.let {
                DateHint(it.iso(), it.nextMonth().minusDays(1), question = "کدام روز؟")
            } ?: DateHint(question = "تاریخ را بررسی کنید")
            "اخرهفته", "پایانهفته", "اخراینهفته", "پایاناینهفته" -> DateHint(recorded.with(nextOrSame(weekend)), question = "این تاریخ درست است؟")
            "تاپایانهفته", "تااخرهفته", "تاپایاناینهفته", "تااخراینهفته" -> DateHint(recorded.with(nextOrSame(DayOfWeek.FRIDAY)))
            "تاپایانماه", "تااخرماه", "پایانماه", "تاپایاناینماه", "تااخراینماه", "پایاناینماه" -> followingMonth()?.let { DateHint(it.iso().minusDays(1)) }
                ?: DateHint(question = "تاریخ را بررسی کنید")
            "اخرماه", "اخراینماه" -> followingMonth()?.let { DateHint(it.iso().minusDays(1), question = "این تاریخ درست است؟") }
                ?: DateHint(question = "تاریخ را بررسی کنید")
            else -> DateHint(SolarDate.parse(phrase))
        }
    }
}
