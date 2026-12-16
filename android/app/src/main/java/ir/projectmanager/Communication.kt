package ir.projectmanager

/** Scope a conversation's content before the generic task, project and calendar grammars.
 * The markers live only for one parse. A quoted deadline/project is not a filing instruction.
 */
internal class Communication(input: String, private val destinations: Set<String> = emptySet()) {
    private val prefix = if ('\uE000' !in input) "\uE000" else "\uE000${java.util.UUID.randomUUID().toString().replace("-","")}"
    private val marker = Regex("$prefix([0-9]+)\uE001")
    private val content = mutableListOf<String>()
    val hasContent get() = content.isNotEmpty()
    fun linked(text: String) = marker.containsMatchIn(text)
    fun restore(text: String) = marker.replace(text) { content[it.groupValues[1].toInt()] }

    fun isExtensionOf(text: String, head: String): Boolean {
        val masked = protect(text)
        return content.size == 1 && masked == "$head${prefix}0\uE001"
    }

    companion object {
        fun isContact(text: String) = anchor.containsMatchIn(text) || midVerb.containsMatchIn(text)
        private const val edge = "(?=\\s|[،,؛;.!؟]|$)"
        private const val call = "(?:تماس(?: تلفنی)? (?:بگیرم|بگیر|بگیریم|بگیرین|بگیرمش|می[ ‌]?گیرم|داشته باشم)|(?:زنگ|تلفن) (?:بزنم|بزن|بزنیم|بزنمش|می[ ‌]?زنم)|(?:پیام|پیامک|پیغام|ایمیل|اس ام اس) (?:بدم|بدهم|بده|بزنم|بفرستم|بذارم|بگذارم)|(?:صحبت|گفتگو) (?:کنم|کنیم))"
        private val anchor = Regex("(?<!\\p{L})(?:$call|(?:تماس(?: تلفنی)? با|زنگ به|پیام به) [^\\s،,؛;.!؟]+(?: [^\\s،,؛;.!؟]+){0,3}?(?= [و] | برای | درباره| در مورد | راجع |[،,\\n]))$edge")
        private val beforeVerb = Regex("(?<!\\p{L})((?:با|به) (?:[^\\s،,؛;.!؟]+ ){1,4}?)" +
            "((?:در مورد|راجع به|بابت|درباره(?:ٔ|ی)?|در خصوص|درمورد) [^،,؛;.!؟\\n]{1,160}?) (?=$call(?:$edge|\uE000))")
        private val midVerb = Regex("(تماس|زنگ|تلفن|پیام|پیغام|ایمیل)\\s*[،,\\n]+\\s*(?=بگیر|بزن|بد|بفرست)")
        private val reportedPause = Regex("(بهش بگم|بگویم|ازش بپرسم|ازش بخوام|ببینم|بهش|ازش|که|درباره|در مورد|راجع به)\\s*[،,\\n]+\\s*(?!(?:بعدش|کار بعدی|تسک بعدی) )")
        private val pauses = Regex("[،,\\n]+(?=\\s*(?:تماس بگیر|زنگ بزن|تلفن بزن|پیام بد|بگیرم|بزنم))")
        private val hard = Regex("(?<!\\S)(?:و )?(?:بعدش|(?<!ماه )(?<!هفته )(?<!سال )(?<!روز )(?<!ساعت )بعد(?! از ظهر| بفرسته| بیاد| بده)|بعد از اون|بعد از آن|بعد هم|بعد از تماس|کار بعدی|تسک بعدی|مورد بعدی|یه کار دیگه|سپس|همچنین|از اون طرف|به علاوه|در ادامه)$edge|[؛;]")
        private val delimiter = Regex("(?:\\s*[،,\\n.!؟]+\\s*(?:و )?|\\s+و\\s+)")
        // Strong evidence: an indirect object, quoted instruction or topic, even before a verb.
        private val relation = Regex("^(?:تا|که|برای اینکه|برای این که|واسه اینکه|راجع به|راجب|در مورد|درمورد|در خصوص|" +
            "در رابطه با|در ارتباط با|درباره(?:ی|ٔ| ی)?|بابت|به خاطر|واسه|ازش|ازشون|از او|از اون|از ایشون|" +
            "بهش|بهشون|به او|به اون|به ایشون|باهاش|باهاشون|با او|با ایشون|توی تماس|تو تماس|در تماس|پشت تلفن|" +
            "هماهنگی|پیگیری|پیگیر|درخواست|قرارمون|صحبت درباره|صحبت در مورد|سوال|سؤال|پرسیدن|ببینم|بپرسم|بگم|بگو|بگویم|" +
            "بپرس|بفهمم|بخوام|بخواهم|یادآوری کنم|اطلاع بدم|خبر بدم|هماهنگ کنم|وقت بگیرم|قرار بذارم|قرار بگذارم)$edge")
        private val reference = Regex("(?<!\\S)(?:براش|براشون|بهش|بهشون|به ایشون|باهاش|باهاشون|ازش|ازشون)$edge")
        private val question = Regex("^(?:کی|کجا|چطور|چه|چقدر|چرا|آیا|چند|چجوری|چی)$edge")
        // An object often comes before the verb in Persian, e.g. «زمان تحویل رو هماهنگ کنم».
        private val purpose = Regex("(?:بپرس(?:م|یم)?|بگم|بگویم|بخوام|بخواهم|بفهمم|صحبت کنم|حرف بزنم|هماهنگ کنم|" +
            "پیگیری کنم|توضیح بدم|اطلاع بدم|خبر بدم|یادآوری کنم|مشورت کنم|چک کنم|مطرح کنم|توافق کنم|قطعی کنم|" +
            "رزرو کنم|سفارش بدم|کنسل کنم|لغو کنم|جابه جا کنم|مشخص کنم|نهایی کنم|تعیین کنم|تنظیم کنم|حل کنم|" +
            "در میون بذارم|در میان بذارم|یادش بندازم|قطعی کنیم|هماهنگ کنیم|هماهنگی انجام بدم|سفارش رو ثبت کنم|" +
            "وضعیت .{1,60} بررسی کنم|تسویه کنم|صحبت کنیم|مذاکره کنم|درخواست کنم|بگیرم)$edge")
        private val secondContact = Regex("^(?:(?:با|به) (?:\\S+ ){1,5})?(?:$call|تماس با |زنگ به )")
        private val destination = Regex("^(?:(?:برای|توی|در|تو|داخل|بدون) )?(?:پروژه |سکشن |بخش |#|/)")
        private val nextDay = Regex("^(?:امروز|فردا|امشب|پس ?فردا|هر روز|(?:یک|دو|سه|چهار|پنج)? ?شنبه|جمعه)$edge")
        private val independent = Regex("(?:خرید کنم|بخرم|برم|بپردازم|پرداخت کنم|بنویسم|تمیز کنم|انجام بدم|بدوم|بخونم|ببرم|مرتب کنم|طراحی کنم|آماده کنم|دانلود کنم|بفرستم)$edge")
        private val recipient = Regex("^(?:به|با) (?!\\S+ (?:تماس|زنگ))\\S+(?: \\S+){0,3}$")
        private val finished = Regex("(?:بپرسم|بگم|بگیرم|کنم|بدم|بزنم|بذارم|بفرسته|بیاد|بشه|کنه|بده|بپرس|بگو)$")
        private val metadata = Regex("^(?:اولویت |فوری$edge|مهم$edge|یادم بنداز|یادآوری کن|@|(?:از )?\\S+ (?:دقیقه|ساعت) (?:قبل|زودتر))")
        private val implicitBoundary = Regex("(?:بپرسم) +(?=(?:برای |توی |در )پروژه )|(?:بگیرم|کنم|بزنم|بدم|بذارم|کنه|بفرسته) +(?=(?:(?:برای |توی |در )?پروژه |سکشن |کار بعدی|بعد |با \\S+ تماس |به \\S+ زنگ |فردا |امروز |پس فردا |شنبه ))")
        private val scheduleAfterPurpose = Regex("(?:صحبت کنم|هماهنگ کنم|پیگیری کنم|بگیرم|حرف بزنم) +(?=ساعت )")
        private val reported = Regex("(?:بیاد|بره|بفرسته|بده|بیاره|کنه|بگیره|بذاره|بگه|بدن|کنن|بفرستن|بزنن|باشه|میشه|برگزار|چی شد|کی میاد)$edge")
        private val trailing = Regex(" +(?=(?:اولویت (?:بالا|پایین)|فوری$edge|مهم$edge|@|(?:از )?\\S+ (?:دقیقه|ساعت) (?:قبل|زودتر)))")
        private val trailingSchedule = Regex("(?<!جلسه )(?<!قرار ) +(?=(?:امروز|امشب|فردا|پس ?فردا) ساعت (?:[0-9]|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|یازده|دوازده))")
        private val metadataTail = Regex("^(?:(?:اولویت|فوری|خیلی فوری|مهم|ضروری)(?: |$)|@|(?:از )?\\S+ (?:دقیقه|ساعت) (?:قبل|زودتر)|(?:امروز|امشب|فردا|پس ?فردا) ساعت (?:[0-9]|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|ده|یازده|دوازده))")
        private val white = Regex("\\s+")
    }

