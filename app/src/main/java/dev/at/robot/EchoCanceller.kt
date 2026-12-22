package dev.at.robot

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/* AT's echo canceller: takes what the Echo plays (the reference, from playback capture) out of what her microphone
 * hears, so "hey AT" is heard over music without turning the music down. Plain Kotlin (no Android), tested on the PC
 * with recordings from the Echo (EchoTest).
 *   1. an adaptive filter (partitioned-block frequency-domain NLMS, 16 kHz, blocks of 256, 8 partitions: 128 ms of
 *      echo path) learns how the speaker sounds at the mic and subtracts its estimate;
 *   2. its step adapts per frequency: small while the near voice is louder than the echo (it does not learn the voice);
 *   3. residual echo suppression: what is left of the echo, per frequency, is turned down (a Wiener-like gain).
 * The reference must come before the echo in the mic: Delay finds by how much, and the caller delays the reference. */
class EchoCanceller(private val parts: Int = 8) {
    companion object { const val N = 256; private const val M = 2 * N; private const val K = N + 1
        const val LATENCY = N / 2 }                              // the residual suppression's delay (samples)

    private val fft = Fft(M)
    private val xHist = Array(parts) { FloatArray(2 * K) }      // the reference's spectra, newest first (re, im)
    private val w = Array(parts) { FloatArray(2 * K) }          // the filter
    private val xBuf = FloatArray(M)                            // the last 2N reference samples
    private val pow = FloatArray(K) { 1f }                      // the reference's power per bin (smoothed)
    private val tmp = FloatArray(2 * M); private val tmp2 = FloatArray(2 * M)
    private val yS = FloatArray(2 * K); private val eS = FloatArray(2 * K)
    private var constrainNext = 0
    private var blocks = 0
    // residual suppression, as a short-time process on (error, echo estimate): Hann 50%
    private val win = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val sFft = Fft(N)
    private val eHist = FloatArray(N); private val yHist = FloatArray(N)
    private val outOla = FloatArray(N)
    private val gain = FloatArray(N / 2 + 1) { 1f }
    private val eP = FloatArray(N / 2 + 1); private val yP = FloatArray(N / 2 + 1)
    var suppress = true
    var strength = 1f                                           // residual suppression: how hard
    var mu = 0.5f

    /* one block: mic and ref are N samples each (as floats, -32768..32767); returns N cleaned samples */
    fun process(mic: FloatArray, ref: FloatArray, out: FloatArray) {
        // the reference block into the 2N buffer and its spectrum to the head of the history
        System.arraycopy(xBuf, N, xBuf, 0, N); System.arraycopy(ref, 0, xBuf, N, N)
        val last = xHist[parts - 1]
        for (p in parts - 1 downTo 1) xHist[p] = xHist[p - 1]
        xHist[0] = last
        realSpectrum(xBuf, xHist[0])
        for (k in 0 until K) { val re = xHist[0][2 * k]; val im = xHist[0][2 * k + 1]; pow[k] = 0.9f * pow[k] + 0.1f * (re * re + im * im) }
        // the echo estimate: sum over partitions of W * X, back to time, the last N samples
        java.util.Arrays.fill(yS, 0f)
        for (p in 0 until parts) { val x = xHist[p]; val wp = w[p]
            for (k in 0 until K) { val a = wp[2 * k]; val b = wp[2 * k + 1]; val c = x[2 * k]; val d = x[2 * k + 1]
                yS[2 * k] += a * c - b * d; yS[2 * k + 1] += a * d + b * c } }
        val y = timeFrom(yS)                                      // M samples, the valid ones in [N, M)
        val e = FloatArray(N)
        for (i in 0 until N) e[i] = mic[i] - y[N + i]
        // the error's spectrum (zeros, then e) for the update
        java.util.Arrays.fill(tmp, 0f)
        for (i in 0 until N) tmp[2 * (N + i)] = e[i]
        fft.forward(tmp)
        for (k in 0 until K) { eS[2 * k] = tmp[2 * k]; eS[2 * k + 1] = tmp[2 * k + 1] }
        // the step per bin: normalised by the reference's power, smaller when the error is far bigger than the echo
        // estimate (the near voice talking: do not learn it)
        // (while it is still learning, the full step: the error is all echo then)
        blocks++
        var ePow = 0f; var yPow = 0f; var dPow = 0f
        for (i in 0 until N) { ePow += e[i] * e[i]; dPow += mic[i] * mic[i] }
        for (i in 0 until N) yPow += y[N + i] * y[N + i]
        // the near voice: the error well above the echo estimate once it has learnt (then a small step)
        val nearTalk = blocks > 120 && ePow > 3f * yPow && ePow > 0.3f * dPow
        val step = if (nearTalk) mu * 0.05f else mu
        var avgPow = 0f; for (k in 0 until K) avgPow += pow[k]; avgPow /= K
        for (p in 0 until parts) { val x = xHist[p]; val wp = w[p]
            for (k in 0 until K) {
                val m = step / (parts * (pow[k] + 0.01f * avgPow) + 1f)
                val c = x[2 * k]; val d = x[2 * k + 1]; val er = eS[2 * k]; val ei = eS[2 * k + 1]
                // W += m * conj(X) * E
                wp[2 * k] += m * (c * er + d * ei); wp[2 * k + 1] += m * (c * ei - d * er)
            } }
        // the gradient constraint, one partition per block (keeps the filter causal and N long per partition)
        constrain(w[constrainNext]); constrainNext = (constrainNext + 1) % parts
        if (!suppress) { System.arraycopy(e, 0, out, 0, N); return }
        // residual echo suppression on (e, echo estimate y), two half-blocks of 128 with 50% overlap
        val yv = FloatArray(N) { y[N + it] }
        residual(e, yv, out)
    }

