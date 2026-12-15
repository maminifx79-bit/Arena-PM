package ir.projectmanager

/** Only explicit user-approved, local phrase pairs. No audio or note history. */
internal object NoteCorrection {
    fun difference(original: String,edited: String): Pair<String,String>? {
        val a = original.trim().split(' ')
        val b = edited.trim().split(' ')
        var start = 0
        while (start < minOf(a.size,b.size) && a[start] == b[start]) start++
        var end = 0
        while (end < minOf(a.size,b.size)-start && a[a.lastIndex-end] == b[b.lastIndex-end]) end++
        fun changed(words: List<String>) = words.subList(start,words.size-end).joinToString(" ")
        val from = changed(a); val to = changed(b)
        if (from == to || listOf(from,to).any { it.length !in 2..80 || it.count { c -> c==' ' } > 4 ||
                it.any { c -> !c.isLetter() && c!=' ' && c!='‌' } || it in NoteText.commands }) return null
        return from to to
    }
    fun store(source: String, pair: Pair<String,String>): String? {
        val updated = (source.lines().filter { it.isNotBlank() && it.substringBefore('=').trim()!=pair.first } +
            "${pair.first}=${pair.second}").joinToString("\n")
        return updated.takeIf { SpeechDictionary(it).valid }
    }

    // N-best only: accept a spelling seen earlier in this note inside the same
    // two-word context. No generated words. This is a preview, not an autosave.
    private val phoneticGroup = mapOf(
        'ا' to 'ا', 'آ' to 'ا', 'أ' to 'ا', 'إ' to 'ا', 'ع' to 'ا',
        'ت' to 'ت', 'ط' to 'ت',
        'س' to 'س', 'ص' to 'س', 'ث' to 'س',
        'ز' to 'ز', 'ذ' to 'ز', 'ض' to 'ز', 'ظ' to 'ز',
        'ق' to 'ق', 'غ' to 'ق',
        'ه' to 'ه', 'ح' to 'ه'
    )
    private fun compatibleHead(a: Char, b: Char) = a == b || (phoneticGroup[a] != null && phoneticGroup[a] == phoneticGroup[b])
    fun contextual(phrases: List<SpeechPhrase>, prefix: String): List<SpeechPhrase> {
        val vocabulary = HashSet<String>()
        val looseVocabulary = HashSet<String>()
        val pair = Regex("[\\p{L}‌]+")
        fun index(text: String) {
            var first = ""
            var prior = ""
            var end = 0
            for (match in pair.findAll(text)) {
                val word = match.value
                if (text.substring(end,match.range.first).any { it != ' ' }) { first = ""; prior = "" }
                if (first.isNotEmpty()) {
                    vocabulary += "$first $prior $word"
                    looseVocabulary += "${Persian.looseKey(first)} ${Persian.looseKey(prior)} ${Persian.looseKey(word)}"
                }
                end = match.range.last+1
                first = prior
                prior = word
            }
        }
        index(prefix.takeLast(12000))
        return phrases.map { part ->
            val changes = part.wordChoices().mapNotNull { (span,choices) ->
                val old = part.text.substring(span)
                if (old.length < 3 || old.startsWith('ن') || SpokenClock.number(old)!=null) return@mapNotNull null
                val left = part.text.take(span.first).trimEnd().substringAfterLast(' ')
                val right = part.text.drop(span.last+1).trimStart().substringBefore(' ')
                fun known(w: String) = "$left $w $right" in vocabulary ||
                    "${Persian.looseKey(left)} ${Persian.looseKey(w)} ${Persian.looseKey(right)}" in looseVocabulary
                if (known(old)) return@mapNotNull null
                val replacement = choices.singleOrNull { candidate -> candidate.length >= 3 && !candidate.startsWith('ن') &&
                    pair.matches(candidate) && compatibleHead(candidate.first(),old.first()) &&
                    SpokenClock.number(candidate)==null && known(candidate) }
                replacement?.let { span to it }
            }
            if (!part.needsReview) index(part.text)
            if (changes.isEmpty()) part else {
                var updated = part.text
                for ((span, replacement) in changes.sortedByDescending { it.first.first }) {
                    updated = updated.replaceRange(span, replacement)
                }
                part.copy(text = updated)
            }
        }
    }
}