    private fun belongs(part: String, continuing: Boolean, complete: Boolean): Boolean {
        if (SpokenAlert.remind.matches(part) || SpokenAlert.offset.matches(part)) return false
        if (part.isEmpty() || metadata.containsMatchIn(part) || destination.containsMatchIn(part)) return false
        if (part.startsWith("برای ") || part.startsWith("واسه ")) {
            val words = part.substringAfter(' ').split(' ',limit=7)
            if (words.indices.any { words.take(it+1).joinToString("") in destinations }) return false
        }
        if (relation.containsMatchIn(part)) return true
        if (SpokenClock.startsAction(part) && isContact(part)) return false
        if (secondContact.containsMatchIn(part) || nextDay.containsMatchIn(part)) return false
        if (reference.containsMatchIn(part) || purpose.containsMatchIn(part)) return true
        if (continuing && question.containsMatchIn(part)) return true
        if (continuing && reported.containsMatchIn(part)) return true
        if (independent.containsMatchIn(part)) return false
        return part.startsWith("برای ") || continuing && !complete
    }

    fun protect(raw: String): String {
        if (!isContact(raw)) return raw
        val text = raw.replace(midVerb,"$1 ").replace(pauses," ").replace(reportedPause,"$1 ")
        val result = StringBuilder()
        var cursor = 0
        var search = 0
        var boundary = hard.find(text)
        while (search < text.length) {
            val head = anchor.find(text,search) ?: break
            val start = head.range.last + 1
            search = start
            while (boundary != null && boundary.range.first < start) boundary = boundary.next()
            val limit = boundary?.range?.first ?: text.length
            var end = start
            var complete = false
            var reminder: MatchResult? = null
            while (end < limit) {
                val join = delimiter.matchAt(text,end)
                val afterJoin = join?.range?.last?.plus(1) ?: end
                // «تماس بگیرم و یادم بنداز که درباره ...» is a single contact.
                // Move just the instruction outside the protected purpose; never a second errand.
                val instruction = if (reminder == null) SpokenAlert.topic.matchAt(text,afterJoin) else null
                val from = instruction?.range?.last?.plus(1) ?: afterJoin
                val until = minOf(limit,delimiter.find(text,from)?.range?.first ?: limit)
                if (until <= from) break
                val chunk = text.substring(from,until)
                val schedule = scheduleAfterPurpose.find(chunk)?.range?.last?.plus(1)
                val ts = trailingSchedule.find(chunk)?.takeIf { m -> !reported.containsMatchIn(chunk.substring(m.range.first)) }?.range?.first
                val stop = minOf(schedule ?: chunk.length,implicitBoundary.find(chunk)?.range?.last?.plus(1) ?: chunk.length,
                    trailing.find(chunk)?.range?.first ?: chunk.length, ts ?: chunk.length)
                val part = Persian.normalize(chunk.take(stop))
                val postposed = end == start && join == null && recipient.matches(part)
                if (!postposed && !belongs(part,end != start,complete)) break
                if (instruction != null) reminder = instruction
                complete = finished.containsMatchIn(part)
                end = from + stop
                if (stop < chunk.length) break
            }
            if (end == start) continue
            result.append(text,cursor,start).append(prefix).append(content.size).append('\uE001')
            val rawTail = text.substring(start,end)
            val tail = (reminder?.let { rawTail.removeRange(it.range.first-start,it.range.last+1-start) } ?: rawTail)
                .replace(white," ").trimEnd()
            reminder?.let { result.append(' ').append(it.value.trim().removeSuffix(" که")) }
            content += if (tail.startsWith(' ') || tail.startsWith('،') || tail.startsWith(',')) tail else " $tail"
            if (end < text.length) {
                val rest = text.substring(end).trimStart()
                val keepSameTask = text.startsWith("ساعت ", end) ||
                    (metadataTail.containsMatchIn(rest) && !reported.containsMatchIn(rest))
                result.append(if (keepSameTask) " " else " ؛ ")
            }
            cursor = end
            search = end
        }
        // A topic can also come between the addressee and the verb: با سارا درباره جلسه شنبه صحبت کنم.
        return result.append(text,cursor,text.length).toString().replace(beforeVerb) { m ->
            val topic = m.groupValues[2]
            if (linked(m.value) || hard.containsMatchIn(topic) || anchor.containsMatchIn(m.groupValues[1])) m.value
            else {
                val token = "$prefix${content.size}\uE001"
                content += topic
                m.groupValues[1] + token + " "
            }
        }
    }
}
