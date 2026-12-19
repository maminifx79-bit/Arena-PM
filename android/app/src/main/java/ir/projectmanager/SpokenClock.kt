package ir.projectmanager

/** Clock and duration vocabulary shared by clause boundaries, time repair and extraction. */
internal object SpokenClock {
    private val small = "صفر یک دو سه چهار پنج شش هفت هشت نه ده یازده دوازده سیزده چهارده پانزده شانزده هفده هجده نوزده".split(' ')
    private val tens = mapOf("بیست" to 20,"سی" to 30,"چهل" to 40,"پنجاه" to 50,"شصت" to 60)
    private val units = small.drop(1).take(9).joinToString("|")
    private val words = "(?:(?:${tens.keys.joinToString("|")})(?: و (?:$units))?|${small.joinToString("|")}|یه)"
    val num = "(?:[0-9]{1,2}|$words)"
    private const val periods = "(?:صبح|بامداد|قبل از ظهر|بعد از ظهر|بعدازظهر|عصر|شب|ظهر)"
    private val part = "(?:نیم|ربع|$num دقیقه)"
    // In «بیست و دو دقیقه» the unit belongs to the minutes, but «بیست و دو و پنج دقیقه» is 22:05.
    private val hour = "(?:بیست(?= و (?:$units) دقیقه)|$num)"
    private val reading = "$hour(?::[0-9]{1,2}| و $part)?(?: $periods)?"
    val expression = "(?:ساعت )?$reading"
    val explicitSpan = Regex("(?<!\\S)ساعت (?:(?:(?:یک|یه) )?ربع به $num(?: $periods)?|$reading)(?!\\S)")
    val clock = Regex("(?<!\\S)(ساعت )?($hour)(?::([0-9]{1,2})| و ($part))?(?: ($periods))?(?!\\S)")
    private val raw = expression.replace("[0-9]","[0-9۰-۹٠-٩]")
    private val correction = Regex("(?<!\\p{L})($raw)[،,\\s]+نه(?:[،,\\s]+(?:ببخشید|منظورم|اشتباه گفتم))?[،,\\s]+($raw)(?![\\p{L}\\p{N}:])")
    private val period = Regex(" $periods$")
    private val timedAction = Regex("^$expression (?=\\S)")
    // Common conversational times. Require a unit before «به» and an
    // explicit period after shorthand minutes to avoid consuming task counts.
    val beforeHour = Regex("(?<!\\S)(?:ساعت )?(?:(?:(?:یک|یه) )?ربع|($num) دقیقه) (?:مانده |مونده )?به (?:ساعت )?($num)(?: ($periods))?(?!\\S)")
    private val recipient = Regex(" +(?:نفر|تا|عدد|گروه|تیم|پروژه|مشتری|شرکت|دانشجو|دانش|روز|ساعت|دقیقه)(?!\\S)")
    val shorthand = Regex("(?<!\\S)(?:ساعت )?($num) و ($num) ($periods)(?!\\S)")
    private val conjunction = Regex(" و ")

    /** Do not split a time or reminder at the conjunction inside a compound number. */
    fun clauses(text: String,vararg schedules: Regex): List<String> {
        if (" و " !in text) return listOf(text)
        val internal = hashSetOf<Int>()
        for (pattern in listOf(clock,SpokenAlert.offset,*schedules)) for (span in pattern.findAll(text)) {
            if (pattern === clock && !span.value.startsWith("ساعت ") && span.groupValues[4].isEmpty() && span.groupValues[5].isEmpty()) continue
            for (join in conjunction.findAll(span.value)) internal += span.range.first + join.range.first
        }
        val result = mutableListOf<String>()
        var start = 0
        for (join in conjunction.findAll(text)) if (join.range.first !in internal) {
            result += text.substring(start,join.range.first)
            start = join.range.last+1
        }
        result += text.substring(start)
        return result
    }

    fun expandQuarter(text: String): String {
        val expanded = beforeHour.replace(text) { m ->
            val (amount,target,whenSpoken) = m.destructured
            // «ده دقیقه به دو نفر فرصت بدم» is a duration, not 01:50.
            if (whenSpoken.isEmpty() && recipient.matchAt(text,m.range.last+1) != null) return@replace m.value
            val minutes = if (amount.isEmpty()) 15 else number(amount) ?: return@replace m.value
            if (minutes !in 1..59) return@replace m.value
            val hour = number(target) ?: return@replace m.value
            if (hour !in 1..12) return@replace m.value
            val period = when (val value = whenSpoken) {
                "ظهر" -> if (hour in 9..12) "صبح" else value
                "صبح" -> if (hour == 12) "شب" else value
                "شب" -> if (hour == 1) "صبح" else value
                else -> value
            }
            val previous = if (hour == 1) 12 else hour-1
            "ساعت $previous و ${60-minutes} دقیقه $period".trimEnd()
        }
        return shorthand.replace(expanded) { m ->
            val (hour,minute,period) = m.destructured
            val h = number(hour) ?: return@replace m.value
            val min = number(minute) ?: return@replace m.value
            if (h in 1..12 && min in 1..59) "ساعت $h و $min دقیقه $period" else m.value
        }
    }

    fun number(value: String): Int? {
        value.toIntOrNull()?.let { return it }
        if (value == "یه") return 1
        val first = value.substringBefore(" و ")
        val base = tens[first] ?: return small.indexOf(value).takeIf { it >= 0 }
        if (value == first) return base
        return small.indexOf(value.substringAfter(" و ")).takeIf { it in 1..9 }?.plus(base)
    }

    fun startsAction(text: String): Boolean = (text.startsWith("ساعت ") || ':' in text) && timedAction.containsMatchIn(text)

    // Neither the number nine nor a correction of an invoice count is a clock by itself.
    fun repair(text: String): String {
        if ("نه" !in text) return text
        return correction.replace(text) { m ->
            val (old,new) = m.destructured
            if (!old.startsWith("ساعت ") && ':' !in old && !period.containsMatchIn(old)) return@replace m.value
            val suffix = period.find(old)?.value.orEmpty()
            val hour = number(Persian.normalize(new.removePrefix("ساعت ").substringBefore(':').substringBefore(' ')))
            val inherit = suffix.isNotEmpty() && !period.containsMatchIn(new) && ':' !in new && hour != null && hour in 1..12
            "ساعت " + new.removePrefix("ساعت ") + if (inherit) suffix else ""
        }
    }
}
