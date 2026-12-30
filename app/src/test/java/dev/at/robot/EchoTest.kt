package dev.at.robot

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/* The echo canceller on real recordings from the Echo (tools/cap-measure.ps1: tests/cap-mic.wav, cap-ref.wav, a
 * song through YouTube Music): how well the two match (correlation at the best delay), how much of the music it
 * takes out (ERLE) for a few settings, and a spoken sentence mixed into the mic at the music's loudness: how much
 * clearer it comes out. */
class EchoTest {
    private val dir = if (File("tests").isDirectory) File("tests") else File("../tests")
    private fun wav(f: File): ShortArray { val b = f.readBytes(); return ShortArray((b.size - 44) / 2) { i -> ((b[44 + 2 * i].toInt() and 255) or (b[45 + 2 * i].toInt() shl 8)).toShort() } }
    private fun db(x: Double) = 10 * log10(maxOf(x, 1e-12))
    private fun save(name: String, a: FloatArray) {
        val n = a.size; val o = java.io.ByteArrayOutputStream()
        fun i32(v: Int) { o.write(v and 255); o.write(v shr 8 and 255); o.write(v shr 16 and 255); o.write(v shr 24 and 255) }
        fun i16(v: Int) { o.write(v and 255); o.write(v shr 8 and 255) }
        o.write("RIFF".toByteArray()); i32(36 + n * 2); o.write("WAVEfmt ".toByteArray()); i32(16); i16(1); i16(1); i32(16000); i32(32000); i16(2); i16(16)
        o.write("data".toByteArray()); i32(n * 2); for (v in a) i16(v.toInt().coerceIn(-32768, 32767))
        File(dir, name).writeBytes(o.toByteArray())
    }

    /* noise through a known echo path (a delay, a decay): it must take out most of it */
    @Test fun synthetic() {
        val n = 16000 * 6; val rnd = java.util.Random(1)
        val ref = FloatArray(n) { (rnd.nextGaussian() * 3000).toFloat() }
        val h = FloatArray(400) { if (it < 40) 0f else (0.3 * Math.exp(-(it - 40) / 60.0) * (if (it % 2 == 0) 1 else -1)).toFloat() }
        val mic = FloatArray(n); for (i in 0 until n) { var s = 0f; for (j in h.indices) if (i - j >= 0) s += h[j] * ref[i - j]; mic[i] = s }
        val N = EchoCanceller.N; val aec = EchoCanceller(8).also { it.suppress = false }
        val m = FloatArray(N); val r = FloatArray(N); val o = FloatArray(N); var pm = 0.0; var po = 0.0
        var b = 0
        while (b + N <= n) { System.arraycopy(mic, b, m, 0, N); System.arraycopy(ref, b, r, 0, N); aec.process(m, r, o)
            if (b > 3 * 16000) for (i in 0 until N) { pm += m[i].toDouble() * m[i]; po += o[i].toDouble() * o[i] }; b += N }
        println("synthetic: taken out %.1f dB".format(db(pm / po)))
        org.junit.Assert.assertTrue("the canceller does not cancel", db(pm / po) > 25)
    }

