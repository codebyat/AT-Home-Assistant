package dev.at.robot

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/* Speech as numbers: 12 MFCCs (c1..c12) every 10 ms from 16 kHz audio, each feature's mean over the clip taken out
 * (so a louder or quieter take, or another room, matters less). The standard front end of speech recognition, small
 * enough for the Echo: 25 ms frames, a 512-point FFT, 26 mel bands from 60 Hz to 7.6 kHz. */
object Mfcc {
    const val FRAME = 400
    const val HOP = 160
    private const val NFFT = 512
    private const val MELS = 26
    private const val CEPS = 13

    private val window = FloatArray(FRAME) { (0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
    private val bank: Array<FloatArray>
    private val dct = Array(CEPS) { k -> FloatArray(MELS) { m -> cos(PI * k * (m + 0.5) / MELS).toFloat() } }
    private val cosT = FloatArray(NFFT / 2) { cos(2 * PI * it / NFFT).toFloat() }
    private val sinT = FloatArray(NFFT / 2) { kotlin.math.sin(2 * PI * it / NFFT).toFloat() }

    init {
        fun mel(f: Double) = 2595 * kotlin.math.log10(1 + f / 700)
        fun hz(m: Double) = 700 * (Math.pow(10.0, m / 2595) - 1)
        val lo = mel(60.0); val hi = mel(7600.0)
        val pts = DoubleArray(MELS + 2) { hz(lo + (hi - lo) * it / (MELS + 1)) * NFFT / 16000 }
        bank = Array(MELS) { m ->
            FloatArray(NFFT / 2 + 1) { k ->
                val l = pts[m]; val c = pts[m + 1]; val r = pts[m + 2]
                when {
                    k < l || k > r -> 0f
                    k <= c -> ((k - l) / (c - l)).toFloat()
                    else -> ((r - k) / (r - c)).toFloat()
                }
            }
        }
    }

    fun frames(n: Int) = if (n < FRAME) 0 else 1 + (n - FRAME) / HOP

    /* pcm[from until to] -> frames x 12 */
    fun features(pcm: ShortArray, from: Int = 0, to: Int = pcm.size, cmn: Boolean = false): Array<FloatArray> {
        val nf = frames(to - from)
        val out = Array(nf) { FloatArray(CEPS - 1) }
        val re = FloatArray(NFFT); val im = FloatArray(NFFT); val mel = FloatArray(MELS)
        for (f in 0 until nf) {
            val s = from + f * HOP
            var prev = pcm[s].toFloat()
            for (i in 0 until NFFT) {
                if (i < FRAME) {
                    val x = pcm[s + i].toFloat()
                    re[i] = (x - 0.97f * prev) * window[i]       // pre-emphasis, then the window
                    prev = x
                } else re[i] = 0f
                im[i] = 0f
            }
            fft(re, im)
            for (m in 0 until MELS) {
                var e = 0f
                val w = bank[m]
                for (k in 0..NFFT / 2) if (w[k] != 0f) e += w[k] * (re[k] * re[k] + im[k] * im[k])
                mel[m] = ln(max(e, 1e-3f))
            }
            for (k in 1 until CEPS) {
                var c = 0f
                for (m in 0 until MELS) c += dct[k][m] * mel[m]
                out[f][k - 1] = c
            }
        }
        // the clip's mean out of each coefficient: only when asked. A takes' and a sentence's means differ (the rest of
        // the sentence moves it), and the microphone is always the same one; loudness is c0's, which is left out anyway
        if (cmn && nf > 0) for (k in 0 until CEPS - 1) {
            var mean = 0f
            for (f in 0 until nf) mean += out[f][k]
            mean /= nf
            for (f in 0 until nf) out[f][k] -= mean
        }
        return out
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var len = 2
        while (len <= n) {
            val step = n / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val wr = cosT[k * step]; val wi = -sinT[k * step]
                val a = i + k; val b = a + len / 2
                val xr = re[b] * wr - im[b] * wi; val xi = re[b] * wi + im[b] * wr
                re[b] = re[a] - xr; im[b] = im[a] - xi
                re[a] += xr; im[a] += xi
            }
            len = len shl 1
        }
    }

    fun dist(a: FloatArray, b: FloatArray): Float {
        var s = 0f
        for (i in a.indices) { val d = a[i] - b[i]; s += d * d }
        return sqrt(s)
    }
}
