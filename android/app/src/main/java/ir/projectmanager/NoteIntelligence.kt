package ir.projectmanager

import java.time.LocalDate

internal data class NoteAnalysis(
    val correctedTranscript: String,
    val formattedBody: String,
    val suggestedTitle: String?,
    val summary: String?,
    val extractedTasks: List<Suggestion>,
)

/**
 * Offline-first Persian Note Intelligence engine.
 * Performs speech repair, morphological spacing, spoken-list & topic-shift structuring,
 * extractive summarization, smart title synthesis, and action-item extraction.
 */
internal object NoteIntelligence {
    private val topicTransitions = Regex(
        "(?<=\\.|!|؟|\\n)\\s*(?=(?:موضوع بعدی|بحث بعدی|نکته بعدی|گام بعدی|قدم بعدی|در ادامه|جمع‌بندی|خلاصه اینکه|خلاصه این‌که|نتیجه‌گیری|تصمیمات جلسه|کارهای پیش رو)(?:[:：]| |$))"
    )
    private val listIntroColon = Regex("(?<![\\p{L}‌])(موضوعات|تصمیمات|تصمیمات جلسه|کارها|کارهای پیش رو|اقدامات|نکات|موارد زیر|گام‌های بعدی|مراحل) +(?!:)(?=\\n?(?:۱\\)|•|مورد اول|اول اینکه|اولا|اولاً))")
    private val spokenListHeads = listOf(
        Regex("(?<!\\S)(?:مورد |نکته |گام |بند )?اول(?: اینکه| این‌که|اً|ا)?(?=[ ،:؛]|\\s|$)"),
        Regex("(?<!\\S)(?:مورد |نکته |گام |بند )?دوم(?: اینکه| این‌که|اً|ا)?(?=[ ،:؛]|\\s|$)"),
        Regex("(?<!\\S)(?:مورد |نکته |گام |بند )?سوم(?: اینکه| این‌که|اً|ا)?(?=[ ،:؛]|\\s|$)"),
        Regex("(?<!\\S)(?:مورد |نکته |گام |بند )?چهارم(?: اینکه| این‌که|اً|ا)?(?=[ ،:؛]|\\s|$)"),
        Regex("(?<!\\S)(?:مورد |نکته |گام |بند )?پنجم(?: اینکه| این‌که|اً|ا)?(?=[ ،:؛]|\\s|$)"),
        Regex("(?<!\\S)(?:مورد |نکته |گام |بند )?ششم(?: اینکه| این‌که|اً|ا)?(?=[ ،:؛]|\\s|$)"),
    )
    private val spokenListLeadMarker = Regex("(?<!\\S)(?:اول اینکه|اول این‌که|اولاً|اولا|دوم اینکه|دوم این‌که|ثانیاً|ثانیا|سوم اینکه|سوم این‌که|ثالثاً|ثالثا|چهارم اینکه|چهارم این‌که|پنجم اینکه|پنجم این‌که)(?=[ ،:؛]|\\s)")

    private val fillerTitleLead = Regex("^(?:خب|خوب|امروز|دیروز|ببینید|راستش|خلاصه|نکته|موضوع|درباره|در مورد|راجع به|یادداشت|جلسه|گزارش)?[ :،]*")
    private val importanceCues = Regex("(?:تصمیم|قرار شد|قراره|جمع‌بندی|نتیجه|خلاصه|مهم|کلیدی|ضروری|فوری|باید|لازمه|هدف|مشکل|راه‌حل|راهکار|پیشنهاد|توافق|اولویت|بودجه|هزینه|تومان|تومن|میلیون|میلیارد|درصد|٪|فردا|هفته|ماه|ساعت)")

