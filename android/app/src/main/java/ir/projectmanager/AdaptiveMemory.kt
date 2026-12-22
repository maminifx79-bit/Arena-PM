package ir.projectmanager

import kotlin.math.abs

data class AdaptiveStats(val words: Int, val projectLinks: Int, val patterns: Int = 0)

/**
 * On-device adaptive learning shared across Tasks and Notes, Online and Offline.
 * Learns word/phrase corrections (from online recognition, disambiguation, or user edits),
 * command/phrase patterns, and project-keyword associations so offline parsing steadily
 * approaches online capability over time.
 */
object AdaptiveMemory {
    const val KEY_WORDS = "adaptive.words"
    const val KEY_PROJECTS = "adaptive.projects"
    const val KEY_PATTERNS = "adaptive.patterns"
    private const val MAX_WORDS = 200
    private const val MAX_PROJECT_LINKS = 300
    private const val MAX_PATTERNS = 120

    private val stopWords = setOf(
        "و", "به", "از", "در", "با", "برای", "تا", "که", "را", "رو", "این", "آن", "اون",
        "هم", "یا", "اگر", "اگه", "ولی", "اما", "یک", "یه", "من", "تو", "ما", "شما",
        "امروز", "فردا", "پسفردا", "دیروز", "ساعت", "دقیقه", "پروژه", "کار", "یادداشت",
        "بهم", "یادآوری", "کن", "کنم", "بده", "بزن", "بخر", "بخرم", "انجام", "ثبت",
        "لطفاً", "لطفا", "سلام", "خوب", "خیلی", "باید", "میشه", "شد", "است", "هست",
    )