    /* fine delay per window (1 sample) and coherence per band at that delay: is the echo linear? does it drift? */
    @Test fun analyse() {
        val fm = File(dir, "cap-mic.wav"); val fr = File(dir, "cap-ref.wav"); assumeTrue(fm.exists() && fr.exists())
        val mic = wav(fm); val ref = wav(fr)
        val d0 = coarse(mic, ref).also { println("coarse delay: $it samples") }
        for (w0 in listOf(1, 3, 5, 7, 9)) {
            val f0 = w0 * 16000; val ln = 16000; var bl = 0; var bc = -1.0
            for (lag in d0 - 64..d0 + 64) { var s = 0.0; var e1 = 0.0; var e2 = 0.0
                for (i in f0 until f0 + ln) { val j = i - lag; if (j in ref.indices) { s += mic[i].toDouble() * ref[j]; e1 += mic[i].toDouble() * mic[i]; e2 += ref[j].toDouble() * ref[j] } }
                val c = s / sqrt(e1 * e2); if (c > bc) { bc = c; bl = lag } }
            println("fine window $w0 s: %.3f at %d samples".format(bc, bl))
        }
        // coherence (Welch, 512 points) at the delay, from 1 to 11 s
        val n = 512; val f = Fft(n); val sxx = DoubleArray(n / 2); val syy = DoubleArray(n / 2); val sxr = DoubleArray(n / 2); val sxi = DoubleArray(n / 2)
        val a = FloatArray(2 * n); val b = FloatArray(2 * n)
        var i0 = 16000
        while (i0 + n < 11 * 16000) {
            for (i in 0 until n) { val wv = (0.5 - 0.5 * Math.cos(2 * Math.PI * i / n)).toFloat(); a[2 * i] = mic[i0 + i] * wv; a[2 * i + 1] = 0f
                val j = i0 + i - d0; b[2 * i] = (if (j in ref.indices) ref[j] else 0) * wv; b[2 * i + 1] = 0f }
            f.forward(a); f.forward(b)
            for (k in 0 until n / 2) { sxx[k] += (a[2 * k] * a[2 * k] + a[2 * k + 1] * a[2 * k + 1]).toDouble(); syy[k] += (b[2 * k] * b[2 * k] + b[2 * k + 1] * b[2 * k + 1]).toDouble()
                sxr[k] += (a[2 * k] * b[2 * k] + a[2 * k + 1] * b[2 * k + 1]).toDouble(); sxi[k] += (a[2 * k + 1] * b[2 * k] - a[2 * k] * b[2 * k + 1]).toDouble() }
            i0 += n / 2
        }
        val bands = listOf(100 to 300, 300 to 600, 600 to 1200, 1200 to 2400, 2400 to 4000, 4000 to 8000)
        for ((lo, hi) in bands) { var c = 0.0; var m = 0.0; var cnt = 0
            for (k in lo * n / 16000 until hi * n / 16000) { c += (sxr[k] * sxr[k] + sxi[k] * sxi[k]) / (sxx[k] * syy[k]); m += sxx[k]; cnt++ }
            println("coherence %d-%d Hz: %.2f   mic level %.0f dB".format(lo, hi, c / cnt, db(m / cnt))) }
    }

    /* the delay by correlation of 4-sample sums over 3..8 s, -2.5..+2.5 s */
    private fun coarse(mic: ShortArray, ref: ShortArray): Int {
        val ds = 4
        val a = FloatArray(mic.size / ds) { j -> (0 until ds).sumOf { mic[j * ds + it].toInt() }.toFloat() }
        val b = FloatArray(ref.size / ds) { j -> (0 until ds).sumOf { ref[j * ds + it].toInt() }.toFloat() }
        val L = 2500 * 16 / ds; val from = 3 * 16000 / ds; val len = 5 * 16000 / ds
        var best = 0; var bv = -1e30
        for (lag in -L..L) { var s = 0.0; for (i in from until from + len) { val j = i - lag; if (j in b.indices) s += a[i].toDouble() * b[j] }; if (s > bv) { bv = s; best = lag } }
        return best * ds
    }

