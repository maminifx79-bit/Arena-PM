package ir.projectmanager

import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** CI-only: compare speed-specific N-best and local word repairs for best achievable text with one manual phrase selection. */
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
            val start = System.nanoTime()
            PersianModel.session(ctx,notes,enhanced=true) { engine ->
                for (frame in frames) engine.feed(frame)?.let { chunks.add(it) }
                chunks.add(engine.finish())
            }
            val elapsed = (System.nanoTime()-start)/1000000
            val key = "$kind-$condition"
            val count = totals.getOrPut(key) { IntArray(8) }
            count[0]++; count[1] += normalized(raw).length
            val words = chunks.filter { it.words.isNotBlank() }
            val primary = words.joinToString(" ") { it.words }
            val base = distance(normalized(raw),normalized(primary))
            fun best(limit: Int): Int {
                var best = base
                for ((i,part) in words.withIndex()) if (part.uncertain || part.confusableClock()) {
                    for (variant in part.choices().take(limit)) {
                        val text = words.mapIndexed { j,t -> if (i==j) variant else t.words }.joinToString(" ")
                        best = minOf(best,distance(normalized(raw),normalized(text)))
                    }
                }
                return best
            }
            val old = best(3)
            val enhanced = best(5)
            count[2] += base; count[3] += old; count[4] += enhanced
            if (enhanced < old) count[5]++
            count[6] += elapsed.toInt(); count[7] += bytes.size/32
        }
        for ((k,t) in totals) android.util.Log.i("PMpair","SUMMARY $k clips ref primary best3 best5 improved elapsedMs audioMs ${t.joinToString(" ")}")
    }
}
