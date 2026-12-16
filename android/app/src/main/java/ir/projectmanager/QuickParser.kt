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
) {
    // Quick-add rules use the chosen due day, not the recording day.
    fun repeatFor(day: LocalDate?): String? = when {
        day == null || repeat == null -> repeat
        repeat.startsWith("FREQ=WEEKLY;") -> repeat.substringBefore(";BYDAY=") + ";BYDAY=${Recurrence.weekday(day)}"
        repeat.startsWith("FREQ=MONTHLY;") -> "FREQ=MONTHLY;BYMONTHDAY=${day.dayOfMonth}"
        else -> repeat
    }

    val offsets get() = reminder?.let { (listOf(it) + extraReminders).distinct() }.orEmpty()
}

object QuickParser {
    private fun number(text: String) = SpokenClock.number(text)
    private val num = SpokenClock.num
    private val weekdays = "(?:(?:یک|دو|سه|چهار|پنج) ?شنبه|شنبه|جمعه)"
    private val daysAhead = "$num روز (?:دیگه|دیگر|بعد)"
    private val weeksAhead = "(?:یک|یه|دو|سه|چهار|[1-4]) هفته (?:دیگه|دیگر|بعد)"
    private val weeksAheadRegex = Regex("^$weeksAhead$")
    private val countdown = Regex("(?<!\\S)($num|نیم|ربع) (ساعت|دقیقه)(?: و (نیم|ربع|$num دقیقه))? (?:دیگه|دیگر|بعد)(?!\\S)")
    private val dashed = Regex("(?<!\\p{N})(\\p{Nd}{4})-(\\p{Nd}{1,2})-(\\p{Nd}{1,2})(?!\\p{N})")
    private val weeklyList = Regex("(?<!\\S)هر $weekdays(?: و $weekdays){1,6}(?!\\S)")
    private val weeklyPrefix = Regex("(?:^| )هر $weekdays(?: و $weekdays){0,5}$")
    private val relative = "(?:$daysAhead|$weeksAhead|پس ?فردا|امروز|امشب|فردا|$weekdays(?: (?:(?:هفته(?: ی)? )?(?:[آا]ینده|بعد(?:ی)?|دیگه|دیگر)|این هفته))?|اول ماه بعد|بیست و ?پنجم ماه|(?:تا )?(?:پایان|[آا]خر) (?:این )?(?:هفته|ماه)|هفته (?:[آا]ینده|(?:ی )?(?:بعد|دیگه|دیگر))|ماه (?:[آا]ینده|بعد)|[0-9]{4}/[0-9]{1,2}/[0-9]{1,2})"
    private val namedMonth = "($num|اول) (${SolarDate.months.joinToString("|")})(?: ([0-9]{4}))?"
    private val datePattern = Regex("(?<!\\S)(?:$relative|$namedMonth)(?!\\S)")
    internal val scheduleSpans get() = listOf(datePattern,countdown,weeklyList,DayParts.span,SpokenAlert.remind,SpokenAlert.offset)
    private val weekday = Regex(weekdays)
    private val corrections = setOf("نه","نه ببخشید","نه منظورم","نه اشتباه گفتم")

    private fun dateHint(match: MatchResult, today: LocalDate): DateHint {
        if (" روز " in match.value) {
            val days = number(match.value.substringBefore(" روز ")) ?: return DateHint()
            return DateHint(today.plusDays(days.toLong()).takeIf { SolarDate.supports(it) })
        }
        if (weeksAheadRegex.matches(match.value)) {
            val weeks = number(match.value.substringBefore(" هفته ")) ?: return DateHint()
            return DateHint(today.plusWeeks(weeks.toLong()).takeIf { SolarDate.supports(it) })
        }
        if (match.groupValues[1].isEmpty()) return RelativeDates.resolve(match.value,today)
        val (day,month,year) = match.destructured
        val resolved = runCatching {
            val date = SolarDate(year.toIntOrNull() ?: SolarDate.from(today).year,
                SolarDate.months.indexOf(month)+1,number(day) ?: 1)
            if (year.isEmpty() && date.iso() < today) date.copy(year=date.year+1).iso() else date.iso()
        }.getOrNull()
        return DateHint(resolved)
    }