    /* with the delay tracked every 4000 samples (the capture jumps by about 60 samples now and then) */
    @Test fun tracked() {
        for ((name, pair) in listOf("noise" to ("cap-mic-noise.wav" to "cap-ref-noise.wav"), "music" to ("cap-mic-music.wav" to "cap-ref-music.wav"), "music2" to ("cap-mic.wav" to "cap-ref.wav"))) {
            val fm = File(dir, pair.first); val fr = File(dir, pair.second); if (!fm.exists() || !fr.exists()) continue
            val mic = wav(fm); val ref = wav(fr)
            val d0 = coarse(mic, ref)
            val seg = 4000; val nSeg = mic.size / seg
            // a new delay only when two estimates in a row agree (music fools a single one)
            val lagOf = IntArray(nSeg); var cur = d0; var cand = Int.MIN_VALUE
            for (s in 0 until nSeg) {
                var bl = cur; var bc = -1e30
                for (lag in cur - 100..cur + 100) { var acc = 0.0; for (i in s * seg until (s + 1) * seg) { val j = i - lag; if (j in ref.indices) acc += mic[i].toDouble() * ref[j] }; if (acc > bc) { bc = acc; bl = lag } }
                if (s == 0) cur = bl
                else if (kotlin.math.abs(bl - cur) > 3) { if (cand != Int.MIN_VALUE && kotlin.math.abs(bl - cand) <= 3) { cur = bl; cand = Int.MIN_VALUE } else cand = bl } else cand = Int.MIN_VALUE
                lagOf[s] = cur
            }
            println("$name lags: " + lagOf.joinToString(" "))
            for ((parts, sup, res) in listOf(Triple(8, false, 1f), Triple(8, true, 1f), Triple(16, false, 1f), Triple(16, true, 1f), Triple(16, true, 2f))) {
                val N = EchoCanceller.N; val aec = EchoCanceller(parts).also { it.suppress = sup; it.strength = res }
                val m = FloatArray(N); val r = FloatArray(N); val o = FloatArray(N); var pm = 0.0; var po = 0.0
                var t = 0
                while (t + N < mic.size) {
                    val lag = lagOf[minOf(t / seg, nSeg - 1)] - 64
                    var ok = true
                    for (i in 0 until N) { val j = t + i - lag; if (j !in ref.indices) { ok = false; break }; m[i] = mic[t + i].toFloat(); r[i] = ref[j].toFloat() }
                    if (ok) { aec.process(m, r, o); if (t > 3 * 16000) for (i in 0 until N) { pm += m[i].toDouble() * m[i]; po += o[i].toDouble() * o[i] } }
                    t += N
                }
                println("$name tracked, $parts parts, suppression $sup x$res: taken out %.1f dB".format(db(pm / po)))
            }
        }
    }

    @Test fun music() {
        val fm = File(dir, "cap-mic.wav"); val fr = File(dir, "cap-ref.wav")
        assumeTrue(fm.exists() && fr.exists())
        val mic = wav(fm); val ref = wav(fr)
        // the delay by plain correlation of the samples (low-passed by 4-sample sums), -300..+300 ms, over 6 s
        val ds = 4
        val a = FloatArray(mic.size / ds) { j -> (0 until ds).sumOf { mic[j * ds + it].toInt() }.toFloat() }
        val b = FloatArray(ref.size / ds) { j -> (0 until ds).sumOf { ref[j * ds + it].toInt() }.toFloat() }
        val L = 2500 * 16 / ds; var best = 0; var bv = 0.0; var second = 0.0
        val from = 3 * 16000 / ds; val len = 5 * 16000 / ds
        var ea = 0.0; var eb = 0.0
        for (i in from until from + len) { ea += a[i].toDouble() * a[i]; eb += b[i].toDouble() * b[i] }
        val corr = DoubleArray(2 * L + 1)
        for (lag in -L..L) { var s = 0.0; for (i in from until from + len) { val j = i - lag; if (j in b.indices) s += a[i].toDouble() * b[j] }; corr[lag + L] = s / sqrt(ea * eb) }
        for (k in corr.indices) if (abs(corr[k]) > abs(bv)) { bv = corr[k]; best = k - L }
        for (k in corr.indices) if (abs(k - L - best) > 20 && abs(corr[k]) > second) second = abs(corr[k])
        for (w0 in listOf(1, 4, 7, 9)) {                          // the delay in 2 s windows: does it drift?
            val f0 = w0 * 16000 / ds; val ln = 2 * 16000 / ds; var e1 = 0.0; var e2 = 0.0
            for (i in f0 until f0 + ln) { e1 += a[i].toDouble() * a[i]; e2 += b[i].toDouble() * b[i] }
            var bl = 0; var bc = 0.0
            for (lag in -L..L) { var s = 0.0; for (i in f0 until f0 + ln) { val j = i - lag; if (j in b.indices) s += a[i].toDouble() * b[j] }; val c = s / sqrt(e1 * e2); if (c > bc) { bc = c; bl = lag } }
            println("window $w0 s: best %.3f at %d ms".format(bc, bl * ds / 16))
        }
        val dEnv = Delay.estimate(mic, ref, 2500)
        println("correlation: best %.3f at %d ms (next %.3f); envelope delay: %s ms".format(bv, best * ds / 16, second, dEnv?.let { it / 16 }))
        val d = best * ds

        val speech = listOf(File(dir, "img.wav"), File(dir, "weather.wav")).firstOrNull { it.exists() }?.let { wav(it) } ?: ShortArray(0)
        val at = 7 * 16000
        for ((name, cfg) in listOf("8 parts mu .5" to Triple(8, 0.5f, true), "16 parts mu .5" to Triple(16, 0.5f, true),
                                     "8 parts mu .9" to Triple(8, 0.9f, true), "8 parts mu .5, no suppression" to Triple(8, 0.5f, false))) {
            val r = run(mic, ref, d, speech, at, cfg.first, cfg.second, cfg.third, name.startsWith("8 parts mu .5") && cfg.third)
            println("$name: music taken out %.1f dB; voice SNR %.1f -> %.1f dB (kept %.0f%%); cpu %.1f%%".format(r[0], r[1], r[2], r[3] * 100, r[4]))
        }
    }

