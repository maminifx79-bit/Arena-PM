package ir.avayekar

/** Post-recognition only. We never receive the recognizer's raw audio. */
object SpeechText {
    private val marker = Regex("(?i)[\\[(<](?:noise|music|silence|inaudible|laughter|نویز|صدای محیط|موسیقی|سکوت|نامفهوم|خنده|سرفه)[\\])>]")
    private val hesitation = Regex("(?<![\\p{L}\\p{N}])(?:اِ{2,}|ا{2,}م+|ام{2,}|آ+م{2,}|اوهوم|هوم{2,}|اِم+|اَه+|اممم+|م{3,}|اه{2,})(?![\\p{L}\\p{N}])")
    private val correction = Regex("(امروز|فردا|پس فردا|پس‌فردا|شنبه|یکشنبه|دوشنبه|سه شنبه|چهارشنبه|پنجشنبه|جمعه)[،, ]+نه(?:[،, ]+(?:ببخشید|منظورم))?[،, ]+(?=امروز|فردا|پس ?فردا|شنبه|یکشنبه|دوشنبه|سه شنبه|چهارشنبه|پنجشنبه|جمعه)")
    private val repeat = Regex("(?<!\\p{L})([\\p{L}‌]{2,30})(?:[،, ]+\\1)+(?!\\p{L})")
    private val fragments = Regex("(?<!\\p{L})([\\p{L}]{2,4})[- ]+(?=\\1[\\p{L}]{2,})")
    fun clean(raw: String, task: Boolean): String {
        var text = raw.replace(marker," ").replace(hesitation," ").replace(Regex("[ \\t]+")," ").trim()
        if (task) text = text.replace(fragments,"").replace(repeat,"$1")
            .replace(correction,"")
            .replace(Regex("پروژه [^،,؛\\n]{1,35}?[،, ]+نه[،, ]+(?:ببخشید |منظورم )?(?=پروژه )"),"")
            .replace(Regex("(?:^| )((?:با|به|برای|ساعت|پروژه) [^ ،,]+) \\1(?= |$)")," $1")
        return text.trim(' ','،',',','؛').takeIf { it.any(Char::isLetterOrDigit) }.orEmpty()
    }
    data class Pick(val text: String,val uncertain: Boolean)
    fun pick(options: List<String>,scores: FloatArray?,task: Boolean): Pick {
        val index = options.indices.firstOrNull { clean(options[it],task).isNotEmpty() } ?: return Pick("",true)
        val raw = options[index]
        val score = scores?.getOrNull(index) ?: -1f
        return Pick(if (task) clean(raw,true) else raw,index != 0 || score in 0f..0.55f || marker.containsMatchIn(raw) ||
            raw.contains("نه ببخشید") || raw.contains("نه منظورم"))
    }
}

object NoteText {
    const val LIMIT = 250000
    private val commands = linkedMapOf("پاراگراف جدید" to "\n\n","خط جدید" to "\n","برو خط بعد" to "\n",
        "علامت سوال" to "؟","علامت سؤال" to "؟","علامت تعجب" to "!","ویرگول" to "،","نقطه سر خط" to ".\n","پایان جمله" to ".")
    private val pattern = Regex("(?<!\\S)(?:${commands.keys.joinToString("|")})(?!\\S)")
    fun append(previous: String,raw: String,clean: Boolean,dictate: Boolean,paragraph: Boolean): String {
        val text = if (clean) SpeechText.clean(raw,false) else raw.trim()
        if (text.isBlank()) return previous
        val chunk = if (dictate) text.replace(pattern) { commands.getValue(it.value) }
            .replace(Regex(" +([،؟!.])"),"$1").replace(Regex(" *\\n *"),"\n") else text
        val join = when {
            previous.isEmpty() || previous.last().isWhitespace() || chunk.first() in "،؟!.\n" -> ""
            paragraph -> "\n\n"
            else -> " "
        }
        return previous + join + chunk
    }
}
