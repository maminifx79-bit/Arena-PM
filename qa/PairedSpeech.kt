package ir.projectmanager

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.vosk.Model
import org.vosk.Recognizer

/** CI-only: replay the same PCM through both Android decoding paths. */
class PairedSpeech {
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
        val totals = mutableMapOf<String,IntArray>()
        val base = Model(PersianModel.files(ctx).absolutePath)
        try {
            val cases = files.open("paired/index.tsv").bufferedReader().use { it.readLines() }
            check(cases.size == 40)
            for (case in cases) {
                val (file,kind,condition,raw) = case.split('\t')
                val data = ByteBuffer.wrap(files.open("paired/$file").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val frames = mutableListOf<ShortArray>()
                while (data.hasRemaining()) frames += ShortArray(minOf(1600,data.remaining())).also { data.get(it) }
                val old = mutableListOf<String>()
                Recognizer(base,16000f).use { rec ->
                    rec.setWords(true)
                    for (frame in frames) if (rec.acceptWaveForm(frame,frame.size)) old += Transcript.parse(rec.result).words
                    old += Transcript.parse(rec.finalResult).words
                }
                val chunks = mutableListOf<Transcript>()
                val notes = kind == "notes"
                PersianModel.session(ctx,notes) { engine ->
                    for (frame in frames) engine.feed(frame)?.let { chunks.add(it) }
                    chunks.add(engine.finish())
                }
                val names = setOf("آسمان","باران","کاری","خانه","طراحیسایت")
                val words = chunks.filter { it.words.isNotBlank() }.map {
                    if (it.uncertain && !notes) SpeechContext.choose(it.words,it.alternatives,names) else it.words
                }
                fun render(parts: List<String>,v4: Boolean): String {
                    if (!notes) return normalized(parts.joinToString(" "))
                    if (!v4) return normalized(parts.joinToString(" ").replace(Regex("(?<!\\S)(?:ویرگول|خط جدید|پایان جمله|علامت سوال)(?!\\S)")," "))
                    return normalized(parts.fold("") { acc, s -> NoteText.append(acc,s,true,true,false) })
                }
                val ref = render(listOf(raw),true)
                val before = distance(ref,render(old,false))
                val after = distance(ref,render(words,true))
                val key = "$kind-$condition"
                val count = totals.getOrPut(key) { IntArray(5) }
                count[0]++; count[1] += ref.length; count[2] += before; count[3] += after
                if (chunks.any { it.alternatives.isNotEmpty() }) count[4]++
                android.util.Log.i("PMpair","$file $before $after")
            }
            for ((k,t) in totals) android.util.Log.i("PMpair","SUMMARY $k clips ref v3 v4 withAlternatives ${t.joinToString(" ")}")
        } finally { base.close() }
    }
}
