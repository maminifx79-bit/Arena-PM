package ir.projectmanager

import kotlin.math.*

/** A second, in-memory view for note recognition only. Estimate stationary noise
 * per frequency band; keep a floor so fricatives and weak syllables survive.
 * 32 ms Hann windows with 50% overlap, padded at both ends. */
internal object NoteAudio {
    // A persistent broadband floor, rather than a single loud click or silence.
    fun noisy(samples: ShortArray,length: Int): Boolean {
        val frames = minOf(length, samples.size)/320
        if (frames < 20) return false
        val powers = DoubleArray(frames) { f ->
            var e = 0.0
            for (i in f*320 until f*320+320) e += samples[i].toDouble()*samples[i]
            e/320
        }
        powers.sort()
        val floor = powers[frames/10]
        val speech = powers[frames*9/10]
        return floor > 400 && floor > speech*.0012 && floor < speech*.18
    }
    fun choose(original: Transcript,filtered: Transcript): Transcript {
        if (filtered.words.isBlank() || original.words.isBlank() || original.words == filtered.words) return original
        val a = original.words.split(' '); val b = filtered.words.split(' ')
        // Do not silently trade amounts, names or negations for a cleaner signal.
        val safe = a.size == b.size && a.size in 3..64 && original.weak.isNotEmpty() &&
            filtered.weak.size < original.weak.size && a.indices.all { i ->
                a[i] == b[i] || i in original.weak && i !in filtered.weak &&
                    a[i].length >= 3 && b[i].length >= 3 && similar(a[i],b[i])
            }
        val selected = if (safe) filtered else original
        return selected.copy(uncertain=true,alternatives=listOf(if (safe) original.words else filtered.words))
    }
    private val phonetic = mapOf(
        'ا' to 'ا', 'آ' to 'ا', 'ع' to 'ا',
        'ت' to 'ت', 'ط' to 'ت',
        'س' to 'س', 'ص' to 'س', 'ث' to 'س',
        'ز' to 'ز', 'ذ' to 'ز', 'ض' to 'ز', 'ظ' to 'ز',
        'ق' to 'ق', 'غ' to 'ق',
        'ه' to 'ه', 'ح' to 'ه'
    )
    private fun similar(a: String,b: String): Boolean {
        val headOk = a.first() == b.first() || (phonetic[a.first()] != null && phonetic[a.first()] == phonetic[b.first()])
        if (!headOk || a.startsWith('ن') || b.startsWith('ن') || a.any(Char::isDigit) || b.any(Char::isDigit)) return false
        if (SpokenClock.number(a) != null || SpokenClock.number(b) != null) return false
        return a.commonPrefixWith(b).length + a.commonSuffixWith(b).length >= maxOf(a.length,b.length)-1
    }
    private const val N = 512
    private const val step = N / 2
    private val window = DoubleArray(N) { .5 - .5*cos(2*PI*(it+.5)/N) }
    private val cosine = DoubleArray(step) { cos(2*PI*it/N) }
    private val sine = DoubleArray(step) { sin(2*PI*it/N) }
    private fun fft(x: DoubleArray,y: DoubleArray,inverse: Boolean) {
        var j = 0
        for (i in 1 until N) {
            var bit = step
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val a = x[i]; x[i] = x[j]; x[j] = a
                val b = y[i]; y[i] = y[j]; y[j] = b
            }
        }
        var half = 1
        while (half < N) {
            for (k in 0 until half) {
                val idx = k*step/half
                val c = cosine[idx]
                val s = if (inverse) sine[idx] else -sine[idx]
                for (i in k until N step (half*2)) {
                    val b = i+half
                    val re = c*x[b]-s*y[b]
                    val im = s*x[b]+c*y[b]
                    x[b] = x[i]-re; y[b] = y[i]-im
                    x[i] += re; y[i] += im
                }
            }
            half *= 2
        }
    }
    fun filter(samples: ShortArray,length: Int): ShortArray {
        require(length in 0..minOf(samples.size,16000*45))
        if (length < N*4) return samples.copyOf(length)
        val x = DoubleArray(N); val y = DoubleArray(N)
        fun frame(start: Int) {
            y.fill(0.0)
            for (i in x.indices) x[i] = if (start+i in 0 until length) samples[start+i]*window[i] else 0.0
            fft(x,y,false)
        }
        fun power(k: Int) = x[k]*x[k]+y[k]*y[k]
        // Sample up to 96 complete windows, independent of duration.
        val count = minOf(96,length/step-1)
        val bins = Array(step+1) { DoubleArray(count) }
        repeat(count) { f ->
            frame((length-N)*f/(count-1))
            for (k in bins.indices) bins[k][f] = power(k)
        }
        val floor = DoubleArray(bins.size) { k -> bins[k].sort(); bins[k][count/6]*5.0 }
        val out = DoubleArray(length)
        val gain = DoubleArray(bins.size) { 1.0 }
        for (start in -step until length step step) {
            frame(start)
            for (k in bins.indices) {
                val p = power(k)
                val g = if (floor[k] < 1.0) 1.0 else (1.0-1.4*floor[k]/(p+1.0)).coerceIn(.14,1.0)
                gain[k] = .2*gain[k]+.8*g
            }
            for (k in x.indices) {
                val i = minOf(k,N-k)
                val g = (2*gain[i]+gain[maxOf(0,i-1)]+gain[minOf(step,i+1)])*.25
                x[k] *= g; y[k] *= g
            }
            fft(x,y,true)
            for (i in maxOf(0,-start) until minOf(N,length-start)) out[start+i] += x[i]/N
        }
        return ShortArray(length) { out[it].roundToInt().coerceIn(-32768,32767).toShort() }
    }
}
