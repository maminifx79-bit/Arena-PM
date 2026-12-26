package ir.projectmanager

import java.time.LocalDate
import java.time.LocalTime

/** A project and its private vocabulary. No titles or project names leave the device. */
data class Vocabulary(val id: String, val names: List<String>, val keywords: List<String> = emptyList(), val inferred: List<String> = emptyList())

data class Suggestion(
    val title: String,
    val project: String?,
    val date: LocalDate?,
    val time: LocalTime? = null,
    val priority: String = "none",
    val reminder: Int? = null,
    val repeat: String? = null,
    val tags: List<String> = emptyList(),
    val note: String = "",
    val ambiguousHour: Int? = null,
    val projectHint: String? = null,
    val section: String? = null,
    val detail: String = "",
    val needsReview: Boolean = false,
    val newProject: String? = null,
    val namedProject: Boolean = false,
    val extraReminders: List<Int> = emptyList(),
    val defaultedTime: Boolean = false,
    val subtasks: List<String> = emptyList(),
) {
    // Quick-add rules use the chosen due day, not the recording day.
    fun repeatFor(day: LocalDate?): String? {
        if (day == null || repeat == null) return repeat
        val parts = repeat.split(';').associate { it.substringBefore('=') to it.substringAfter('=') }
        val interval = parts["INTERVAL"]?.toIntOrNull()?.takeIf { it > 1 }
        val intervalPart = interval?.let { ";INTERVAL=$it" }.orEmpty()
        val countPart = parts["COUNT"]?.let { ";COUNT=$it" }.orEmpty()
        val untilPart = parts["UNTIL"]?.let { ";UNTIL=$it" }.orEmpty()
        val solar = parts["X-CAL"] == "SOLAR"
        return when (parts["FREQ"]) {
            "WEEKLY" -> "FREQ=WEEKLY$intervalPart;BYDAY=${Recurrence.weekday(day)}$countPart$untilPart"
            "MONTHLY" -> if (solar) {
                val bm = if (parts["BYMONTHDAY"] == "-1") -1 else SolarDate.from(day).day
                "FREQ=MONTHLY$intervalPart;BYMONTHDAY=$bm$countPart$untilPart;X-CAL=SOLAR"
            } else {
                "FREQ=MONTHLY$intervalPart;BYMONTHDAY=${day.dayOfMonth}$countPart$untilPart"
            }
            "YEARLY" -> if (solar) {
                val s = SolarDate.from(day)
                val bm = parts["BYMONTH"]?.let { ";BYMONTH=${s.month}" }.orEmpty()
                val bd = parts["BYMONTHDAY"]?.let { ";BYMONTHDAY=${if (it == "-1") -1 else s.day}" }.orEmpty()
                "FREQ=YEARLY$intervalPart$bm$bd$countPart$untilPart;X-CAL=SOLAR"
            } else repeat
            else -> repeat
        }
    }

    val offsets get() = reminder?.let { (listOf(it) + extraReminders).distinct() }.orEmpty()
}

object QuickParser {
    private fun number(text: String) = SpokenClock.number(text)
    private val num = SpokenClock.num
    private val weekdays = "(?:(?:یک|دو|سه|چهار|پنج) ?شنبه|شنبه|جمعه)"
    private val pluralWeekdays = Regex("(?<!\\S)($weekdays) ?ها(?: و ($weekdays) ?ها){0,6}(?!\\S)")
    private val evenWeekdays = Regex("(?<!\\S)(?:همه(?: ی|ٔ)? )?(?:روزهای|روزای) زوج(?!\\S)")
    private val oddWeekdays = Regex("(?<!\\S)(?:همه(?: ی|ٔ)? )?(?:روزهای|روزای) فرد(?!\\S)")
    private val daysAhead = "$num روز (?:دیگه|دیگر|بعد)"
    private val weeksAhead = "(?:یک|یه|دو|سه|چهار|[1-4]) هفته (?:دیگه|دیگر|بعد)"
    private val weeksAheadRegex = Regex("^$weeksAhead$")
    private val monthsAhead = "(?:یک|یه|دو|سه|چهار|[1-4]) ماه (?:دیگه|دیگر|بعد)"
    private val monthsAheadRegex = Regex("^$monthsAhead$")
    private val countdown = Regex("(?<!\\S)(?:($num|نیم|ربع) (ساعته|ساعت|دقیقه)(?: و (نیم|ربع|$num دقیقه))?|((?:یک|یه|سه) ربع)) (?:دیگه|دیگر|بعد)(?!\\S)")
    private val dashed = Regex("(?<!\\p{N})(\\p{Nd}{4})-(\\p{Nd}{1,2})-(\\p{Nd}{1,2})(?!\\p{N})")
    private val weeklyList = Regex("(?<!\\S)هر $weekdays(?: و $weekdays){1,6}(?!\\S)")
    private val weeklyPrefix = Regex("(?:^| )هر $weekdays(?: و $weekdays){0,5}$")
    private val monthDayInScope = "(?:روز )?(?:${PersianOrdinals.dayOrLastPattern}) (?:این ماه|ماه(?: (?:بعد|[آا]ینده|دیگه|دیگر))?)"
    private val relative = "(?:$daysAhead|$weeksAhead|$monthsAhead|پس ?فردا|امروز|امشب|فردا|$weekdays(?: (?:(?:هفته(?: ی)? )?(?:[آا]ینده|بعد(?:ی)?|دیگه|دیگر)|این هفته))?|اول ماه بعد|بیست و ?پنجم ماه|$monthDayInScope|(?:تا )?(?:پایان|[آا]خر) (?:این )?(?:هفته|ماه)|هفته (?:[آا]ینده|(?:ی )?(?:بعد|دیگه|دیگر))|ماه (?:[آا]ینده|بعد|دیگه|دیگر)|[0-9]{4}/[0-9]{1,2}/[0-9]{1,2})"
    private val namedMonth = "(${PersianOrdinals.namedMonthDayPattern}|$num) (${SolarDate.months.joinToString("|")})(?: ([0-9]{4}))?"
    private val datePattern = Regex("(?<!\\S)(?:$relative|$namedMonth)(?!\\S)")

