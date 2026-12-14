package ir.projectmanager

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** CI-only: identical PCM, separate decoders, no manual selection or transcript repair. */
class NoteReplay {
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
        val expected = files.open("notes10.tsv").bufferedReader().use { it.readLines() }.associate {
            val (_,spoken,answer) = it.split('\t')
            spoken to answer.replace("\\n","\n")
        }
        val totals = mutableMapOf<String,IntArray>()
        val cases = files.open("paired/index.tsv").bufferedReader().use { it.readLines() }
        check(cases.size == 40)
        for (case in cases) {
            val (file,kind,condition,raw) = case.split('\t')
            val bytes = files.open("paired/$file").use { it.readBytes() }
            val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val frames = mutableListOf<ShortArray>()
            while (data.hasRemaining()) frames += ShortArray(minOf(1600,data.remaining())).also { data.get(it) }
            val a = mutableListOf<String>()
            val b = mutableListOf<String>()
            val t = totals.getOrPut(condition) { IntArray(9) }
            val start = System.nanoTime()
            PersianModel9.session(ctx,true) { engine ->
                for (frame in frames) engine.feed(frame)?.let { a.add(it.words) }
                a.add(engine.finish().words)
            }
            val mid = System.nanoTime()
            PersianModel.session(ctx,true) { engine ->
                for (frame in frames) engine.feed(frame)?.let { b.add(it.words) }
                b.add(engine.finish().words)
            }
            t[7] += ((mid-start)/1000000).toInt()
            t[8] += ((System.nanoTime()-mid)/1000000).toInt()
            val old = a.filter(String::isNotBlank).map { SpeechPhrase(it,emptyList()) }
            val next = b.filter(String::isNotBlank).map { SpeechPhrase(it,emptyList()) }
            val ref = expected.getValue(raw)
            check(ref.isNotBlank() && kind == "notes")
            t[0]++
            t[1] += distance(normalized(raw),normalized(a.joinToString(" ")))
            t[2] += distance(normalized(raw),normalized(b.joinToString(" ")))
            t[3] += normalized(raw).length
            t[4] += distance(ref,SmartNote9.draft(old,emptyMap()))
            t[5] += distance(ref,SmartNote.draft(next,emptyMap()))
            t[6] += ref.length
        }
        for ((key,t) in totals) android.util.Log.i("PMpair","SUMMARY $key clips raw9 raw10 chars formatted9 formatted10 chars ms9 ms10 ${t.joinToString(" ")}")
    }
}