    fun parseWords(raw: String?): List<Pair<String, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val idx = line.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val heard = line.substring(0, idx).trim()
            val intended = line.substring(idx + 1).trim()
            if (heard.isBlank() || intended.isBlank()) null
            else if (Persian.key(heard) == Persian.key(intended) && heard == intended) null
            else heard to intended
        }.distinctBy { Persian.key(it.first) }.takeLast(MAX_WORDS)
    }

    fun formatWords(pairs: List<Pair<String, String>>): String =
        pairs.distinctBy { Persian.key(it.first) }
            .takeLast(MAX_WORDS)
            .joinToString("\n") { "${it.first.trim()} = ${it.second.trim()}" }

    fun applyWords(text: String, rawWords: String?): String {
        val pairs = parseWords(rawWords)
        if (text.isBlank() || pairs.isEmpty()) return text
        var out = text
        for ((heard, intended) in pairs.sortedByDescending { it.first.length }) {
            val h = heard.trim()
            if (h.length < 2) continue
            val regex = Regex("(?<![\\p{L}\\p{N}_])${Regex.escape(h)}(?![\\p{L}\\p{N}_])")
            if (regex.containsMatchIn(out)) {
                out = regex.replace(out, Regex.escapeReplacement(intended))
            }
        }
        return out
    }

    internal fun cleanText(input: String): String =
        input.trim()
            .replace('ي', 'ی')
            .replace('ك', 'ک')
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace(Regex("\\s+"), " ")

    internal fun similarity(a: String, b: String): Double {
        val ak = Persian.key(a)
        val bk = Persian.key(b)
        if (ak.isEmpty() && bk.isEmpty()) return 1.0
        val maxLen = maxOf(ak.length, bk.length, 1)
        return 1.0 - editDistance(ak, bk).toDouble() / maxLen.toDouble()
    }

    fun learnPair(existingRaw: String?, heard: String, intended: String): String {
        val h = cleanText(heard)
        val i = cleanText(intended)
        if (h.length < 2 || i.length < 2) return existingRaw.orEmpty()
        if (Persian.key(h) == Persian.key(i) && h == i) return existingRaw.orEmpty()
        if (h.any(Char::isDigit) || i.any(Char::isDigit)) return existingRaw.orEmpty()
        val current = parseWords(existingRaw).filterNot { Persian.key(it.first) == Persian.key(h) }.toMutableList()
        current += (h to i)
        return formatWords(current)
    }

    /**
     * Aligns an offline transcript against a verified better transcript (from online ASR,
     * online lexical disambiguation, or a user's manual edit) and learns safe word pairs.
     */
    fun learnFromAlignment(existingRaw: String?, offlineText: String, betterText: String): Pair<String, List<Pair<String, String>>> {
        val a = tokens(offlineText)
        val b = tokens(betterText)
        if (a.isEmpty() || b.isEmpty() || a == b) return existingRaw.orEmpty() to emptyList()
        if (abs(a.size - b.size) > 6 || a.size > 60 || b.size > 60) return existingRaw.orEmpty() to emptyList()

        val learned = mutableListOf<Pair<String, String>>()
        // Simple greedy / LCS-guided alignment on short utterances
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 1..a.size) {
            for (j in 1..b.size) {
                dp[i][j] = if (Persian.key(a[i - 1]) == Persian.key(b[j - 1])) dp[i - 1][j - 1] + 1
                else maxOf(dp[i - 1][j], dp[i][j - 1])
            }
        }
        val anchors = mutableListOf<Pair<Int, Int>>()
        var i = a.size
        var j = b.size
        while (i > 0 && j > 0) {
            if (Persian.key(a[i - 1]) == Persian.key(b[j - 1])) {
                anchors += (i - 1) to (j - 1)
                i--; j--
            } else if (dp[i - 1][j] >= dp[i][j - 1]) {
                i--
            } else {
                j--
            }
        }
        anchors.reverse()
        val bounded = listOf(-1 to -1) + anchors + (a.size to b.size)
        for (k in 0 until bounded.size - 1) {
            val (ai, bi) = bounded[k]
            val (aj, bj) = bounded[k + 1]
            val spanA = a.subList(ai + 1, aj)
            val spanB = b.subList(bi + 1, bj)
            if (spanA.isEmpty() || spanB.isEmpty()) continue
            if (spanA.size <= 3 && spanB.size <= 3) {
                val left = spanA.joinToString(" ")
                val right = spanB.joinToString(" ")
                if (isSafePair(left, right)) learned += (left to right)
            }
        }
        var updated = existingRaw.orEmpty()
        for ((h, t) in learned) {
            updated = learnPair(updated, h, t)
        }
        return updated to learned
    }

    fun parsePatterns(raw: String?): List<Pair<String, String>> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val idx = line.indexOf("=>")
            if (idx <= 0) return@mapNotNull null
            val phrase = line.substring(0, idx).trim()
            val canonical = line.substring(idx + 2).trim()
            if (phrase.length < 3 || canonical.length < 3 || Persian.key(phrase) == Persian.key(canonical)) null
            else phrase to canonical
        }.distinctBy { Persian.key(it.first) }.takeLast(MAX_PATTERNS)
    }

    fun formatPatterns(pairs: List<Pair<String, String>>): String =
        pairs.distinctBy { Persian.key(it.first) }
            .takeLast(MAX_PATTERNS)
            .joinToString("\n") { "${it.first.trim()} => ${it.second.trim()}" }

    fun learnPattern(existingRaw: String?, phrase: String, canonical: String): String {
        val p = cleanText(phrase)
        val c = cleanText(canonical)
        if (p.length < 3 || c.length < 3) return existingRaw.orEmpty()
        if (Persian.key(p) == Persian.key(c) && p == c) return existingRaw.orEmpty()
        if (p.length > 120 || c.length > 120) return existingRaw.orEmpty()
        val current = parsePatterns(existingRaw).filterNot { Persian.key(it.first) == Persian.key(p) }.toMutableList()
        current += (p to c)
        return formatPatterns(current)
    }

    fun applyPatterns(text: String, rawPatterns: String?): String {
        val pairs = parsePatterns(rawPatterns)
        if (text.isBlank() || pairs.isEmpty()) return text
        var out = text
        for ((phrase, canonical) in pairs.sortedByDescending { it.first.length }) {
            val regex = Regex("(?<![\\p{L}\\p{N}_])${Regex.escape(phrase)}(?![\\p{L}\\p{N}_])")
            if (regex.containsMatchIn(out)) {
                out = regex.replace(out, Regex.escapeReplacement(canonical))
            }
        }
        return out
    }

    fun applyAll(text: String, prefs: Map<String, String>): String =
        applyPatterns(applyWords(text, prefs[KEY_WORDS]), prefs[KEY_PATTERNS])

    private fun isSafePair(left: String, right: String): Boolean {
        if (left.length < 2 || right.length < 2) return false
        if (left.any(Char::isDigit) || right.any(Char::isDigit)) return false
        val lk = Persian.key(left)
        val rk = Persian.key(right)
        if (lk == rk && left == right) return false
        if (lk in stopWords || rk in stopWords) return false
        // Accept close phonetic/orthographic matches (e.g. ASR substitutions or ZWNJ/spacing fixes)
        if (lk == rk) return true
        val sim = similarity(left, right)
        val dist = editDistance(lk, rk)
        return sim >= 0.45 || dist <= 2
    }

    private fun tokens(raw: String): List<String> =
        cleanText(raw)
            .replace(Regex("[،,.؟?!؛:«»()\\[\\]]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }

    data class ProjectVote(val keyword: String, val projectId: String, val count: Int)

    fun parseProjectVotes(raw: String?): List<ProjectVote> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size != 3) return@mapNotNull null
            val kw = parts[0].trim()
            val pid = parts[1].trim()
            val count = parts[2].trim().toIntOrNull() ?: return@mapNotNull null
            if (kw.length < 3 || pid.isBlank() || count <= 0) null else ProjectVote(kw, pid, count)
        }.takeLast(MAX_PROJECT_LINKS)
    }

    fun formatProjectVotes(votes: List<ProjectVote>): String =
        votes.filter { it.count > 0 && it.keyword.length >= 3 && it.projectId.isNotBlank() }
            .sortedByDescending { it.count }
            .take(MAX_PROJECT_LINKS)
            .joinToString("\n") { "${it.keyword}\t${it.projectId}\t${it.count}" }

    fun learnProjectKeywords(existingRaw: String?, title: String, projectId: String?): String {
        if (projectId.isNullOrBlank() || title.isBlank()) return existingRaw.orEmpty()
        val words = extractKeywords(title)
        if (words.isEmpty()) return existingRaw.orEmpty()
        val map = parseProjectVotes(existingRaw)
            .associate { (it.keyword to it.projectId) to it.count }
            .toMutableMap()
        for (kw in words) {
            val key = kw to projectId
            map[key] = ((map[key] ?: 0) + 1).coerceAtMost(50)
        }
        return formatProjectVotes(map.map { (k, c) -> ProjectVote(k.first, k.second, c) })
    }

    /**
     * Returns strong keyword hints per project ID for ProjectVocabulary.
     * A keyword is assigned to a project only when it is unambiguous (either unique
     * or has at least 2x the count of any competing project).
     */
    fun projectKeywords(prefs: Map<String, String>, activeProjectIds: Set<String>): Map<String, List<String>> {
        val votes = parseProjectVotes(prefs[KEY_PROJECTS]).filter { it.projectId in activeProjectIds }
        if (votes.isEmpty()) return emptyMap()
        val byKeyword = votes.groupBy { it.keyword }
        val result = mutableMapOf<String, MutableList<String>>()
        for ((kw, list) in byKeyword) {
            val sorted = list.sortedByDescending { it.count }
            val top = sorted.first()
            val second = sorted.getOrNull(1)?.count ?: 0
            if (top.count >= 2 && top.count >= second * 2) {
                result.getOrPut(top.projectId) { mutableListOf() }.add(kw)
            } else if (sorted.size == 1 && top.count >= 1) {
                result.getOrPut(top.projectId) { mutableListOf() }.add(kw)
            }
        }
        return result
    }

    internal fun extractKeywords(title: String): List<String> {
        val clean = Persian.normalize(title)
            .replace(Regex("[،,.؟?!؛:«»()\\[\\]@#]"), " ")
            .split(Regex("\\s+"))
            .filter { w ->
                w.length >= 3 &&
                    w !in stopWords &&
                    !w.any(Char::isDigit) &&
                    w.all { it.isLetter() || it == '\u200c' }
            }
        val bigrams = clean.zipWithNext { a, b -> "$a $b" }.take(4)
        return (clean.distinct().take(6) + bigrams).distinct()
    }

    fun stats(prefs: Map<String, String>): AdaptiveStats = AdaptiveStats(
        words = parseWords(prefs[KEY_WORDS]).size,
        projectLinks = parseProjectVotes(prefs[KEY_PROJECTS]).size,
        patterns = parsePatterns(prefs[KEY_PATTERNS]).size,
    )
}
