package ir.projectmanager

import org.junit.jupiter.api.Test

/** Offline, text-only comparison. Do not interpret exact joins as acoustic accuracy. */
class ComparePauses {
    private class Counts {
        var old = 0
        var new = 0
        var total = 0
        fun record(before: Boolean,after: Boolean) {
            if (before) old++
            if (after) new++
            total++
        }
        override fun toString() = "v4=$old candidate=$new total=$total"
    }
    private fun eachSplit(text: String,check: (List<String>) -> Unit) {
        val words = text.split(' ')
        for (mask in 0 until (1 shl (words.size-1))) {
            val parts = mutableListOf(words.first())
            for (i in 1 until words.size) {
                if (mask and (1 shl (i-1)) == 0) parts[parts.lastIndex] += " "+words[i]
                else parts.add(words[i])
            }
            check(parts)
        }
    }
    @Test fun compare() {
        val keys = setOf("بازاریابیبینالمللشرق","طراحیوبسایتفروشگاه")
        val tasks = Counts()
        val notes = Counts()
        for (source in listOf("پروژه بازاریابی بین الملل شرق", "برای پروژه طراحی وب سایت فروشگاه",
            "ساعت پنج و سی و سه دقیقه عصر", "ساعت هفت و ربع صبح", "ساعت یه ربع به دو ظهر",
            "ساعت یازده و نیم قبل از ظهر", "در همان پروژه", "پس فردا", "سه شنبه")) eachSplit(source) { parts ->
            val raw = parts.joinToString("\n")
            tasks.record(SpeechText4.taskBatch(raw,keys)==source,SpeechText.taskBatch(raw,keys)==source)
        }
        // Only commands already present in Preview 4; identical settings.
        for ((source,end) in mapOf("نقطه برو خط بعد" to ".\n", "نقطه سر خط" to ".\n", "نقطه سر سطر" to ".\n",
            "برو سطر بعد" to "\n", "علامت تعجب" to "!", "علامت سوال" to "؟", "مورد بعدی" to "\n• ",
            "دو نقطه" to ":", "نقطه ویرگول" to "؛", "پایان جمله" to ".", "پاراگراف جدید" to "\n\n")) eachSplit(source) { parts ->
            for (paragraph in listOf(false,true)) {
                val prefs = mapOf("note.paragraph" to paragraph.toString())
                val old = parts.fold("آزمایش") { acc,s ->
                    val (base,phrase) = NoteText4.bridge(acc,s,0)
                    NoteText4.append(base,phrase,true,true,paragraph)
                }
                val new = parts.fold("آزمایش") { acc,s -> NoteText.render(acc,s,0,prefs) }
                notes.record(old=="آزمایش$end",new=="آزمایش$end")
            }
        }
        println("PAUSES task joins $tasks")
        println("PAUSES note punctuation $notes")
    }
}