    private val solarDayWords = "(?:${PersianOrdinals.wordPattern}|[0-9]{1,2} ?(?:ام|م)|آخرش|اخرش|آخر|اخر|پایان)"
    private val solarDayWithPrefix = "(?:روز (?:$solarDayWords|[0-9]{1,2})|$solarDayWords)"
    private val monthIntervalWords = "(?:دو|سه|چهار|شش|[2-6])"
    private val dayIntervalWords = "(?:دو|سه|چهار|پنج|شش|هفت|ده|[2-9]|1[0-9]|2[0-9]|30)"
    private val weekIntervalWords = "(?:دو|سه|چهار|[2-4])"
    private val monthlySolarAfter = Regex("(?<!\\S)هر (?:($monthIntervalWords) )?ماه(?: (?:یک|یه) بار)? ($solarDayWithPrefix)(?!\\S)")
    private val monthlySolarBefore = Regex("(?<!\\S)($solarDayWithPrefix) هر (?:($monthIntervalWords) )?ماه(?: (?:یک|یه) بار)?(?!\\S)")
    private val monthlyAdverbAfter = Regex("(?<!\\S)(?:ماهانه|ماهیانه|ماهی (?:یک|یه) بار) ($solarDayWithPrefix)(?!\\S)")
    private val monthlyAdverbBefore = Regex("(?<!\\S)($solarDayWithPrefix) (?:ماهانه|ماهیانه)(?!\\S)")
    private val quarterlySolar = Regex("(?<!\\S)(?:هر فصل|فصلی)(?: (?:یک|یه) بار)?(?: ($solarDayWithPrefix))?(?!\\S)")
    private val everyOtherDay = Regex("(?<!\\S)(?:یک|یه) (?:روز )?در ?میان(?!\\S)")
    private val multiDayRepeat = Regex("(?<!\\S)(?:هر ($dayIntervalWords) روز(?: (?:یک|یه) بار)?|($dayIntervalWords) روز (?:یک|یه) بار)(?!\\S)")
    private val multiWeekRepeat = Regex("(?<!\\S)(?:هر ($weekIntervalWords) هفته(?: (?:یک|یه) بار)?|($weekIntervalWords) هفته (?:یک|یه) بار)(?!\\S)")
    private val multiMonthRepeat = Regex("(?<!\\S)(?:هر ($monthIntervalWords) ماه(?: (?:یک|یه) بار)?|($monthIntervalWords) ماه (?:یک|یه) بار)(?!\\S)")
    private val multiYearRepeat = Regex("(?<!\\S)هر (دو|سه|[23]) سال(?: (?:یک|یه) بار)?(?!\\S)")
    private val dailyRepeat = Regex("(?<!\\S)(?:هر (?:یک |1 )?روز(?: (?:یک|یه) بار)?|هر روزه|روزانه|روزی (?:یک|یه) بار)(?!\\S)")
    private val weeklyRepeat = Regex("(?<!\\S)(?:هر (?:یک |1 )?هفته(?: (?:یک|یه) بار)?|هفتگی|هفته ?ای (?:یک|یه) بار)(?!\\S)")
    private val monthlyRepeat = Regex("(?<!\\S)(?:هر (?:یک |1 )?ماه(?: (?:یک|یه) بار)?|ماهانه|ماهیانه|ماهی (?:یک|یه) بار)(?!\\S)")
    private val yearlyRepeat = Regex("(?<!\\S)(?:هر (?:یک |1 )?سال(?: (?:یک|یه) بار)?|سالانه|سالیانه|سالی (?:یک|یه) بار)(?!\\S)")
    private val everyDayPart = Regex("(?<!\\S)هر (اول صبح|دم صبح|صبح زود|اول وقت|صبح|قبل از ظهر|نزدیک ظهر|ظهر|بعدازظهر|بعد از ظهر|عصر|دم غروب|غروب|آخر وقت|سر شب|آخر شب|شب|بامداد)(?!\\S)")
    private val repeatPattern = Regex("(?<!\\S)هر (دو هفته(?: یک بار)?|روز|هفته|ماه|سال|$weekdays)(?!\\S)")
    internal val repeatSpan = Regex(
        "(?<!\\S)(?:" +
            "هر (?:$monthIntervalWords )?ماه(?: (?:یک|یه) بار)? $solarDayWithPrefix|" +
            "$solarDayWithPrefix هر (?:$monthIntervalWords )?ماه(?: (?:یک|یه) بار)?|" +
            "(?:ماهانه|ماهیانه|ماهی (?:یک|یه) بار)(?: $solarDayWithPrefix)?|" +
            "$solarDayWithPrefix (?:ماهانه|ماهیانه)|" +
            "(?:هر فصل|فصلی)(?: (?:یک|یه) بار)?(?: $solarDayWithPrefix)?|" +
            "(?:یک|یه) (?:روز )?در ?میان|" +
            "هر (?:$dayIntervalWords )?روز(?: (?:یک|یه) بار)?|" +
            "هر (?:$weekIntervalWords )?هفته(?: (?:یک|یه) بار)?|" +
            "هر (?:$monthIntervalWords )?ماه(?: (?:یک|یه) بار)?|" +
            "هر (?:(?:دو|سه|[23]) )?سال(?: (?:یک|یه) بار)?|" +
            "هر $weekdays(?: و $weekdays){0,6}|" +
            "(?:$weekdays) ?ها(?: و (?:$weekdays) ?ها){0,6}|" +
            "(?:همه(?: ی|ٔ)? )?(?:روزهای|روزای) (?:زوج|فرد)|" +
            "روزانه|هفتگی|سالانه|سالیانه" +
            ")(?!\\S)"
    )

    internal val scheduleSpans get() = listOf(datePattern,countdown,weeklyList,repeatSpan,DayParts.span,SpokenAlert.remind,SpokenAlert.offset)
    private val weekday = Regex(weekdays)
    private val corrections = setOf("نه","نه ببخشید","نه منظورم","نه اشتباه گفتم")

    private fun dateHint(match: MatchResult, today: LocalDate): DateHint {
        if (" روز " in match.value && daysAhead.let { Regex("^$it$").matches(match.value) }) {
            val days = number(match.value.substringBefore(" روز ")) ?: return DateHint()
            return DateHint(today.plusDays(days.toLong()).takeIf { SolarDate.supports(it) })
        }
        if (weeksAheadRegex.matches(match.value)) {
            val weeks = number(match.value.substringBefore(" هفته ")) ?: return DateHint()
            return DateHint(today.plusWeeks(weeks.toLong()).takeIf { SolarDate.supports(it) })
        }
        if (monthsAheadRegex.matches(match.value)) {
            val months = number(match.value.substringBefore(" ماه ")) ?: return DateHint()
            val s = SolarDate.from(today)
            val target = SolarDate.addMonths(s.year, s.month, months.toLong()) ?: return DateHint(question = "تاریخ را بررسی کنید")
            val day = minOf(s.day, SolarDate.monthLength(target.first, target.second))
            return DateHint(SolarDate(target.first, target.second, day).iso())
        }
        if (match.groupValues[1].isEmpty()) return RelativeDates.resolve(match.value,today)
        val (dayStr,month,year) = match.destructured
        val dayNum = PersianOrdinals.parseDay(dayStr, allowBareNumber = true) ?: return DateHint(question = "تاریخ را بررسی کنید")
        val resolved = runCatching {
            val m = SolarDate.months.indexOf(month) + 1
            val y = year.toIntOrNull() ?: SolarDate.from(today).year
            val resolvedDay = if (dayNum == -1) SolarDate.monthLength(y, m) else dayNum
            val date = SolarDate(y, m, resolvedDay)
            if (year.isEmpty() && date.iso() < today) {
                val nextY = y + 1
                val nextD = if (dayNum == -1) SolarDate.monthLength(nextY, m) else dayNum
                SolarDate(nextY, m, nextD).iso()
            } else date.iso()
        }.getOrNull()
        return DateHint(resolved)
    }

    private data class DatedText(val body: String, val day: LocalDate?, val tonight: Boolean, val warning: String?, val hasNamedMonth: Boolean = false)

    // A weekday can corroborate an explicit date beyond the coming week. Only
    // a spoken correction may discard a conflicting date, never mere ordering.
    private fun extractDate(text: String, today: LocalDate): DatedText? {
        val matches = datePattern.findAll(text).toList()
        if (matches.isEmpty()) return null
        val active = mutableListOf<MatchResult>()
        val body = buildString {
            var cursor = 0
            for (match in matches) {
                var gap = text.substring(cursor,match.range.first)
                if (cursor != 0 && gap.trim() in corrections) active.removeAt(active.lastIndex)
                else if (cursor == 0 || gap.trim() !in listOf("و","یا")) {
                    if (active.isEmpty()) gap = gap.replace(Regex("(?<!\\S)تا\\s+$"), " ")
                    append(gap)
                }
                append(' ')
                active += match
                cursor = match.range.last + 1
            }
            append(text.substring(cursor))
        }
        val hints = active.map { dateHint(it,today) }
        val specified = active.indices.firstOrNull { !weekday.matches(active[it].value) }
        val day = hints[specified ?: 0].day
        val invalid = hints.any { it.day == null || it.through != null }
        val conflict = !invalid && active.indices.any { i ->
            if (weekday.matches(active[i].value)) hints[i].day?.dayOfWeek != day?.dayOfWeek
            else hints[i].day != day
        }
        val warning = when {
            invalid -> if (hints.any { it.through != null }) "کدام روز؟" else "تاریخ را بررسی کنید"
            conflict -> "تاریخ‌ها با هم سازگار نیستند؛ موعد را انتخاب کنید"
            else -> hints.firstOrNull { it.day == day && it.question != null }?.question
        }
        val hasNamed = active.any { it.groupValues[1].isNotEmpty() }
        return DatedText(body,day.takeUnless { invalid || conflict },active.any { it.value == "امشب" },warning,hasNamed)
    }