    private fun run(mic: ShortArray, ref: ShortArray, d: Int, speech: ShortArray, at: Int, parts: Int, mu: Float, sup: Boolean, keep: Boolean): DoubleArray {
        fun rms(x: ShortArray, f: Int, n: Int): Double { var s = 0.0; for (i in f until minOf(x.size, f + n)) s += x[i].toDouble() * x[i]; return sqrt(s / maxOf(n, 1)) }
        val k = if (speech.isNotEmpty()) rms(mic, at, speech.size) / rms(speech, 0, speech.size) else 0.0
        val near = FloatArray(mic.size); for (i in speech.indices) if (at + i < mic.size) near[at + i] = (speech[i] * k).toFloat()
        val shift = d - 64
        val N = EchoCanceller.N
        val n = (mic.size - abs(shift) - N) / N * N
        val aec = EchoCanceller(parts).also { it.mu = mu; it.suppress = sup }
        val m = FloatArray(N); val r = FloatArray(N); val o = FloatArray(N)
        val outA = FloatArray(n); val micA = FloatArray(n); val nearA = FloatArray(n)
        var time = 0L; var bb = 0
        while (bb + N <= n) {
            for (i in 0 until N) { val t = bb + i; val mi = if (shift >= 0) t + shift else t; val ri = if (shift >= 0) t else t - shift
                m[i] = mic[mi] + near[mi]; r[i] = ref[ri].toFloat(); micA[t] = m[i]; nearA[t] = near[mi] }
            val t0 = System.nanoTime(); aec.process(m, r, o); time += System.nanoTime() - t0
            System.arraycopy(o, 0, outA, bb, N); bb += N
        }
        var pm = 0.0; var po = 0.0
        val ms = at - (if (shift >= 0) shift else 0)
        for (i in 3 * 16000 until minOf(ms, n)) { pm += micA[i].toDouble() * micA[i]; po += outA[i].toDouble() * outA[i] }
        var ss = 0.0; var so = 0.0; var nn = 0.0; var nin = 0.0
        val lat = if (sup) EchoCanceller.LATENCY else 0                 // (the suppression's output is this much later)
        val end = minOf(n - lat, ms + speech.size)
        for (i in ms until end) { ss += nearA[i].toDouble() * nearA[i]; so += outA[i + lat].toDouble() * nearA[i] }
        val alpha = if (ss > 0) so / ss else 0.0
        for (i in ms until end) { val res = outA[i + lat] - alpha * nearA[i]; nn += res * res; val ri = micA[i] - nearA[i]; nin += ri.toDouble() * ri }
        if (keep) { save("cap-out.wav", outA); save("cap-in.wav", micA) }
        return doubleArrayOf(db(pm / po), db(ss / nin), db(alpha * alpha * ss / nn), alpha, time / 1e9 / (n / 16000.0) * 100)
    }
}
