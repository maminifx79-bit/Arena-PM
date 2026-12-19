package ir.projectmanager

/** A reversible suggestion, never a replacement for the saved transcript.
 * Earlier text provides read-only context; only the new tail is returned. */
internal object SmartNote {
    private val startsQuestion = Regex("^(?:آیا|چرا(?! که(?: |$))|چطور|چه طور|چگونه|کجا|کی|کی‌ها|کدام|کدوم|کدوم‌ها|چه زمانی|چقدر|مگر|چند تا|چند نفر|چند روز|چه ساعتی|چند ساعت|چند دقیقه|چجوری|چه موقع|چند وقت|چه چیزی|برای چی|چه کسی|کِی|از کجا|تا کی)(?: |$)")
    private val endsTagQuestion = Regex("(?:^| )(?:مگه نه|درسته|اینطور نیست|این‌طور نیست)$")
    private val endsWhQuestion = Regex("(?:^| )(?:چیه|چیست|کیه|کیست|کجاست|کجان|چنده|چندتاست|چند تاست|چطوره|کدومه|کدام است)$")
    private val finish = Regex("(?:^| )(?:است|نیست|هست|بود|شد|شدیم|شدید|شدم|شدند|هستند|دارم|داریم|دارند|دارد|دارید|دارن|داری|داره|نداره|ندارند|کردم|کردیم|کردند|گفتیم|گفتند|گرفتیم|گرفتند|رسیدیم|رسید|باشه|باشد|باشیم|باشند|کنیم|کنم|کنید|کنند|بفرستم|بفرستیم|بفرستید|بگیریم|بگیرم|بگیرند|بگذاریم|بمانیم|بشه|میشه|می‌شه|می‌شود|می‌کنم|می‌کنیم|می‌رسد|می‌رسیم|می‌خواهم|می‌خواهیم|می‌گویم|می‌گویند|می‌دانم|می‌دانیم|می‌نویسم|می‌نویسیم)$")
    private val ordered = Regex("(?<!\\S)(?:مورد|نکته|گام|بند) (اول|دوم|سوم|چهارم|پنجم|ششم|هفتم|هشتم|نهم|دهم)(?= )")
    private val order = "اول دوم سوم چهارم پنجم ششم هفتم هشتم نهم دهم".split(' ')
    private val punctuation = Regex("(?=[،؛؟!…:.)»])")
    private val startsList = Regex("^(?:•|[۰-۹]+[)]) ")
    private fun mark(line: String): String {
        val body = line.trim().replaceFirst(startsList,"")
        if (body.isEmpty() || body.last() in ".،؛!؟:…»)") return line
        val end = when {
            (startsQuestion.containsMatchIn(body) && body.contains(' ')) ||
                endsTagQuestion.containsMatchIn(body) ||
                (endsWhQuestion.containsMatchIn(body) && body.contains(' ')) -> "؟"
            finish.containsMatchIn(body) || NoteLanguage.finite(body) -> "."
            else -> return line
        }
        return line.trimEnd()+end+line.takeLastWhile(Char::isWhitespace)
    }

    private fun lists(text: String): String {
        val markers = ordered.findAll(text).take(11).toList()
        if (markers.size !in 2..10 || markers.indices.any { markers[it].groupValues[1] != order[it] }) return text
        return buildString {
            var from = 0
            for ((i,m) in markers.withIndex()) {
                append(text.substring(from,m.range.first).trimEnd(' '))
                if (isNotEmpty() && last() != '\n') append('\n')
                append(digits((i+1).toString())).append(")")
                from = m.range.last+1
            }
            append(text.substring(from))
        }
    }

    private fun digits(s: String) = s.map { if (it in '0'..'9') '۰'+(it-'0') else it }.joinToString("")
    private val hundreds = "صد دویست سیصد چهارصد پانصد ششصد هفتصد هشتصد نهصد".split(' ')
    private val scales = mapOf("هزار" to 1000L,"میلیون" to 1000000L,"میلیارد" to 1000000000L)
    private val moreTens = mapOf("هفتاد" to 70,"هشتاد" to 80,"نود" to 90)
    private fun value(word: String): Int? = when {
        word in hundreds -> (hundreds.indexOf(word)+1)*100
        else -> moreTens[word] ?: SpokenClock.number(word)
    }
    // Reject malformed or repeated scales instead of silently formatting a suffix.
    private fun amount(words: List<String>): Long? {
        var total = 0L
        var group = 0
        var limit = 1000
        var previous = Long.MAX_VALUE
        var needValue = true
        for (word in words) {
            val scale = scales[word]
            when {
                word == "و" -> {
                    if (needValue) return null
                    needValue = true
                }
                scale != null -> {
                    if (needValue || scale >= previous || group == 0) return null
                    total += group*scale
                    previous = scale
                    group = 0
                    limit = 1000
                }
                else -> {
                    val n = value(word) ?: return null
                    if (!needValue || n !in 1 until limit) return null
                    group += n
                    limit = when { n >= 100 -> 100; n >= 20 -> 10; else -> 1 }
                    needValue = false
                }
            }
        }
        return (total+group).takeUnless { needValue }
    }
    private val currency = setOf("تومان","تومن","ریال")
    private val token = Regex("\\S+")
    private fun money(text: String): String = buildString {
        val words = token.findAll(text).toList()
        var from = 0
        for ((i,unit) in words.withIndex()) {
            if (unit.value.trimEnd('،','؛','؟','!','.') !in currency) continue
            var j = i
            while (j > 0) {
                val w = words[j-1].value
                if (w != "و" && w !in scales && value(w) == null) break
                j--
            }
            if (j < i && words[j].value == "و") j++
            if (j == i || i-j > 32) continue
            val start = words[j].range.first
            val raw = text.substring(start,unit.range.first)
            if ('\n' in raw || raw.any(Char::isDigit)) continue
            val parsed = amount(words.subList(j,i).map { it.value }) ?: continue
            append(text.substring(from,start))
            append(digits(parsed.toString().reversed().chunked(3).joinToString("٬").reversed())).append(' ')
            from = unit.range.first
        }
        append(text.substring(from))
    }