    private val actionLead = Regex(
        "^(?:(?:و|همچنین|ضمناً|ضمنا|در ضمن|علاوه بر این|بعدش|در نهایت|گام بعدی|قدم بعدی|یعنی) +)*" +
            "(?:(?:یادآوری|اقدام|کار بعدی|اقدام بعدی|تسک|تودو)[:：] *)*" +
            "(?:(?:تصمیم گرفتیم|قرار شد|قراره|مقرر شد|توافق شد|تاکید شد|تأکید شد|پیشنهاد شد|باید|لازمه|لازم است|یادت نره|یادم باشه|یادم نره|فراموش نکنم|فراموش نکن|حواسم باشه|یادت باشه|می‌خواهم|می‌خوام|حتماً|حتما|لطفاً|لطفا|بهتره|بهتر است) +(?:که +)?)*"
    )
    private val actionCue = Regex(
        "(?<!\\S)(?:باید|نباید|لازمه|لازم است|قرار شد|قراره|قرار است|مقرر شد|توافق شد|موظف است|موظفند|موظف‌اند|یادم باشه|یادم نره|فراموش نکنم|یادت نره|فراموش نکن|حواسم باشه|یادت باشه|حتماً|حتما|پیشنهاد می‌کنم|تاکید شد|تأکید شد|قول داد|قول دادم|قول دادیم|هماهنگ کنیم|هماهنگ کنم|هماهنگ کند|هماهنگ کنند|پیگیری کنیم|پیگیری کنم|پیگیری کند|پیگیری کنند|بررسی کنیم|بررسی کنم|بررسی کند|بررسی کنند|بازبینی کنیم|بازبینی کنم|بازبینی کند|چک کنم|چک کنیم|چک کند|چک کنند|ارسال کنیم|ارسال کنم|ارسال کند|ارسال کنند|بفرستم|بفرستیم|بفرسته|بفرستد|بفرستند|بخرم|بخریم|بخره|بخرد|بخرند|بگیرم|بگیریم|بگیره|بگیرد|بگیرند|تماس بگیرم|تماس بگیریم|تماس بگیره|تماس بگیرد|تماس بگیرند|زنگ بزنم|زنگ بزنیم|زنگ بزنه|زنگ بزند|زنگ بزنند|پیام بدم|پیام بدیم|پیام بده|پیام بدهد|ایمیل بزنم|ایمیل بزنیم|ایمیل بزند|پرداخت کنم|پرداخت کنیم|پرداخت کند|پرداخت کنند|بپردازم|بپردازه|بپردازد|بپردازند|واریز کنم|واریز کنیم|واریز کند|واریز کنند|بنویسم|بنویسیم|بنویسه|بنویسد|بنویسند|آماده کنم|آماده کنیم|آماده کند|آماده کنند|تکمیل کنم|تکمیل کنیم|تکمیل کند|تکمیل کنند|تحویل بدم|تحویل بدیم|تحویل بده|تحویل دهد|تحویل دهند|تحویل بدهد|تحویل بدهند|ثبت کنم|ثبت کنیم|ثبت کند|ثبت کنند|رزرو کنم|رزرو کنیم|رزرو کند|رزرو کنند|تنظیم کنم|تنظیم کنیم|تنظیم کند|تنظیم کنند|مرتب کنم|تمیز کنم|برم|برویم|بذارم|بذاریم|بگذارد|بگذاریم|مراجعه کنم|مراجعه کنیم|مراجعه کند|انجام بدم|انجام بدیم|انجام بده|انجام دهد|انجام دهند|انجام بدهد|انجام بدهند|کنسل کنم|لغو کنم|بپرسم|بپرسیم|خبر بدم|اطلاع بدم|اصلاح کنم|اصلاح کند|اصلاح کنند|آپدیت کنم|آپدیت کند|آپدیت کنند|به‌روزرسانی کنم|طراحی کنم|تست کنم|تست کند|تست کنند|منتشر کنم|منتشر کند|منتشر کنند|برنامه‌ریزی کنیم|(?:ارسال|بررسی|بازبینی|آماده|تکمیل|انجام|پرداخت|پیگیری|هماهنگ|تایید|تأیید|آپدیت|به‌روزرسانی|نصب|تست|تهیه|ثبت|لغو|اصلاح) (?:بشه|شود|گردد|کن|کنید|کنیم|کنم|کنه|کند|کنند))(?![\\p{L}‌])"
    )
    private val futureOrObligation = Regex("(?<!\\S)(?:باید|نباید|لازمه|لازم است|قرار شد|قراره|یادم باشه|یادم نره|فراموش نکنم|یادت نره|فردا|پس‌فردا|پس فردا|امشب|هفته آینده|هفته بعد|ماه آینده|ماه بعد|تا آخر هفته)(?![\\p{L}‌])")
    private val pastDescriptiveEnd = Regex("(?:بود|بودم|بودیم|بودند|شد|شدم|شدیم|شدند|داشت|داشتم|داشتیم|داشتند|کردم|کردیم|کردند|گفت|گفتم|گفتیم|گفتند|رفتم|رفتیم|رفتند|آمدم|آمدیم|آمدند|دیدم|دیدیم|دیدند|ماندم|ماندیم|گذشت|طول کشید|تمام شد|به پایان رسید|برگزار شد)[.!؟]?$")

