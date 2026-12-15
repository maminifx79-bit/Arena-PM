package ir.projectmanager

/** User-provided phrase pairs. Literal, longest-first, whole words, one pass.
 * Never run on typed text, stored tasks or a previously dictated paragraph. */
internal class SpeechDictionary(source: String) {
    private val entries = linkedMapOf<String,String>()
    val valid: Boolean
    private val pattern: Regex?
    init {
        var ok = source.length <= 4000
        for (line in source.lineSequence().filter(String::isNotBlank)) {
            val parts = line.split('=').map(String::trim)
            if (parts.size != 2 || parts.any { it.length !in 1..80 || it.none(Char::isLetterOrDigit) } ||
                entries.size >= 80 || entries.put(parts[0],parts[1]) != null) {
                ok = false
                break
            }
        }
        valid = ok
        pattern = if (!valid || entries.isEmpty()) null else {
            val keys = entries.keys.sortedByDescending(String::length).joinToString("|") { Regex.escape(it) }
            Regex("(?<![\\p{L}\\p{N}‌])(?:$keys)(?![\\p{L}\\p{N}‌])")
        }
    }
    fun apply(words: String) = pattern?.replace(words) { entries.getValue(it.value) } ?: words
}

/** An acoustic alternative may fix a destination only if everything outside
 * that explicit name is identical. Never guess between two known projects. */
internal object SpeechContext {
    private val project = Regex("(?:^| )(?:(?:برای|توی|تو|در) )?(?:پروژه(?: ی)?|بخش|سکشن) ")
    fun choose(primary: String, alternatives: List<String>, names: Set<String>): String {
        if (names.isEmpty() || alternatives.isEmpty()) return primary
        val text = Persian.normalize(primary)
        val where = project.findAll(text).take(2).toList().singleOrNull() ?: return primary
        val before = text.take(where.range.last+1)
        val after = text.drop(before.length).split(' ')
        val looseNames = names.groupBy { Persian.looseKey(it) }.filterValues { it.distinct().size == 1 }.keys
        fun known(words: List<String>) = (minOf(10,words.size) downTo 1).firstOrNull {
            val join = words.take(it).joinToString("")
            join in names || Persian.looseKey(join) in looseNames
        }
        if (known(after) != null || Communication(primary).let { it.protect(primary); it.hasContent }) return primary
        val matches = alternatives.filter { option ->
            val candidate = Persian.normalize(option)
            if (!candidate.startsWith(before)) return@filter false
            val tail = candidate.drop(before.length).split(' ')
            val size = known(tail) ?: return@filter false
            val count = after.size - (tail.size-size)
            count in 1..10 && after.drop(count).map(Persian::looseKey) == tail.drop(size).map(Persian::looseKey) &&
                after.take(count).none { word -> word.any(Char::isDigit) || word in protected } &&
                tail.take(size).none { word -> word.any(Char::isDigit) || word in protected }
        }.distinctBy(Persian::key)
        return matches.singleOrNull() ?: primary
    }
    private val protected = setOf("امروز","فردا","ساعت","پسفردا","امشب","صبح","ظهر","شب","عصر","هر","پروژه","حذف","نه","فوری","مهم") +
        "صفر یک دو سه چهار پنج شش هفت هشت ده یازده دوازده شنبه یکشنبه دوشنبه چهارشنبه پنجشنبه جمعه".split(' ')
}

/** Holds text only for the current microphone session; the initial reading
 * always remains selectable. No edits are made to earlier typed content. */
internal data class SpeechPhrase(val text: String,val others: List<String>,val needsReview: Boolean = others.isNotEmpty(),
                                 private val original: String = text,private val doubtful: Set<Int> = emptySet()) {
    fun markedRanges(): List<IntRange> {
        if (text != original || doubtful.isEmpty()) return emptyList()
        return Regex("\\S+").findAll(text).mapIndexedNotNull { i,m -> m.range.takeIf { i in doubtful } }.toList()
    }
    // Use surrounding words as anchors. An alternative may differ elsewhere;
    // the user can adopt just this word without also changing a name or time.
    fun wordChoices(): Map<IntRange,List<String>> {
        if (text != original || doubtful.isEmpty() || others.isEmpty()) return emptyMap()
        val tokens = Regex("\\S+").findAll(text).take(65).toList()
        if (tokens.size > 64) return emptyMap()
        val options = others.map { it.split(' ') }
        return buildMap {
            for (i in doubtful.sorted()) {
                val target = tokens.getOrNull(i) ?: continue
                val before = tokens.getOrNull(i-1)?.value
                val after = tokens.getOrNull(i+1)?.value
                val matches = options.mapNotNull { words ->
                    // Repeated anchors are ambiguous; don't guess a position.
                    val spans = mutableListOf<String>()
                    for (j in words.indices) {
                        if (words.getOrNull(j-1) != before) continue
                        for (size in 1..minOf(3,words.size-j)) {
                            if (words.getOrNull(j+size) == after) spans += words.subList(j,j+size).joinToString(" ")
                        }
                    }
                    spans.singleOrNull()?.takeIf { it.isNotBlank() && it != target.value }
                }.distinct()
                if (matches.isNotEmpty()) put(target.range,matches)
            }
        }
    }

    fun edit(value: String): SpeechPhrase {
        require(value.isNotBlank() && '\n' !in value && '\r' !in value)
        if (value == text) return this
        if (value in others) return select(value)
        val options = (listOf(original,text)+others).distinct().take(5)
        return copy(text=value,others=options,needsReview=true)
    }
    fun select(value: String): SpeechPhrase {
        require(value in others)
        return copy(text=value,others=listOf(text) + others.filterNot { it == value })
    }
}