    private fun times(text: String): String {
        if ("ساعت" !in text && "ربع" !in text && "دقیقه" !in text) return text
        val expanded = SpokenClock.expandQuarter(text)
        return SpokenClock.clock.replace(expanded) { match ->
            val (label,h,digitsPart,fraction,period) = match.destructured
            if (label.isEmpty() || digitsPart.isNotEmpty() || fraction.isEmpty() && period.isEmpty()) return@replace match.value
            val hour = SpokenClock.number(h) ?: return@replace match.value
            val minute = when (fraction) {
                "نیم" -> 30
                "ربع" -> 15
                "" -> 0
                else -> SpokenClock.number(fraction.removeSuffix(" دقیقه")) ?: return@replace match.value
            }
            if (minute !in 0..59 || hour !in 0..23 || period.isNotEmpty() && hour !in 1..12) return@replace match.value
            label+digits(hour.toString().padStart(2,'0')+":"+minute.toString().padStart(2,'0'))+if (period.isBlank()) "" else " $period"
        }
    }

    private val percent = Regex("(?<!\\S)(${SpokenClock.num}|هفتاد|هشتاد|نود|صد|[۰-۹0-9]{1,3}) درصد(?= |$|[،؛.!؟])")
    private val solarYear = Regex("(?<!\\S)سال هزار و (سیصد|چهارصد)(?: و ((?:هفتاد|هشتاد|نود) و (?:یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه)|هفتاد|هشتاد|نود|${SpokenClock.num}))?(?= |$|[،؛.!؟])")
    private val mobile = Regex("(?<!\\S)(شماره موبایل|شماره همراه|شماره تماس) ((?:صفر|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|[۰-۹0-9])(?: (?:صفر|یک|دو|سه|چهار|پنج|شش|هفت|هشت|نه|[۰-۹0-9])){10})(?= |$|[،؛.!؟])")
    private fun numericPhrases(line: String): String {
        val contact = mobile.replace(line) { m ->
            val phone = m.groupValues[2].split(' ').joinToString("") { value(Persian.normalize(it)).toString() }
            val tail = line.drop(m.range.last+1).trimStart().substringBefore(' ')
            if (phone.length == 11 && phone.startsWith("09") && value(Persian.normalize(tail)) == null)
                m.groupValues[1]+" "+digits(phone) else m.value
        }
        val withYears = solarYear.replace(contact) { m ->
            val base = if (m.groupValues[1] == "سیصد") 1300 else 1400
            val tail = m.groupValues[2].trim()
            val extra = if (tail.isEmpty()) 0 else {
                val parts = tail.split(" و ")
                parts.sumOf { value(Persian.normalize(it)) ?: -9999 }
            }
            if (extra in 0..99) "سال ${digits((base + extra).toString())}" else m.value
        }
        return percent.replace(withYears) { m ->
            val amount = value(Persian.normalize(m.groupValues[1]))
            if (amount != null && amount in 0..100 && !withYears.take(m.range.first).endsWith(" و ")) digits(amount.toString())+"٪" else m.value
        }
    }

    fun suggest(text: String): String {
        if (text.isBlank()) return text
        val result = lists(text).lines().joinToString("\n") { line ->
            // Keep punctuation outside numeric expressions, without losing spacing.
            val spaced = line.replace(punctuation," ")
            val formatted = numericPhrases(money(times(spaced))).replace(Regex(" ([،؛؟!…:.)»])"),"$1")
            NoteLanguage.sentences(formatted,finish,::mark)
        }
        return result
    }

    fun draft(phrases: List<SpeechPhrase>,prefs: Map<String,String>,prefix: String = ""): String {
        val formatted = prefs + ("note.spacing" to "true")
        val pieces = if (prefs["note.context"] == "false") phrases else NoteCorrection.contextual(phrases,prefix)
        val prose = NoteText.replay("",pieces,formatted)
        return suggest(NoteLanguage.quantities(NoteLanguage.spacing(prose)))
    }
}