    private data class ParsedRecurrence(
        val body: String,
        val freq: String,
        val interval: Int = 1,
        val solarMonthDay: Int? = null,
    )

    private fun extractRecurrence(input: String): ParsedRecurrence? {
        // 1. Monthly / quarterly solar with explicit ordinal or "last day"
        monthlySolarAfter.find(input)?.let { m ->
            val interval = m.groupValues[1].takeIf { it.isNotEmpty() }?.let(::number) ?: 1
            val day = PersianOrdinals.parseDay(m.groupValues[2], allowBareNumber = true)
            if (day != null) return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", interval, day)
        }
        monthlySolarBefore.find(input)?.let { m ->
            val day = PersianOrdinals.parseDay(m.groupValues[1], allowBareNumber = true)
            val interval = m.groupValues[2].takeIf { it.isNotEmpty() }?.let(::number) ?: 1
            if (day != null) return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", interval, day)
        }
        monthlyAdverbAfter.find(input)?.let { m ->
            val day = PersianOrdinals.parseDay(m.groupValues[1], allowBareNumber = true)
            if (day != null) return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", 1, day)
        }
        monthlyAdverbBefore.find(input)?.let { m ->
            val day = PersianOrdinals.parseDay(m.groupValues[1], allowBareNumber = true)
            if (day != null) return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", 1, day)
        }
        quarterlySolar.find(input)?.let { m ->
            val day = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { PersianOrdinals.parseDay(it, allowBareNumber = true) }
            return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", 3, day)
        }

        // 2. Existing weekly / "هر ..." pattern (keep weekday in text so extractDate sets the right weekday)
        repeatPattern.find(input)?.let { m ->
            val rawFreq = m.groupValues[1]
            val cleaned = input.replaceRange(m.range, if (weekday.matches(rawFreq)) " $rawFreq " else " ")
            return when {
                rawFreq.startsWith("دو هفته") -> ParsedRecurrence(cleaned, "هفته", 2)
                rawFreq in listOf("روز", "هفته", "ماه", "سال") -> ParsedRecurrence(cleaned, rawFreq, 1)
                else -> ParsedRecurrence(cleaned, rawFreq, 1)
            }
        }

        // 3. Multi-interval and natural Persian recurrence adverbs
        everyOtherDay.find(input)?.let { m ->
            return ParsedRecurrence(input.replaceRange(m.range, " "), "روز", 2)
        }
        multiDayRepeat.find(input)?.let { m ->
            val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).let(::number) ?: 2
            return ParsedRecurrence(input.replaceRange(m.range, " "), "روز", n)
        }
        multiWeekRepeat.find(input)?.let { m ->
            val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).let(::number) ?: 2
            return ParsedRecurrence(input.replaceRange(m.range, " "), "هفته", n)
        }
        multiMonthRepeat.find(input)?.let { m ->
            val n = (m.groupValues[1].ifEmpty { m.groupValues[2] }).let(::number) ?: 2
            return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", n)
        }
        multiYearRepeat.find(input)?.let { m ->
            val n = number(m.groupValues[1]) ?: 2
            return ParsedRecurrence(input.replaceRange(m.range, " "), "سال", n)
        }
        dailyRepeat.find(input)?.let { m ->
            return ParsedRecurrence(input.replaceRange(m.range, " "), "روز", 1)
        }
        everyDayPart.find(input)?.let { m ->
            return ParsedRecurrence(input.replaceRange(m.range, " ${m.groupValues[1]} "), "روز", 1)
        }
        weeklyRepeat.find(input)?.let { m ->
            return ParsedRecurrence(input.replaceRange(m.range, " "), "هفته", 1)
        }
        monthlyRepeat.find(input)?.let { m ->
            return ParsedRecurrence(input.replaceRange(m.range, " "), "ماه", 1)
        }
        yearlyRepeat.find(input)?.let { m ->
            return ParsedRecurrence(input.replaceRange(m.range, " "), "سال", 1)
        }
        return null
    }

    private fun normalizePluralWeekdays(text: String): String {
        val withParity = evenWeekdays.replace(text, "هر شنبه و دوشنبه و چهارشنبه")
            .let { oddWeekdays.replace(it, "هر یکشنبه و سه شنبه و پنجشنبه") }
        return pluralWeekdays.replace(withParity) { m ->
            val days = Regex("($weekdays) ?ها").findAll(m.value).map { it.groupValues[1] }.toList()
            if (days.isEmpty()) m.value else "هر " + days.joinToString(" و ")
        }
    }

    private val clock = SpokenClock.clock
    private val timeRangeSpan = Regex("(?<!\\S)(?:از|بین) (ساعت (?:$num|[0-9]{1,2}(?::[0-9]{1,2})?)(?: و (?:نیم|ربع|$num دقیقه))?(?: (?:صبح|ظهر|عصر|شب|بعدازظهر|بامداد))?) تا (?:ساعت )?(?:$num|[0-9]{1,2}(?::[0-9]{1,2})?)(?: و (?:نیم|ربع|$num دقیقه))?(?: (?:صبح|ظهر|عصر|شب|بعدازظهر|بامداد))?(?!\\S)")
    private val subtaskClause = Regex("(?:^| )(?:با|دارای|شامل) (?:زیرکار(?:های|هاش)?|مراحل(?:ش)?|چک[ ‌]?لیست(?:ش)?|موارد(?:ش)?|آیتم(?:‌| )?های(?:ش)?) ([^،؛.\\n]+?)(?=$| برای | توی | در | ساعت | اولویت | یادآور | با (?:تگ|برچسب)| فوری| خیلی فوری| مهم| ضروری| فردا| امروز| پس[ ‌]?فردا| امشب| هفته| ماه| تا | @)")
    private val spokenTagClause = Regex("(?:^| )(?:با|دارای) (?:تگ|برچسب)(?:[ ‌]?های)? ([^،؛.\\n]+?)(?=$| برای | توی | در | ساعت | اولویت | یادآور | با (?:زیرکار|مراحل|چک[ ‌]?لیست|موارد|آیتم)| دارای | شامل | فوری| خیلی فوری| مهم| ضروری| فردا| امروز| پس[ ‌]?فردا| امشب| هفته| ماه| تا | @)")
    private val malformedTime = Regex("(?<!\\S)[0-9]+:[0-9]+(?!\\S)")
    private val offset = SpokenAlert.offset
    private val remind = SpokenAlert.remind
    private val priorityTerms = linkedMapOf(
        "urgent" to "(?:خیلی )?فوری(?:ه| است)?|ضروری(?:ه)?|اولویت اول|p1",
        "high" to "(?:خیلی )?مهم(?:ه)?|(?:با )?اولویت بالا(?:یی)?(?: داره)?|p2",
        "low" to "(?:با )?اولویت پایین(?:ی)?(?: داره)?|کم اهمیت|p4",
        "normal" to "(?:با )?اولویت (?:معمولی|متوسط)|p3"
    ).mapValues { Regex("(?<!\\S)(?:${it.value})(?!\\S)") }
    private val verb = Regex("(?:کنم|کنیم|کنی|کنید|کنه|کنن|کن|بدم|بدهم|بدیم|بدهیم|بده|بدید|بدن|بگیرم|بگیریم|بگیر|بگیره|بزنم|بزنیم|بزن|بزنه|بخرم|بخریم|بخر|بخره|بخرد|بفرستم|بفرستیم|بفرست|بفرسته|بفرستد|برم|بروم|بریم|برو|بره|ببرم|ببریم|ببره|بیارم|بیاریم|بیاره|بنویسم|بنویسیم|بنویس|بنویسه|دارم|داریم|داره|ببینم|ببینیم|ببینه|بندازم|بشه|میشه|باشه|بخونم|بخونیم|بخونه|بذار|بگذارم|بذارم|بذاره|بزارم|بزاریم|بپردازم|بپردازیم|بپردازه|بپرسم|بپرسیم|بپرسمش|بگم|بگویم|بگه|بکشم|ببندم|بسازم|بسازیم|بسازه|برگردم|برگردونم|بفروشم|بفروشیم|بفروشه|بدمش|بگیرمش|بفرستمش|بخونمش|ببینمش|بنویسمش|بشم|بشورم|بچینم|فوریه|مهمه|ضروریه)$")
    private val newStart = Regex("^(?:$relative|برای |پروژه |توی پروژه |تو پروژه |#|هر |ماهانه |ماهیانه |هفتگی |روزانه |سالانه |فصلی |یک روز در میان |یه روز در میان |با [^ ]+ (?:تماس|صحبت)|خرید |پرداخت |ارسال |بررسی |تماس |جلسه |طراحی |زنگ )")
    private val destHeader = Regex("^(?:(?:برای|واسه|توی|تو|در|داخل|بدون) )?(?:پروژه |سکشن |section |#|/)")
    private val standaloneNominal = Regex("(?:^| )(?:جلسه|خرید|پرداخت|ارسال|بررسی|تماس|زنگ|طراحی|گزارش|فاکتور|پوستر|پیام|پیامک|پیغام|ایمیل|تمدید|تایید|تأیید|تحویل|واریز|دریافت|چاپ|امضا|آپدیت|به‌روزرسانی|رزرو|لغو|کار|تسک)(?: |$)")
    private val commToken = Regex("\uE000[0-9]+\uE001")
    private val onlyJoins = Regex("(?:و )*+و")
    private val separators = Regex("\\s*(?:[،,؛;.!؟\\n]+|(?<!\\S)(?:و )?(?:بعدش|بعد از اون|بعد از آن|همچنین|کار بعدی|تسک بعدی|مورد بعدی|یکی دیگه|کار دیگه|تسک دیگه|بعد هم|سپس|در ادامه)(?!\\S))\\s*")

    // A pause from the recognizer after a date or time is not a task boundary.
    private val scheduleOnly = Regex("(?:$relative )?${SpokenClock.expression}")
    private val partOnly = Regex("(?:$relative )?${DayParts.phrase}")
    private fun schedule(value: String): Boolean {
        val bare = value.removePrefix("تا ").trim()
        return datePattern.matches(bare) || partOnly.matches(bare) || repeatSpan.matches(bare) ||
            (scheduleOnly.matches(bare) && (bare.contains("ساعت ") || bare.contains(":")))
    }

    private fun split(input: String, sectionKeys: Set<String>, probeHeader: (String) -> Discourse.Route): List<String> {
        val parts = mutableListOf<String>()
        val withSections = if (sectionKeys.isEmpty()) input else input.replace(Regex("(?<!\\S)((?:بخش|قسمت) +)(\\S+)")) { m ->
            if (Persian.key(m.groupValues[2]) in sectionKeys) "؛${m.value}" else m.value
        }
        val prepared = withSections.replace(Regex("بعد[ ‌]*از[ ‌]*ظهر"),"بعدازظهر").replace("پروژهٔ","پروژه").replace("پروژه‌ی","پروژه").replace("سکشنِ","سکشن")
            .replace(Regex("(?i)(?<!\\S)(?:و )?(?:حالا |بریم سراغ |بعدش )?((?:(?:بدون|توی|تو|در|واسه|برای|داخل) )?(?:پروژه |سکشن |section |/[^0-9])|(?:(?:بدون|توی|تو|در|واسه|برای|داخل) )(?:بخش |قسمت ))"),"؛$1")
            .replace(Regex("(?<!\\S)(?:و )?(?:کار|تسک) (?:اول|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم)(?= )"),"؛")
            .replace(Regex("(?:^|\\s)(?:بعدش هم|بعد از اون|بعد از آن|از اون طرف|به علاوه|کار بعدی|تسک بعدی|یکی دیگه هم|مورد بعدی|سپس|در ادامه) "),"؛")
            .replace(Regex("(کنم|بگیرم|بخرم|بدم|بزنم|بفرستم|بکشم|بشورم|بچینم|بگیریم|کنیم|دارم|بذارم|بنویسم) +(?!(?:و|که|تا|برای|قبل|بعد|فوری|مهم|ساعت|اولویت|هم|رو|را|یادم|از|توی|تو|در|روی|چون|اگر|وقتی|هفته|ماه|سال|آخر|اخر|پایان|هر|ماهانه|ماهیانه|هفتگی|روزانه|سالانه|فصلی|دارای|شامل)\\b|با\\s+(?:زیرکار|مراحل|چک[ ‌]?لیست|موارد|آیتم|تگ|برچسب)|(?:به|با)\\s+(?!(?:\\S+\\s+){1,3}(?:تماس|زنگ|پیام|ایمیل|صحبت)))(?=\\p{L})"), "$1؛ ")
            .replace(Regex("(کنم|بگیرم|بخرم|بدم|بزنم|بفرستم|برم) +(?=(?:فردا|امروز|پس.?فردا|برای پروژه|$weekdays) )"), "$1، ")
            .replace("بعد از ظهر", "بعدازظهر")
            .replace(Regex("[،,]\\s*نه\\s+(?:ببخشید\\s*)?[،,]?"), " نه ببخشید ")
        for (chunk in prepared.split(separators)) {
            val normalizedChunk = normalizePluralWeekdays(Persian.normalize(chunk).trim().removePrefix("و "))
            val phrase = SpokenClock.expandQuarter(normalizedChunk)
                .replace(Regex("^(?:بعدش|همچنین|سپس|بعد هم) +"),"")
            if (phrase.isBlank() || onlyJoins.matches(phrase)) continue
            val current = StringBuilder()
            var endsAction = false
            for (word in SpokenClock.clauses(phrase,countdown,datePattern,repeatSpan)) {
                val tail = word.trim()
                if (onlyJoins.matches(tail)) continue
                val sharedWeek = !endsAction && weekday.matchAt(tail,0) != null &&
                    weeklyPrefix.containsMatchIn(current.takeLast(96))
                val metadata = sharedWeek || offset.matches(tail) || remind.matches(tail) ||
                    Regex("^(?:اولویت(?:ش)?|فوری|خیلی فوری|مهمه?|ضروریه?)(?: |$)").containsMatchIn(tail) ||
                    tail.startsWith("نیم") || tail.startsWith("ربع") ||
                    (!endsAction && schedule(tail))
                val hasNominalTask = current.isNotBlank() && standaloneNominal.containsMatchIn(current)
                val tailAction = tail.replace(commToken, "").trim()
                val predicateTail = verb.containsMatchIn(tailAction) && tailAction.split(' ').size <= 4 && !standaloneNominal.containsMatchIn(tailAction)
                val shouldSplit = current.isNotBlank() && !metadata && (
                    endsAction ||
                    destHeader.containsMatchIn(tail) ||
                    (hasNominalTask && !predicateTail && (newStart.containsMatchIn(tail) || SpokenClock.startsAction(tail)))
                )
                if (shouldSplit) {
                    parts += current.toString()
                    current.clear()
                    endsAction = false
                }
                // All verb alternatives end at the end of a single word. Only
                // the new clause can determine the suffix of the combined text.
                if (current.isNotEmpty()) current.append(" و ")
                current.append(tail)
                if (!metadata) endsAction = verb.containsMatchIn(tailAction)
            }
            if (parts.isNotEmpty() && (offset.matches(current) || remind.matches(current) || priorityTerms.values.any { it.matches(current) })) {
                parts[parts.lastIndex] += " $current"
            } else if (current.isNotEmpty()) parts += current.toString()
        }
        val joined = mutableListOf<String>()
        for ((i,part) in parts.withIndex()) {
            val previous = joined.lastOrNull()
            val prevAction = previous?.replace(commToken, "")?.trim().orEmpty()
            val prevNoVerb = previous != null && !verb.containsMatchIn(prevAction)
            val laterSuppliesVerb = prevNoVerb && !standaloneNominal.containsMatchIn(previous!!) &&
                !verb.containsMatchIn(part.replace(commToken, "").trim()) &&
                !destHeader.containsMatchIn(part) && !standaloneNominal.containsMatchIn(part) && run {
                var j = i + 1
                var found = false
                while (j < parts.size && !destHeader.containsMatchIn(parts[j]) && !standaloneNominal.containsMatchIn(parts[j])) {
                    if (verb.containsMatchIn(parts[j].replace(commToken, "").trim())) { found = true; break }
                    j++
                }
                found
            }
            val routeForTail = if (previous != null && !destHeader.containsMatchIn(previous) && destHeader.containsMatchIn(part) &&
                (part.startsWith("برای ") || part.startsWith("واسه ") || part.startsWith("توی ") ||
                 part.startsWith("تو ") || part.startsWith("در ") || part.startsWith("داخل "))) {
                val r = probeHeader(part)
                val prefixPart = (if (r.text.isEmpty()) part else part.removeSuffix(r.text)).trim()
                val hadAnd = prefixPart.endsWith(" و") || r.text.startsWith("و ")
                val after = r.text.removePrefix("و ").trim()
                val afterNoSched = after.replace(clock, "").replace(datePattern, "").replace(repeatSpan, "").trim()
                if (after.isEmpty() || (hadAnd && (afterNoSched.isEmpty() || verb.matches(afterNoSched)))) r else null
            } else null
            val hoistDest = previous != null && (routeForTail != null || (prevNoVerb && !destHeader.containsMatchIn(previous) &&
                !standaloneNominal.containsMatchIn(previous) && destHeader.containsMatchIn(part) &&
                (part.startsWith("برای ") || part.startsWith("واسه ") || part.startsWith("توی ") ||
                 part.startsWith("تو ") || part.startsWith("در ") || part.startsWith("داخل ") ||
                 verb.containsMatchIn(part) || datePattern.containsMatchIn(part) || repeatSpan.containsMatchIn(part))))
            val afterSection = part.replace(Regex("^(?:(?:در|توی|تو|داخل|برای) )?(?:سکشن|بخش|قسمت|section) +\\S+\\s*"), "").trim()
            val isSectionAndVerbTail = previous != null && prevNoVerb && afterSection != part &&
                (afterSection.isEmpty() || (verb.containsMatchIn(afterSection) && afterSection.split(' ').size <= 3))
            if (hoistDest && previous != null) {
                val route = routeForTail ?: probeHeader(part)
                val rawPrefix = (if (route.text.isEmpty()) part else part.removeSuffix(route.text)).trim()
                val hadAnd = routeForTail != null && rawPrefix.endsWith(" و") && !route.text.startsWith("و ")
                val headerPrefix = if (routeForTail != null) rawPrefix.removeSuffix(" و").trim() else rawPrefix
                val tailText = if (hadAnd && route.text.isNotBlank()) "و ${route.text}" else route.text
                joined[joined.lastIndex] = listOf(headerPrefix, previous, tailText).filter { it.isNotBlank() }.joinToString(" ")
            } else if (previous != null && (
                schedule(previous) ||
                (i == parts.lastIndex && schedule(part)) ||
                laterSuppliesVerb ||
                isSectionAndVerbTail ||
                (prevNoVerb && !destHeader.containsMatchIn(part) && (
                    part.startsWith("رو ") || part.startsWith("را ") || part.startsWith("تا ") ||
                    part.startsWith("باید ") || part.startsWith("نباید ") || part.startsWith("می خوام ") || part.startsWith("می خواهم ") ||
                    (verb.containsMatchIn(part) && !standaloneNominal.containsMatchIn(part) && part.split(' ').size <= 4)
                ))
            )) {
                joined[joined.lastIndex] = "$previous $part"
            } else joined += part
        }
        // Each weekday needs its own recurrence series and the same task body.
        return joined.flatMap { part ->
            val group = weeklyList.find(part)
            if (group == null) listOf(part) else group.value.removePrefix("هر ").split(" و ")
                .distinctBy(Persian::key).map { part.replaceRange(group.range,"هر $it") }
        }
    }

    private data class Hit(val id: String, val text: String, val explicit: Boolean, val score: Int)
    private fun projectHits(text: String, index: VocabularyIndex): List<Hit> {
        if (index.projects.isEmpty()) return emptyList()
        // Anchor to complete words so a project called «کار» never matches «کارخانه».
        val words = text.replace("#", " # ").split(' ').filter(String::isNotBlank)
        val spans = LinkedHashMap<String,String>(words.size * 4)
        for (i in words.indices) {
            var compact = ""
            for (j in i..minOf(i + 6, words.lastIndex)) {
                compact += words[j]
                spans[compact] = words.subList(i,j+1).joinToString(" ")
            }
        }
        val bestExact = HashMap<String, String>()
        val bestLoose = HashMap<String, String>()
        val keywordHits = HashMap<String, MutableSet<String>>()
        val inferredHits = HashMap<String, MutableSet<String>>()
        for ((spanKey, spanText) in spans) {
            index.exactNameIdsByKey[spanKey]?.forEach { pid ->
                val prev = bestExact[pid]
                if (prev == null || spanText.length > prev.length) bestExact[pid] = spanText
            }
            val looseKey = Persian.looseKey(spanKey)
            index.looseNameIdsByKey[looseKey]?.forEach { pid ->
                val prev = bestLoose[pid]
                if (prev == null || spanText.length > prev.length) bestLoose[pid] = spanText
            }
            index.keywordIdsByKey[spanKey]?.forEach { pid ->
                keywordHits.getOrPut(pid) { HashSet() }.add(spanText)
            }
            index.inferredIdsByKey[spanKey]?.forEach { pid ->
                inferredHits.getOrPut(pid) { HashSet() }.add(spanText)
            }
        }
        val touched = HashSet<String>(bestExact.size + bestLoose.size + keywordHits.size + inferredHits.size)
        touched.addAll(bestExact.keys)
        touched.addAll(bestLoose.keys)
        touched.addAll(keywordHits.keys)
        touched.addAll(inferredHits.keys)
        if (touched.isEmpty()) return emptyList()
        return touched.map { pid ->
            val best = bestExact[pid] ?: bestLoose[pid]
            if (best != null) {
                val marked = text.contains("#$best") || text.contains("پروژه $best") || text.contains("برای $best")
                // Keep ordinary nouns in the title, e.g. «خرید نان» or «نظافت خانه».
                Hit(pid, best, true, if (marked) 1000 else 500)
            } else {
                val keys = keywordHits[pid]
                if (!keys.isNullOrEmpty()) Hit(pid, "", false, 100 + keys.size.coerceAtMost(100))
                else Hit(pid, "", false, inferredHits.getValue(pid).size.coerceAtMost(50))
            }
        }.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.text.length })
    }

    internal fun resolveDateTime(expr: String, today: LocalDate, prefs: Map<String, String>): Pair<LocalDate?, LocalTime?>? {
        val norm = SpeechText.normalizeCompounds(expr)
            .replace(Regex("[،,]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (norm.isBlank()) return null
        val probe = parse("$norm پیگیری", today, emptyList(), voice = true, schedulePrefs = prefs).singleOrNull()
        if (probe != null && !probe.needsReview && probe.ambiguousHour == null && (probe.date != null || probe.time != null)) {
            if (probe.defaultedTime && probe.time != null && DayParts.span.find(norm) == null && !norm.contains("امشب")) {
                return probe.date to null
            }
            return probe.date to probe.time
        }
        return null
    }

    fun parse(input: String, today: LocalDate, projects: List<Vocabulary>, currentProject: String? = null,
              defaultDay: LocalDate? = null, sections: List<Section> = emptyList(), initialSection: String? = null,
              compact: Boolean = true, voice: Boolean = false, now: LocalTime? = null, schedulePrefs: Map<String,String>? = null): List<Suggestion> {
        val vocabIndex = VocabularyIndex(projects, sections)
        val discourse = Discourse.withIndex(vocabIndex,currentProject,initialSection)
        val rawInput = if (voice) SpeechText.normalizeColloquial(input) else SpeechText.normalizeCompounds(input)
        val transcript = (if (voice) SpeechText.taskBatch(rawInput,discourse.destinationKeys) else rawInput).replace(dashed,"$1/$2/$3")
        val speech = Communication(transcript,discourse.destinationKeys)
        val corrected = SpokenClock.repair(speech.protect(transcript))
            .replace(Regex("[،,]\\s*نه\\s*[،,]\\s*(?=$relative(?!\\S))"), " نه ببخشید ")
        val parts = split(discourse.prepare(corrected), discourse.sectionKeys) { chunk ->
            Discourse.withIndex(vocabIndex, currentProject, initialSection).route(chunk)
        }
        var seriesDay: LocalDate? = null
        var seriesOwner: Triple<String?,String?,String?>? = null
        var pending = ""
        return parts.mapIndexedNotNull { index,part ->
            if (voice && SpeechText.ghostTask(part)) return@mapIndexedNotNull null
            val inline = Regex("^(.+?) (#[^ ]+)(.*)$").matchEntire(part)
            val route = discourse.route(inline?.let { "${it.groupValues[2]} ${it.groupValues[1]}${it.groupValues[3]}" } ?: part)
            val original = pending + part
            var text = pending + route.text
            if (index < parts.lastIndex && schedule(text.trim())) {
                pending = text.trim() + " "
                return@mapIndexedNotNull null
            }
            pending = ""
            if (text.isBlank() || text in listOf("خب","خوب","بدون","حالا","بریم سراغ","بعدش","و")) return@mapIndexedNotNull null
            if (voice && SpeechText.ghostTask(text)) return@mapIndexedNotNull null
            val warnings = mutableListOf<String>()
            if ("بعدا" in text.split(' ') || text.contains("باهاش")) warnings += "زمان یا مخاطب را بررسی کنید"
            val hits = if (route.pinned) emptyList() else projectHits(text,vocabIndex)
            val best = hits.firstOrNull()
            val tied = best != null && hits.drop(1).any { it.score == best.score && !(it.text.isNotEmpty() && best.text != it.text && best.text.contains(it.text)) }
            val owner = when {
                tied -> null
                route.pinned -> route.project
                best?.explicit == true || (best?.score ?: 0) >= 100 -> best?.id
                else -> route.project ?: best?.id
            }
            if (tied) warnings += "پروژه را انتخاب کنید"
            if (route.warning.isNotEmpty()) warnings += route.warning
            var chosenSection = route.section
            if (chosenSection == null && vocabIndex.availableSections.isNotEmpty()) {
                val secCandidates = owner?.let { vocabIndex.sectionsByProject[it].orEmpty() } ?: vocabIndex.availableSections
                val secRegex = Regex("(?<!\\S)(?:(?:در|توی|تو|داخل|برای) )?(?:سکشن|بخش|قسمت|section) +(\\S+(?: +\\S+){0,2})")
                for (sm in secRegex.findAll(text)) {
                    val tailWords = sm.groupValues[1].trim().split(' ')
                    val matchedSec = (tailWords.indices.reversed()).firstNotNullOfOrNull { len ->
                        val cand = tailWords.take(len + 1).joinToString(" ")
                        val k = Persian.key(cand)
                        val lk = Persian.looseKey(cand)
                        secCandidates.singleOrNull { Persian.key(it.name) == k || Persian.looseKey(it.name) == lk }?.let { it to cand }
                    }
                    if (matchedSec != null) {
                        chosenSection = matchedSec.first.id
                        val fullPhrase = sm.value.substringBefore(sm.groupValues[1]) + matchedSec.second
                        text = text.replaceFirst(fullPhrase, " ").replace(Regex("\\s+"), " ").trim()
                        break
                    }
                }
            }
            val tags = Regex("(?<!\\S)@([^ ]+)").findAll(text).map { it.groupValues[1] }.toMutableList()
            text = text.replace(Regex("(?<!\\S)@[^ ]+")," ")
            spokenTagClause.find(text)?.let { tm ->
                val rawTags = tm.groupValues[1].trim()
                tags += rawTags.split(Regex("(?:\\s+و\\s+|\\s*[،,]\\s*)"))
                    .map { it.trim().removePrefix("@").removeSuffix(" باشه").removeSuffix(" هست").trim() }
                    .filter { it.isNotBlank() && it.length <= 40 }
                text = text.removeRange(tm.range).replace(Regex("\\s+"), " ").trim()
            }
            val distinctTags = tags.distinct()
            val extractedSubtasks = mutableListOf<String>()
            subtaskClause.find(text)?.let { sm ->
                val rawSubs = sm.groupValues[1].trim()
                extractedSubtasks += rawSubs.split(Regex("(?:\\s+و\\s+|\\s*[،,]\\s*)"))
                    .map { it.trim().removeSuffix(" باشه").removeSuffix(" هستن").removeSuffix(" هست").trim() }
                    .filter { it.isNotBlank() }
                text = text.removeRange(sm.range).replace(Regex("\\s+"), " ").trim()
            }
            // Handle natural time ranges like «از ساعت ۳ تا ۵ عصر» by keeping start time cleanly
            text = timeRangeSpan.replace(text) { rm ->
                val rangeTailPeriod = Regex("(صبح|ظهر|عصر|شب|بعدازظهر|بامداد)$").find(rm.value)?.groupValues?.get(1)
                val startPart = rm.groupValues[1].trim()
                if (rangeTailPeriod != null && !Regex("(صبح|ظهر|عصر|شب|بعدازظهر|بامداد)").containsMatchIn(startPart)) {
                    "$startPart $rangeTailPeriod"
                } else startPart
            }
            val priority = priorityTerms.entries.firstOrNull { it.value.containsMatchIn(text) }
            if (priority != null) text = text.replace(priority.value," ")
            // Unwrap natural Iranian reminder/task frames before SpokenAlert.remind strips «یادآور».
            val spokenFrameWithSchedule = Regex("^(?:(?:سلام|خب|ببین|راستی|اگه میشه|اگه می‌شه|لطفاً|لطفا|برام|واسم|بهم|می‌خواستم|می‌خوام|می‌شه) +)*(?:یه |یک )?(کار|تسک|یادآوری|یادآور|یادداشت)(?: جدید| تازه)? (?:برای|واسه) (.+?) (?:بذار|بگذار|ثبت کن|اضافه کن|بنویس|ایجاد کن|تنظیم کن)(?: که)? +(.+)$")
            spokenFrameWithSchedule.matchEntire(text)?.let { fm ->
                val kind = fm.groupValues[1]
                val sched = fm.groupValues[2].trim()
                val rest = fm.groupValues[3].trim()
                text = if (kind.startsWith("یادآور")) "$sched یادآور بذار $rest" else "$sched $rest"
            }
            val spokenFrameSimple = Regex("^(?:(?:سلام|خب|ببین|راستی|اگه میشه|اگه می‌شه|لطفاً|لطفا|برام|واسم|بهم|می‌خواستم|می‌خوام|می‌شه) +)*(?:(?:(?:یه |یک )?(?:کار|تسک|یادآوری|یادآور|یادداشت)(?: جدید| تازه)? +)(?:برام |واسم )?(?:بذار|بگذار|ثبت کن|اضافه کن|بنویس|ایجاد کن|یادداشت کن|تنظیم کن)|(?:برام |واسم )(?:بذار|بگذار)|(?:ثبت کن|اضافه کن|بنویس|ایجاد کن|یادداشت کن)|(?:بذار|بگذار) که)(?: که)? +(.+)$")
            spokenFrameSimple.matchEntire(text)?.let { fm ->
                val hasRem = text.contains("یادآور")
                val rest = fm.groupValues[1].trim()
                text = if (hasRem) "یادآور بذار $rest" else rest
            }
            val leads = offset.findAll(text).map { SpokenAlert.minutes(it) }.distinct().toMutableList()
            text = text.replace(offset," ")
            if ((leads.isEmpty() && remind.containsMatchIn(text)) || SpokenAlert.atDue.containsMatchIn(text)) leads.add(0)
            text = text.replace(remind," ").replace(Regex("\\s+")," ").trim()
                .replace(Regex("(?: و)++$"),"")
            val recurrence = extractRecurrence(text)
            val freq = recurrence?.freq
            val freqInterval = recurrence?.interval ?: 1
            val solarMonthDay = recurrence?.solarMonthDay
            if (recurrence != null) text = recurrence.body.replace(Regex("\\s+"), " ").trim()
            val timers = countdown.findAll(text).take(2).toList()
            val timer = timers.firstOrNull()
            if (timer != null) {
                val head = text.substring(0, timer.range.first).replace(Regex("(?<!\\S)تا\\s+$"), " ")
                text = head + " " + text.substring(timer.range.last + 1)
            }
            val dated = extractDate(text,today)
            val scope = Triple(owner,route.proposed,chosenSection)
            val followUp = seriesOwner == scope && SpokenClock.startsAction(text)
            var day = if (followUp) seriesDay ?: defaultDay else defaultDay
            if (dated != null) {
                day = dated.day
                dated.warning?.let { warnings += it }
                text = dated.body
            }
            var at: LocalTime? = null
            var ambiguous: Int? = null
            // Always normalize a leading period before a clock, e.g. «صبح ساعت ۸».
            text = text.replace(Regex("(?<!\\S)(${DayParts.phrase}) +ساعت +(${SpokenClock.num}(?::[0-9]{1,2}| و (?:نیم|ربع|${SpokenClock.num} دقیقه))?)(?!\\S)")) { m ->
                val period = when (DayParts.key(m.groupValues[1])) {
                    "early", "morning" -> "صبح"
                    "evening" -> "عصر"
                    "night" -> "شب"
                    else -> m.groupValues[1]
                }
                "ساعت ${m.groupValues[2]} $period"
            }
            val clocks = clock.findAll(text).filter { m ->
                val (_,_,digits,fraction,period) = m.destructured
                m.groupValues[1].isNotBlank() || digits.isNotEmpty() || period.isNotEmpty() || fraction in listOf("نیم","ربع")
            }.take(2).toList()
            if (clocks.size > 1) warnings += "بیش از یک ساعت شنیده شد؛ موعد را بررسی کنید"
            val match = clocks.firstOrNull()
            if (match != null) {
                val (_,hour,digits,fraction,period) = match.destructured
                var h = number(hour) ?: -1
                val minute = digits.toIntOrNull() ?: when(fraction) { "نیم" -> 30; "ربع" -> 15; else -> number(fraction.removeSuffix(" دقیقه")) ?: 0 }
                val tonight = dated?.tonight == true
                val dawn = period == "بامداد"
                val explicitPm = period in listOf("عصر", "شب", "بعدازظهر") || (period == "ظهر" && h in listOf(12, 1, 2, 3, 4))
                val explicitAm = dawn || period in listOf("صبح", "قبل از ظهر") || (period == "ظهر" && h in 9..11)
                val (contextPm, contextAm) = if (period.isEmpty()) {
                    val hasBothCues = !tonight && text.contains("عصر ") && text.contains("صبح ")
                    if (hasBothCues) {
                        val pmPos = text.lastIndexOf("عصر ", match.range.first).takeIf { it >= 0 } ?: text.indexOf("عصر ")
                        val amPos = text.lastIndexOf("صبح ", match.range.first).takeIf { it >= 0 } ?: text.indexOf("صبح ")
                        val dPm = kotlin.math.abs(match.range.first - pmPos)
                        val dAm = kotlin.math.abs(match.range.first - amPos)
                        (dPm <= dAm) to (dAm < dPm)
                    } else {
                        (tonight || text.contains("عصر ")) to text.contains("صبح ")
                    }
                } else false to false
                val pm = explicitPm || (tonight && !dawn) || contextPm
                val am = explicitAm || contextAm
                if (h in 1..12 && !pm && !am && period.isEmpty() && digits.isEmpty()) ambiguous = h
                val compatible24 = (pm && h in 13..23) || (am && h == 0)
                if (pm && am || period.isNotEmpty() && h !in 1..12 && !compatible24 || tonight && period == "ظهر") h = -1
                if (pm && h in 1..11) h += 12
                if ((am || period == "شب" || tonight) && h == 12) h = 0
                if (tonight && (h == 0 || dawn && h in 1..11) && day != null) {
                    day = day.plusDays(1).takeIf { SolarDate.supports(it) }
                    if (day == null) warnings += "تاریخ را بررسی کنید"
                }
                at = runCatching { LocalTime.of(h,minute) }.getOrNull()
                if (at != null) {
                    val head = text.substring(0, match.range.first).replace(Regex("(?<!\\S)تا\\s+$"), " ")
                    text = head + " " + text.substring(match.range.last + 1)
                } else {
                    ambiguous = null
                    warnings += "ساعت را بررسی کنید"
                }
            }
            var checkTimer = false
            if (timer != null) {
                val (amount, rawUnit, extra, quarter) = timer.destructured
                val unit = rawUnit.removeSuffix("ه")
                val scale = if (unit == "ساعت") 60 else 1
                val additional = when {
                    quarter.isNotEmpty() -> 0
                    extra.isEmpty() -> 0
                    unit != "ساعت" || amount in listOf("نیم","ربع") -> -1
                    extra == "نیم" -> 30
                    extra == "ربع" -> 15
                    else -> number(extra.removeSuffix(" دقیقه")) ?: -1
                }
                val delta = if (quarter.isNotEmpty()) (if (quarter.startsWith("سه")) 45 else 15) else additional + when (amount) {
                    "ربع" -> scale/4
                    "نیم" -> scale/2
                    else -> (number(amount) ?: 0)*scale
                }
                val target = now?.let { today.atTime(it).withSecond(0).withNano(0).plusMinutes(delta.toLong()) }
                if (target != null && SolarDate.supports(target.toLocalDate()) && delta > 0 && additional in 0..59 &&
                    timers.size == 1 && dated == null && clocks.isEmpty() && freq == null) {
                    day = target.toLocalDate()
                    at = target.toLocalTime()
                } else {
                    checkTimer = true
                    warnings += "ساعت را بررسی کنید"
                }
            }
            if (dated == null && solarMonthDay != null) {
                val intervalPart = if (freqInterval > 1) ";INTERVAL=$freqInterval" else ""
                val solarRule = "FREQ=MONTHLY$intervalPart;BYMONTHDAY=$solarMonthDay;X-CAL=SOLAR"
                val firstOccurrence = Recurrence.firstOnOrAfter(today, solarRule, now, at)
                if (firstOccurrence != null) day = firstOccurrence
                else warnings += "تاریخ را بررسی کنید"
            } else if (day == null && (at != null || freq != null) && dated == null) {
                day = today
            }
            val malformed = malformedTime.findAll(text).any { !clock.matches(it.value) }
            if (malformed) warnings += "ساعت را بررسی کنید"
            val checkDate = (dated != null || solarMonthDay != null) && day == null
            var defaulted = false
            var conflict = false
            var bands = emptyList<String>()
            val explicitLead = leads.isNotEmpty()
            if (schedulePrefs != null && !checkDate && !checkTimer && !malformed && (match == null || at != null)) {
                val current = now ?: LocalTime.MIDNIGHT
                if (at == null) {
                    val periods = DayParts.span.findAll(text).filter { m ->
                        text.substring(0,m.range.first).trimEnd().substringAfterLast(' ') != "از" &&
                            !text.substring(m.range.last+1).trimStart().startsWith("تا ")
                    }.toList()
                    bands = periods.map { DayParts.key(it.value) } + if (dated?.tonight == true) listOf("night") else emptyList()
                    conflict = bands.distinct().size > 1
                    if (conflict) warnings += "ساعت را بررسی کنید"
                    val key = bands.firstOrNull() ?: "default"
                    if (!conflict && (bands.isNotEmpty() || explicitLead || schedulePrefs["undated"] == "on" || (dated != null && freq == null))) {
                        val preferred = DayParts.clock(schedulePrefs,key)
                        day = day ?: today
                        if (day == today && dated == null && solarMonthDay == null && bands.isNotEmpty() && preferred <= current && SolarDate.supports(today.plusDays(1))) day = today.plusDays(1)
                        at = DayParts.fallback(day,today,current,preferred)
                        if (periods.isNotEmpty()) text = DayParts.span.replace(text," ")
                        defaulted = true
                    }
                } else if (dated == null && solarMonthDay == null && timer == null && day == today && ambiguous == null && at <= current && SolarDate.supports(today.plusDays(1))) {
                    day = today.plusDays(1)
                }
                if (at != null && day != null && (!defaulted || bands.isNotEmpty() || explicitLead)) {
                    val offsets = DayParts.offsets(schedulePrefs,leads)
                    leads.clear(); leads.addAll(offsets)
                }
            }
            val minutes = leads.firstOrNull()
            seriesDay = day.takeIf { at != null && (!defaulted || dated != null || solarMonthDay != null) }
            seriesOwner = scope
            val intervalPart = if (freqInterval > 1) ";INTERVAL=$freqInterval" else ""
            val repeat = when {
                freq == null -> null
                freq == "روز" -> "FREQ=DAILY$intervalPart"
                freq == "ماه" && solarMonthDay != null -> "FREQ=MONTHLY$intervalPart;BYMONTHDAY=$solarMonthDay;X-CAL=SOLAR"
                freq == "ماه" && dated?.hasNamedMonth == true && day != null -> "FREQ=MONTHLY$intervalPart;BYMONTHDAY=${SolarDate.from(day).day};X-CAL=SOLAR"
                freq == "ماه" -> "FREQ=MONTHLY$intervalPart;BYMONTHDAY=${day?.dayOfMonth ?: today.dayOfMonth}"
                freq == "سال" && dated?.hasNamedMonth == true && day != null -> {
                    val s = SolarDate.from(day)
                    "FREQ=YEARLY$intervalPart;BYMONTH=${s.month};BYMONTHDAY=${s.day};X-CAL=SOLAR"
                }
                freq == "سال" -> "FREQ=YEARLY$intervalPart"
                freq == "هفته" -> "FREQ=WEEKLY$intervalPart;BYDAY=${Recurrence.weekday(day ?: today)}"
                else -> "FREQ=WEEKLY$intervalPart;BYDAY=${Recurrence.weekday(day ?: today)}"
            }
            if (minutes != null && at == null) warnings += "برای یادآوری ساعت تعیین کنید"
            var title = text.replace(Regex("\\s+")," ").trim()
            val wrapperPattern = Regex("^(?:(?:سلام|خب|ببین|راستی|اگه میشه|اگه می‌شه|لطفاً|لطفا|برام|واسم|بهم|می‌خواستم|می‌خوام|می‌شه) +)*(?:یه |یک )?(?:کار|تسک|یادآوری|یادآور|یادداشت)(?: جدید| تازه)? (?:بذار|بگذار|ثبت کن|اضافه کن|بنویس|ایجاد کن|یادداشت کن|تنظیم کن)(?: (?:برای|واسه))?(?: که)? +")
            title = title.replace(wrapperPattern, "").trim()
            title = title.replace(Regex("^(?:می‌خوام |می‌خواهم |بهم )?(?:یادم بنداز(?:ی)?|یادآوری کن(?:ی)?|خبر بد(?:ه|ی))(?: که)? +"), "").trim()
            val leadFillers = listOf(
                "حواسم باشه ", "یادت باشه ", "یادم باشه ", "یادت نره ", "یادم نره ",
                "فراموش نکنم ", "فراموش نکن ", "یادم بیار ", "بهم خبر بده ",
                "برنامه‌ام اینه که ", "برنامه ام اینه که ", "برنامه‌م اینه که ", "موضوع اینه که ",
                "برام ثبت کن ", "برام یادداشت کن ", "برام بنویس ", "یه یادآوری بذار ",
                "یادداشت کن که ", "یادداشت کن ", "توی لیست بذار ", "بهم یادآوری کن ", "یادم بنداز ",
                "قرار شد که ", "قرار شد ", "قراره که ", "قراره ", "لازمه که ", "لازمه ",
                "می‌خوام که ", "حتماً ", "حتما ", "لطفاً ", "لطفا ", "برای که ", "واسه که ", "که "
            )
            var stripped = true
            while (stripped) {
                stripped = false
                for (lead in leadFillers) {
                    if (title.startsWith(lead)) {
                        title = title.removePrefix(lead).trimStart()
                        stripped = true
                    }
                }
            }
            title = title
                .replace(Regex(" (?:رو )?(?:برام |واسم )?(?:ثبت کن|یادآوری کن|یادم بنداز|یادداشت کن|توی لیست بذار)$"), "")
                .replace(Regex(" (?:برای|واسه|در|توی|تو)$"), "")
                .replace(Regex("(?:^و | و$| رو(?= (?:پرداخت|انجام|ارسال|بررسی|شروع)))"), "").trim()
            if (title.startsWith("باید ") && title.removePrefix("باید ").trim().contains(' ')) {
                title = title.removePrefix("باید ").trim()
            }
            if (title.isEmpty() && original.isBlank()) return@mapIndexedNotNull null
            val linked = speech.linked(original)
            val summary = if (linked) speech.restore(title) else if (compact) discourse.summarize(title) else title
            if (voice && SpeechText.ghostTask(summary)) return@mapIndexedNotNull null
            val bareFragment = title.isBlank() ||
                Regex("^(?:رو|را|تا) ").containsMatchIn(title) ||
                Regex("^(?:رو|را|تا) ").containsMatchIn(summary) ||
                Regex("^(?:(?:باید|نباید|حتما|لطفا|می[ ‌]?خوام|می[ ‌]?خواهم|لازمه) )*(?:بفرستم|بدم|بدهم|بگیرم|بزنم|بخرم|کنم|بذارم|بگذارم|برم|ببرم|بیارم|بنویسم|بپردازم|ببینم|بخونم|بپرسم|بگم|بندازم|بشم|بشه|انجام بدم|ارسال کنم)$").matches(summary)
            if (bareFragment) warnings += "عنوان کار را بررسی کنید"
            val source = speech.restore(original)
            Suggestion(summary.ifBlank { source },owner,day,at,priority?.key ?: "none",minutes,repeat,distinctTags,
                warnings.joinToString(" • "),ambiguous, if (best?.explicit == false && owner == best.id) "پیشنهاد خودکار" else null,
                chosenSection,if (checkTimer || checkDate || linked || compact && summary != source) source else "",bareFragment || conflict || checkTimer || checkDate || malformed || tied || route.warning.isNotEmpty() || clocks.size > 1 || (match != null && at == null),route.proposed,(route.explicit || best?.explicit == true) && title.isNotBlank(),leads.drop(1),defaulted,extractedSubtasks)
        }
    }
}
