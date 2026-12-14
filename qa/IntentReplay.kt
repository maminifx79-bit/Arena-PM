package ir.projectmanager

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** CI-only: one recognition, two text pipelines, no manual selection or transcript repair. */
class IntentReplay {
    private fun normalized(text: String) = Persian.normalize(text).filter(Char::isLetterOrDigit)
    private fun distance(a: String,b: String): Int {
        var row = IntArray(b.length+1) { it }
        for (i in a.indices) {
            val next = IntArray(row.size)
            next[0] = i+1
            for (j in b.indices) next[j+1] = minOf(row[j+1]+1,next[j]+1,row[j]+if(a[i]==b[j]) 0 else 1)
            row = next
        }
        return row.last()
    }
    @Test fun compare() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val ctx = test.targetContext
        val files = test.context.assets
        val expected = files.open("persian-intent.tsv").bufferedReader().use { it.readLines() }.associate {
            val (_,spoken,answer) = it.split('\t')
            spoken to answer.replace("\\n","\n")
        }
        val day = java.time.LocalDate.of(2026,12,13)
        val projects = listOf(Vocabulary("work",listOf("کاری")))
        val totals = mutableMapOf<String,IntArray>()
        val cases = files.open("paired/index.tsv").bufferedReader().use { it.readLines() }
        check(cases.size == 40)
        for (case in cases) {
            val (file,kind,condition,raw) = case.split('\t')
            val bytes = files.open("paired/$file").use { it.readBytes() }
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frames = mutableListOf<ShortArray>()
            while (data.hasRemaining()) frames += ShortArray(minOf(1600,data.remaining())).also { data.get(it) }
            val notes = kind == "notes"
            val chunks = mutableListOf<Transcript>()
            PersianModel.session(ctx,notes) { engine ->
                for (frame in frames) engine.feed(frame)?.let { chunks.add(it) }
                chunks.add(engine.finish())
            }
            val ref = expected.getValue(raw)
            val words = chunks.map { if (notes) it.words else SpeechText.taskSegment(if (it.uncertain)
                SpeechContext.choose(it.words,it.alternatives,setOf("کاری")) else it.words) }.filter(String::isNotBlank)
            val t = totals.getOrPut("$kind-$condition") { IntArray(6) }
            t[0]++
            t[1] += distance(normalized(raw),normalized(words.joinToString(" ")))
            t[2] += normalized(raw).length
            if (notes) {
                val phrases = words.map { SpeechPhrase(it,emptyList()) }
                val old = NoteText5.replay("",phrases,emptyMap())
                val proposed = SmartNote.draft(phrases,emptyMap())
                t[3] += distance(ref,old)
                t[4] += distance(ref,proposed)
                t[5] += ref.length
            } else {
                val input = words.joinToString("\n")
                fun correct(row: Suggestion?) = row?.project == "work" && row.date == day.plusDays(1) && row.time?.toString() == ref
                if (correct(QuickParser5.parse(input,day,projects,voice=true).singleOrNull())) t[3]++
                if (correct(QuickParser.parse(input,day,projects,voice=true).singleOrNull())) t[4]++
                t[5]++
            }
        }
        for ((key,t) in totals) android.util.Log.i("PMpair","SUMMARY $key clips rawErrors rawChars v5 v6 denominator ${t.joinToString(" ")}")
    }
}