    private fun digitsFa(s: String) = s.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")

    fun formatSpokenLists(text: String): String {
        val matches = spokenListLeadMarker.findAll(text).toList()
        if (matches.size < 2) return text
        val indices = matches.map { m ->
            spokenListHeads.indexOfFirst { it.matches(m.value.trim()) }
        }
        if (indices.any { it < 0 } || indices.first() != 0) return text
        for (k in 1 until indices.size) {
            if (indices[k] != indices[k - 1] + 1) return text
        }
        return buildString {
            var cursor = 0
            for ((i, m) in matches.withIndex()) {
                append(text.substring(cursor, m.range.first).trimEnd(' ', '،', ','))
                if (isNotEmpty() && last() != '\n') append('\n')
                append(digitsFa((i + 1).toString())).append(") ")
                cursor = m.range.last + 1
                while (cursor < text.length && text[cursor] in setOf(' ', '،', ',', ':')) cursor++
            }
            append(text.substring(cursor))
        }
    }

    fun structureParagraphs(text: String): String {
        if (text.isBlank()) return text
        var out = formatSpokenLists(text)
        out = out.replace(listIntroColon) { m -> "${m.groupValues[1]}:\n" }
        out = out.replace(topicTransitions, "\n\n")
        return out.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    fun refine(
        raw: String,
        prefix: String = "",
        prefs: Map<String, String> = emptyMap(),
        phrases: List<SpeechPhrase> = emptyList(),
    ): String {
        if (raw.isBlank()) return raw
        val cleaned = raw.lines().joinToString("\n") { line ->
            SpeechText.cleanForNote(line)
        }.trim()
        val withDictionary = prefs["note.words"]?.takeIf { it.isNotBlank() }?.let {
            SpeechDictionary(it).apply(cleaned)
        } ?: cleaned
        val withAdaptive = AdaptiveMemory.applyAll(withDictionary, prefs)
        val replayed = if (phrases.isNotEmpty()) {
            val formatted = prefs + ("note.spacing" to "true")
            val pieces = if (prefs["note.context"] == "false") phrases else NoteCorrection.contextual(phrases, prefix)
            NoteText.replay("", pieces, formatted)
        } else {
            withAdaptive
        }
        val base = if (phrases.isNotEmpty()) replayed else withAdaptive
        val spaced = if (prefs["note.spacing"] == "false") base else NoteLanguage.quantities(NoteLanguage.spacing(base))
        val suggested = SmartNote.suggest(spaced)
        return structureParagraphs(suggested)
    }

    fun suggestTitle(body: String, existingTitle: String = ""): String? {
        if (existingTitle.isNotBlank() || body.isBlank()) return null
        val firstLine = body.lineSequence()
            .map { it.trim().removePrefix("•").replace(Regex("^[۰-۹0-9]+\\)\\s*"), "").trim() }
            .firstOrNull { it.length >= 4 }
            ?: return null
        val firstSentence = firstLine.split('.', '؟', '!', '؛', ':', '\n')
            .firstOrNull { it.trim().length >= 4 }
            ?.trim()
            ?: firstLine
        val stripped = firstSentence.replace(fillerTitleLead, "").trim(' ', '،', '.', '؟', '!')
            .ifBlank { firstSentence }
        val words = stripped.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null
        val candidate = words.take(6).joinToString(" ").take(48).trimEnd(' ', '،', ':')
        return candidate.takeIf { it.length >= 3 }
    }

    fun summarize(body: String, maxSentences: Int = 4): String? {
        if (body.isBlank()) return null
        val rawUnits = body
            .replace(Regex("(?<=[.؟!؛\\n])\\s+"), "\n")
            .lines()
            .map { it.trim().removePrefix("•").replace(Regex("^[۰-۹0-9]+\\)\\s*"), "").trim() }
            .filter { it.length >= 8 }
            .distinctBy { Persian.key(it) }
        if (rawUnits.isEmpty()) return null
        if (rawUnits.size <= 2) {
            return rawUnits.joinToString("؛ ").let { if (it.length > 260) it.take(257).trimEnd() + "…" else it }
        }
        val freq = rawUnits.flatMap { Persian.normalize(it).split(' ') }
            .filter { it.length >= 4 }
            .groupingBy { it }
            .eachCount()
        val scored = rawUnits.mapIndexed { index, sentence ->
            var score = 0.0
            if (index == 0) score += 2.5
            if (index == rawUnits.lastIndex) score += 2.0
            score += importanceCues.findAll(sentence).count() * 2.0
            val words = Persian.normalize(sentence).split(' ').filter { it.length >= 4 }.distinct()
            score += words.sumOf { (freq[it] ?: 0).coerceAtMost(4) } * 0.4
            if (sentence.length in 18..140) score += 1.5
            if (actionCue.containsMatchIn(sentence)) score += 1.8
            Triple(index, sentence, score)
        }
        val selected = scored.sortedByDescending { it.third }
            .take(maxSentences.coerceIn(2, 5))
            .sortedBy { it.first }
            .map { "• ${it.second.trimEnd('.', '؛')}" }
        val joined = selected.joinToString("\n")
        return if (joined.length > 420) joined.take(417).trimEnd() + "…" else joined
    }

    private fun splitActionClauses(body: String): List<String> {
        val pre = body
            // Only split on explicit discourse connectors or after punctuation — never split «فردا ساعت ۱۰ باید ...» mid-clause!
            .replace(Regex("(?<=\\S)\\s+(?=(?:همچنین|ضمناً|ضمنا|در ضمن|علاوه بر این|بعدش|و (?:باید|لازمه|قرار شد|قراره|قرار است|مقرر شد|توافق شد|حتماً|حتما))\\b)"), "\n")
            .replace(Regex("(?<=کنم|کنیم|کنه|کن|کند|کنند|بفرستم|بفرستیم|بفرسته|بفرست|بفرستد|بفرستند|بخرم|بخریم|بخره|بخرد|بخرند|بگیرم|بگیریم|بگیره|بگیرد|بگیرند|بزنم|بزنیم|بزنه|بزند|بزنند|بدم|بدیم|بده|بدهد|بدهند|بپردازم|بپردازه|بپردازد|بپردازند|بنویسم|بنویسه|بنویسد|بنویسند|بذارم|بذاریم|بذاره|بگذارد|برم|برویم|ببرم|ببریم|بیارم|بیاریم|بشه|بشود|شود|گردد)\\s+و\\s+(?=\\S{2,})"), "\n")
            .replace(Regex("(?<=[.؟!؛\\n])\\s*"), "\n")
            .replace(Regex("(?<=،)\\s+(?=(?:باید|لازمه|قرار شد|قراره|قرار است|مقرر شد|توافق شد|حتماً|حتما|یادم باشه|یادت نره|فردا|پس‌فردا|پس فردا)\\b)"), "\n")
        return pre.lines()
            .map { it.trim() }
            .map { it.removePrefix("•").removePrefix("-").replace(Regex("^[۰-۹0-9]+[).]\\s*"), "").trim() }
            .filter { it.length >= 5 }
    }

    private fun isActionableClause(clause: String): Boolean {
        val norm = Persian.normalize(clause)
        if (norm.endsWith("؟") || norm.startsWith("آیا ") || norm.startsWith("چرا ")) return false
        if (pastDescriptiveEnd.containsMatchIn(norm) && !futureOrObligation.containsMatchIn(norm)) return false
        val hasActionCue = actionCue.containsMatchIn(clause) || actionCue.containsMatchIn(norm)
        if (hasActionCue) return true
        // Explicit action label or action noun phrase
        val startsActionLabel = Regex("^(?:یادآوری|اقدام|کار بعدی|اقدام بعدی|تسک|تودو)[:：] ").containsMatchIn(norm)
        val startsActionNoun = Regex("^(?:خرید|پرداخت|ارسال|بررسی|بازبینی|تماس|جلسه|طراحی|تهیه|ثبت|تکمیل|تنظیم|تحویل|واریز|پیگیری|هماهنگی|رزرو|صحبت با|مذاکره)(?: |$)").containsMatchIn(norm)
        return startsActionLabel || startsActionNoun || futureOrObligation.containsMatchIn(norm)
    }

    fun extractActionItems(
        body: String,
        today: LocalDate,
        projects: List<Project>,
        aliases: List<Alias> = emptyList(),
        sections: List<Section> = emptyList(),
        notebookName: String = "",
        schedulePrefs: Map<String, String> = emptyMap(),
    ): List<Suggestion> {
        if (body.isBlank()) return emptyList()
        val vocab = ProjectVocabulary.build(projects, aliases, emptyList())
        val notebookProjectId = if (notebookName.isNotBlank()) {
            projects.firstOrNull { !it.is_archived && Persian.looseKey(it.name) == Persian.looseKey(notebookName) }?.id
        } else null
        val clauses = splitActionClauses(body)
        val out = mutableListOf<Suggestion>()
        val seen = HashSet<String>()
        for (rawClause in clauses) {
            if (!isActionableClause(rawClause)) continue
            val stripped = rawClause.replace(actionLead, "").trim(' ', '،', ',', '.', '؛')
            if (stripped.length < 4) continue
            val parsed = QuickParser.parse(
                input = stripped,
                today = today,
                projects = vocab,
                currentProject = notebookProjectId,
                sections = sections,
                compact = true,
                voice = true,
                schedulePrefs = schedulePrefs,
            )
            for (item in parsed) {
                val key = "${Persian.key(item.title)}|${item.date}|${item.project}"
                if (item.title.isNotBlank() && !SpeechText.ghostTask(item.title) && seen.add(key)) {
                    out += item
                }
            }
            if (out.size >= 30) break
        }
        return out.take(30)
    }

    fun analyze(
        rawBody: String,
        title: String,
        notebookName: String,
        today: LocalDate,
        projects: List<Project>,
        aliases: List<Alias>,
        sections: List<Section>,
        prefs: Map<String, String>,
        phrases: List<SpeechPhrase> = emptyList(),
        prefix: String = "",
    ): NoteAnalysis {
        val formatted = refine(rawBody, prefix, prefs, phrases)
        val suggested = suggestTitle(formatted, title)
        val summary = summarize(formatted)
        val tasks = extractActionItems(
            body = formatted,
            today = today,
            projects = projects,
            aliases = aliases,
            sections = sections,
            notebookName = notebookName,
            schedulePrefs = prefs,
        )
        return NoteAnalysis(
            correctedTranscript = formatted,
            formattedBody = formatted,
            suggestedTitle = suggested,
            summary = summary,
            extractedTasks = tasks,
        )
    }
}