    private val stepE = FloatArray(N); private val stepY = FloatArray(N)
    private val sre = FloatArray(2 * N); private val sry = FloatArray(2 * N)
    private var olaTail = FloatArray(N / 2)
    private fun residual(e: FloatArray, y: FloatArray, out: FloatArray) {
        val h = N / 2
        for (half in 0..1) {
            // the frame: the previous 128 and these 128
            System.arraycopy(eHist, h, stepE, 0, h); System.arraycopy(e, half * h, stepE, h, h)
            System.arraycopy(yHist, h, stepY, 0, h); System.arraycopy(y, half * h, stepY, h, h)
            System.arraycopy(stepE, 0, eHist, 0, N); System.arraycopy(stepY, 0, yHist, 0, N)
            for (i in 0 until N) { sre[2 * i] = stepE[i] * win[i]; sre[2 * i + 1] = 0f; sry[2 * i] = stepY[i] * win[i]; sry[2 * i + 1] = 0f }
            sFft.forward(sre); sFft.forward(sry)
            for (k in 0..h) {
                val ep = sre[2 * k] * sre[2 * k] + sre[2 * k + 1] * sre[2 * k + 1]
                val yp = sry[2 * k] * sry[2 * k] + sry[2 * k + 1] * sry[2 * k + 1]
                eP[k] = 0.6f * eP[k] + 0.4f * ep; yP[k] = 0.6f * yP[k] + 0.4f * yp
                // what is left of the echo in e is about a fraction of the estimate; keep the rest
                val g = (1f - strength * 0.4f * yP[k] / (eP[k] + 1f)).coerceIn(0.06f, 1f)
                gain[k] = if (g < gain[k]) g else 0.7f * gain[k] + 0.3f * g        // down at once, up softly
                val gg = gain[k]
                sre[2 * k] *= gg; sre[2 * k + 1] *= gg
                if (k in 1 until h) { val m = N - k; sre[2 * m] *= gg; sre[2 * m + 1] *= gg }
            }
            sFft.inverse(sre)
            // overlap-add (Hann at 50% sums to 1)
            for (i in 0 until h) out[half * h + i] = olaTail[i] + sre[2 * i]
            for (i in 0 until h) olaTail[i] = sre[2 * (h + i)]
        }
    }

    private fun realSpectrum(x: FloatArray, dst: FloatArray) {
        for (i in 0 until M) { tmp2[2 * i] = x[i]; tmp2[2 * i + 1] = 0f }
        fft.forward(tmp2)
        for (k in 0 until K) { dst[2 * k] = tmp2[2 * k]; dst[2 * k + 1] = tmp2[2 * k + 1] }
    }