    private data class DatedText(val body: String, val day: LocalDate?, val tonight: Boolean, val warning: String?)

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
        return DatedText(body,day.takeUnless { invalid || conflict },active.any { it.value == "امشب" },warning)
    }

    private val clock = SpokenClock.clock
    private val malformedTime = Regex("(?<!\\S)[0-9]+:[0-9]+(?!\\S)")
    private val offset = SpokenAlert.offset
    private val remind = SpokenAlert.remind
    private val repeatPattern = Regex("(?<!\\S)هر (دو هفته(?: یک بار)?|روز|هفته|ماه|سال|$weekdays)(?!\\S)")
    private val priorityTerms = linkedMapOf(
        "urgent" to "(?:خیلی )?فوری(?:ه| است)?|ضروری(?:ه)?|اولویت اول|p1",
        "high" to "(?:خیلی )?مهم(?:ه)?|(?:با )?اولویت بالا(?:یی)?(?: داره)?|p2",
        "low" to "(?:با )?اولویت پایین(?:ی)?(?: داره)?|کم اهمیت|p4",
        "normal" to "(?:با )?اولویت (?:معمولی|متوسط)|p3"
    ).mapValues { Regex("(?<!\\S)(?:${it.value})(?!\\S)") }
    private val verb = Regex("(?:کنم|کنیم|کنی|کنید|کنه|کنن|کن|بدم|بدهم|بدیم|بدهیم|بده|بدید|بدن|بگیرم|بگیریم|بگیر|بگیره|بزنم|بزنیم|بزن|بزنه|بخرم|بخریم|بخر|بخره|بفرستم|بفرستیم|بفرست|بفرسته|برم|بروم|بریم|برو|بره|ببرم|ببریم|بیارم|بیاریم|بنویسم|بنویسیم|بنویس|دارم|داریم|داره|ببینم|ببینیم|بندازم|بشه|میشه|باشه|بخونم|بخونیم|بذار|بگذارم|بذارم|بپردازم|بپردازیم|بپرسم|بگم|بگویم|بکشم|ببندم|بدمش|بگیرمش|بفرستمش|بشم|بشورم|بچینم|فوریه|مهمه|ضروریه)$")
    private val newStart = Regex("^(?:$relative|برای |پروژه |توی پروژه |تو پروژه |#|هر |با [^ ]+ (?:تماس|صحبت)|خرید |پرداخت |ارسال |بررسی |تماس |جلسه |طراحی |زنگ )")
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
        return datePattern.matches(bare) || partOnly.matches(bare) ||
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
            .replace(Regex("(کنم|بگیرم|بخرم|بدم|بزنم|بفرستم|بکشم|بشورم|بچینم|بگیریم|کنیم|دارم|بذارم|بنویسم) +(?!(?:و|که|تا|برای|قبل|بعد|فوری|مهم|ساعت|اولویت|هم|رو|را|یادم|از|توی|تو|در|روی|چون|اگر|وقتی|هفته|ماه|سال|آخر|اخر|پایان)\\b|(?:به|با)\\s+(?!(?:\\S+\\s+){1,3}(?:تماس|زنگ|پیام|ایمیل|صحبت)))(?=\\p{L})"), "$1؛ ")
            .replace(Regex("(کنم|بگیرم|بخرم|بدم|بزنم|بفرستم|برم) +(?=(?:فردا|امروز|پس.?فردا|برای پروژه|$weekdays) )"), "$1، ")
            .replace("بعد از ظهر", "بعدازظهر")
            .replace(Regex("[،,]\\s*نه\\s+(?:ببخشید\\s*)?[،,]?"), " نه ببخشید ")
        for (chunk in prepared.split(separators)) {
            val phrase = SpokenClock.expandQuarter(Persian.normalize(chunk).trim().removePrefix("و "))
                .replace(Regex("^(?:بعدش|همچنین|سپس|بعد هم) +"),"")
            if (phrase.isBlank() || onlyJoins.matches(phrase)) continue
            val current = StringBuilder()
            var endsAction = false
            for (word in SpokenClock.clauses(phrase,countdown,datePattern)) {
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
                val afterNoSched = after.replace(clock, "").replace(datePattern, "").trim()
                if (after.isEmpty() || (hadAnd && (afterNoSched.isEmpty() || verb.matches(afterNoSched)))) r else null
            } else null
            val hoistDest = previous != null && (routeForTail != null || (prevNoVerb && !destHeader.containsMatchIn(previous) &&
                !standaloneNominal.containsMatchIn(previous) && destHeader.containsMatchIn(part) &&
                (part.startsWith("برای ") || part.startsWith("واسه ") || part.startsWith("توی ") ||
                 part.startsWith("تو ") || part.startsWith("در ") || part.startsWith("داخل ") ||
                 verb.containsMatchIn(part) || datePattern.containsMatchIn(part))))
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
    private fun projectHits(text: String, projects: List<Vocabulary>): List<Hit> {
        // Anchor to complete words so a project called «کار» never matches «کارخانه».
        val words = text.replace("#", " # ").split(' ').filter(String::isNotBlank)
        val spans = mutableMapOf<String,String>()
        for (i in words.indices) {
            var compact = ""
            for (j in i..minOf(i + 6, words.lastIndex)) {
                compact += words[j]
                spans[compact] = words.subList(i,j+1).joinToString(" ")
            }
        }
        return projects.mapNotNull { p ->
            val names = p.names.mapNotNull { spans[Persian.key(it)] }
                .ifEmpty {
                    val looseSpans = spans.entries.associate { (k,v) -> Persian.looseKey(k) to v }
                    p.names.mapNotNull { looseSpans[Persian.looseKey(it)] }
                }
            val best = names.maxByOrNull { it.length }
            if (best != null) {
                val marked = text.contains("#$best") || text.contains("پروژه $best") || text.contains("برای $best")
                // Keep ordinary nouns in the title, e.g. «خرید نان» or «نظافت خانه».
                Hit(p.id,best,true,if (marked) 1000 else 500)
            } else {
                val keys = p.keywords.mapNotNull { spans[Persian.key(it)] }.distinct()
                val inferred = p.inferred.mapNotNull { spans[Persian.key(it)] }.distinct()
                when {
                    keys.isNotEmpty() -> Hit(p.id,"",false,100 + keys.size.coerceAtMost(100))
                    inferred.isNotEmpty() -> Hit(p.id,"",false,inferred.size.coerceAtMost(50))
                    else -> null
                }
            }
        }.sortedWith(compareByDescending<Hit> { it.score }.thenByDescending { it.text.length })
    }

    fun parse(input: String, today: LocalDate, projects: List<Vocabulary>, currentProject: String? = null,
              defaultDay: LocalDate? = null, sections: List<Section> = emptyList(), initialSection: String? = null,
              compact: Boolean = true, voice: Boolean = false, now: LocalTime? = null, schedulePrefs: Map<String,String>? = null): List<Suggestion> {
        val discourse = Discourse(projects,sections,currentProject,initialSection)
        val rawInput = if (voice) SpeechText.normalizeColloquial(input) else input
        val transcript = (if (voice) SpeechText.taskBatch(rawInput,discourse.destinationKeys) else rawInput).replace(dashed,"$1/$2/$3")
        val speech = Communication(transcript,discourse.destinationKeys)
        val corrected = SpokenClock.repair(speech.protect(transcript))
            .replace(Regex("[،,]\\s*نه\\s*[،,]\\s*(?=$relative(?!\\S))"), " نه ببخشید ")
        val parts = split(discourse.prepare(corrected), discourse.sectionKeys) { chunk ->
            Discourse(projects, sections, currentProject, initialSection).route(chunk)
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
            val hits = if (route.pinned) emptyList() else projectHits(text,projects)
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
            val tags = Regex("(?<!\\S)@([^ ]+)").findAll(text).map { it.groupValues[1] }.toList()
            text = text.replace(Regex("(?<!\\S)@[^ ]+")," ")
            val priority = priorityTerms.entries.firstOrNull { it.value.containsMatchIn(text) }
            if (priority != null) text = text.replace(priority.value," ")
            val leads = offset.findAll(text).map { SpokenAlert.minutes(it) }.distinct().toMutableList()
            text = text.replace(offset," ")
            if ((leads.isEmpty() && remind.containsMatchIn(text)) || SpokenAlert.atDue.containsMatchIn(text)) leads.add(0)
            text = text.replace(remind," ").replace(Regex("\\s+")," ").trim()
                .replace(Regex("(?: و)++$"),"")
            val pattern = repeatPattern.find(text)
            val freq = pattern?.groupValues?.get(1)
            if (pattern != null) text = text.replace(pattern.value,if (Regex(weekdays).matches(freq!!)) freq else " ")
            val timers = countdown.findAll(text).take(2).toList()
            val timer = timers.firstOrNull()
            if (timer != null) {
                val head = text.substring(0, timer.range.first).replace(Regex("(?<!\\S)تا\\s+$"), " ")
                text = head + " " + text.substring(timer.range.last + 1)
            }
            val dated = extractDate(text,today)
            val scope = Triple(owner,route.proposed,route.section)
            val followUp = seriesOwner == scope && SpokenClock.startsAction(text)
            var day = if (followUp) seriesDay ?: defaultDay else defaultDay
            if (dated != null) {
                day = dated.day
                dated.warning?.let { warnings += it }
                text = dated.body
            }
            var at: LocalTime? = null
            var ambiguous: Int? = null
            // Normalize a leading period before a clock, including after a voice pause.
            if (schedulePrefs != null) text = text.replace(Regex("(?<!\\S)(${DayParts.phrase}) +ساعت +(${SpokenClock.num}(?::[0-9]{1,2}| و (?:نیم|ربع|${SpokenClock.num} دقیقه))?)(?!\\S)")) { m ->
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
                val pm = period in listOf("عصر","شب","بعدازظهر","ظهر") || (tonight && !dawn) || text.contains("عصر ")
                val am = dawn || period in listOf("صبح","قبل از ظهر") || text.contains("صبح ")
                if (h in 1..12 && !pm && !am && period.isEmpty() && digits.isEmpty()) ambiguous = h
                val compatible24 = schedulePrefs != null && (pm && h in 13..23 || am && h == 0)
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
                val (amount,unit,extra) = timer.destructured
                val scale = if (unit == "ساعت") 60 else 1
                val additional = when {
                    extra.isEmpty() -> 0
                    unit != "ساعت" || amount in listOf("نیم","ربع") -> -1
                    extra == "نیم" -> 30
                    extra == "ربع" -> 15
                    else -> number(extra.removeSuffix(" دقیقه")) ?: -1
                }
                val delta = additional + when (amount) {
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
            if (day == null && (at != null || freq != null) && dated == null) day = today
            val malformed = malformedTime.findAll(text).any { !clock.matches(it.value) }
            if (malformed) warnings += "ساعت را بررسی کنید"
            val checkDate = dated != null && day == null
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
                        if (day == today && dated == null && bands.isNotEmpty() && preferred <= current && SolarDate.supports(today.plusDays(1))) day = today.plusDays(1)
                        at = DayParts.fallback(day,today,current,preferred)
                        if (periods.isNotEmpty()) text = DayParts.span.replace(text," ")
                        defaulted = true
                    }
                } else if (dated == null && timer == null && day == today && ambiguous == null && at <= current && SolarDate.supports(today.plusDays(1))) {
                    day = today.plusDays(1)
                }
                if (at != null && day != null && (!defaulted || bands.isNotEmpty() || explicitLead)) {
                    val offsets = DayParts.offsets(schedulePrefs,leads)
                    leads.clear(); leads.addAll(offsets)
                }
            }
            val minutes = leads.firstOrNull()
            seriesDay = day.takeIf { at != null && (!defaulted || dated != null) }
            seriesOwner = scope
            val repeat = when {
                freq == null -> null
                freq == "روز" -> "FREQ=DAILY"
                freq == "ماه" -> "FREQ=MONTHLY;BYMONTHDAY=${day?.dayOfMonth ?: today.dayOfMonth}"
                freq == "سال" -> "FREQ=YEARLY"
                else -> "FREQ=WEEKLY;" + (if (freq.startsWith("دو هفته")) "INTERVAL=2;" else "") + "BYDAY=${Recurrence.weekday(day ?: today)}"
            }
            if (minutes != null && at == null) warnings += "برای یادآوری ساعت تعیین کنید"
            val title = text.replace(Regex("\\s+")," ").trim()
                .removePrefix("یادم باشه ").removePrefix("یادم نره ").removePrefix("فراموش نکنم ")
                .removePrefix("لطفا ").removePrefix("که ")
                .replace(Regex("(?:^و | و$| رو(?= (?:پرداخت|انجام|ارسال|بررسی|شروع)))"), "").trim()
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
            Suggestion(summary.ifBlank { source },owner,day,at,priority?.key ?: "none",minutes,repeat,tags,
                warnings.joinToString(" • "),ambiguous, if (best?.explicit == false && owner == best.id) "پیشنهاد خودکار" else null,
                route.section,if (checkTimer || checkDate || linked || compact && summary != source) source else "",bareFragment || conflict || checkTimer || checkDate || malformed || tied || route.warning.isNotEmpty() || clocks.size > 1 || (match != null && at == null),route.proposed,(route.explicit || best?.explicit == true) && title.isNotBlank(),leads.drop(1),defaulted)
        }
    }
}