    private val tOut = FloatArray(M)
    private fun timeFrom(s: FloatArray): FloatArray {
        for (k in 0 until K) { tmp2[2 * k] = s[2 * k]; tmp2[2 * k + 1] = s[2 * k + 1] }
        for (k in 1 until N) { tmp2[2 * (M - k)] = s[2 * k]; tmp2[2 * (M - k) + 1] = -s[2 * k + 1] }
        fft.inverse(tmp2)
        for (i in 0 until M) tOut[i] = tmp2[2 * i]
        return tOut
    }

    private fun constrain(wp: FloatArray) {
        for (k in 0 until K) { tmp2[2 * k] = wp[2 * k]; tmp2[2 * k + 1] = wp[2 * k + 1] }
        for (k in 1 until N) { tmp2[2 * (M - k)] = wp[2 * k]; tmp2[2 * (M - k) + 1] = -wp[2 * k + 1] }
        fft.inverse(tmp2)
        for (i in N until M) { tmp2[2 * i] = 0f; tmp2[2 * i + 1] = 0f }
        for (i in 0 until N) tmp2[2 * i + 1] = 0f
        fft.forward(tmp2)
        for (k in 0 until K) { wp[2 * k] = tmp2[2 * k]; wp[2 * k + 1] = tmp2[2 * k + 1] }
    }

    fun reset() { for (p in 0 until parts) java.util.Arrays.fill(w[p], 0f) }
}

/* How much later the reference shows up in the mic (in samples; negative: the mic hears it first), from 10 ms energy
 * envelopes cross-correlated over the given lag range, refined to 1 ms on the signals. */
object Delay {
    fun estimate(mic: ShortArray, ref: ShortArray, maxLagMs: Int = 400): Int? {
        val f = 160
        fun env(s: ShortArray) = FloatArray(s.size / f) { j -> var e = 0.0; for (i in j * f until (j + 1) * f) e += s[i].toDouble() * s[i]; kotlin.math.ln(1 + e).toFloat() }
        val a = env(mic); val b = env(ref)
        val n = min(a.size, b.size)
        if (n < 100) return null
        fun norm(v: FloatArray) { val m = v.take(n).average().toFloat(); for (i in 0 until n) v[i] -= m }
        norm(a); norm(b)
        val L = maxLagMs / 10
        var best = 0; var bestV = -1e9
        for (lag in -L..L) {
            var s = 0.0
            for (i in max(0, lag) until min(n, n + lag)) s += a[i] * b[i - lag]
            if (s > bestV) { bestV = s; best = lag }
        }
        // finer: around best*160 on the signals themselves, in 1 ms steps (correlation of samples)
        var fine = best * f; var fv = -1e18
        for (lag in best * f - f..best * f + f step 16) {
            var s = 0.0
            val from = max(0, lag); val to = min(min(mic.size, ref.size + lag), from + 32000)
            for (i in from until to) s += mic[i].toDouble() * ref[i - lag]
            if (s > fv) { fv = s; fine = lag }
        }
        return fine
    }
}

/* a small radix-2 complex FFT, interleaved (re, im) */
class Fft(private val n: Int) {
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private val rev = IntArray(n).also { r -> val bits = Integer.numberOfTrailingZeros(n); for (i in 0 until n) r[i] = Integer.reverse(i) ushr (32 - bits) }
    fun forward(a: FloatArray) = run(a, false)
    fun inverse(a: FloatArray) { run(a, true); val s = 1f / n; for (i in 0 until 2 * n) a[i] *= s }
    private fun run(a: FloatArray, inv: Boolean) {
        for (i in 0 until n) { val j = rev[i]; if (j > i) { var t = a[2 * i]; a[2 * i] = a[2 * j]; a[2 * j] = t; t = a[2 * i + 1]; a[2 * i + 1] = a[2 * j + 1]; a[2 * j + 1] = t } }
        var len = 2
        while (len <= n) {
            val step = n / len; val half = len / 2
            var i = 0
            while (i < n) {
                for (j in 0 until half) {
                    val wr = cosT[j * step]; val wi = if (inv) sinT[j * step] else -sinT[j * step]
                    val u = i + j; val v = u + half
                    val xr = a[2 * v] * wr - a[2 * v + 1] * wi; val xi = a[2 * v] * wi + a[2 * v + 1] * wr
                    a[2 * v] = a[2 * u] - xr; a[2 * v + 1] = a[2 * u + 1] - xi
                    a[2 * u] += xr; a[2 * u + 1] += xi
                }
                i += len
            }
            len *= 2
        }
    }
}
