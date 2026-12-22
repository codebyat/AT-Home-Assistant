package dev.at.robot

import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import kotlin.math.abs

/* Her ears while music plays: what the Echo plays (playback capture) is taken out of the microphone by the echo
 * canceller, so "hey AT" is heard without touching the music's volume. Measured on the Echo (EchoTest, recordings of
 * a song): 18 dB of the music taken out, a voice at the music's loudness about 6 dB clearer.
 *
 * On this Echo the captured sound arrives about 0.65 s AFTER the microphone heard it, so the microphone is held back
 * by that much (plus a little), and the delay is tracked: the capture jumps by tens of samples now and then.
 *   start(): the capture runs (music started); the first 4 s find the delay, then it cleans
 *   process(): a chunk of raw microphone in, the same number of cleaned samples out (held back), or the chunk itself
 *              while it is not ready
 *   drain(): stop, and give back what was held back, unprocessed (nothing said is lost when she wakes) */
class MusicEars(private val projection: MediaProjection) {
    private val TAG = "AT"
    private val RATE = 16000
    private val RING = 1 shl 17                                               // 8.2 s, a power of two: index = n and MASK
    private val MASK = RING - 1
    private val ref = ShortArray(RING); @Volatile private var refN = 0L      // what the Echo played, by sample count
    private val mic = ShortArray(RING); private var micN = 0L                 // the raw microphone, by sample count
    private var rec: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var going = false
    private var lag = Int.MIN_VALUE                                           // mic[t] holds ref[t + lag + refOffset] (on this Echo lag is about +10100: the capture comes later)
    private var refOffset = 0L                                                // refN when micN was 0
    private var outN = 0L                                                     // the next microphone sample to clean
    private val aec = EchoCanceller(8)
    private val m = FloatArray(EchoCanceller.N); private val r = FloatArray(EchoCanceller.N); private val o = FloatArray(EchoCanceller.N)
    private val outQ = ShortArray(RING); private var outW = 0L; private var outR = 0L   // cleaned samples waiting to go out
    private var lastTrack = 0L; private var cand = Int.MIN_VALUE
    private var searching: Thread? = null; @Volatile private var found = Int.MIN_VALUE

    /* is there sound in the last 3 s of the reference (the music has really started)? */
    private fun refLoud(): Boolean {
        var s = 0.0; val from = refN - RATE * 3
        if (from < 0) return false
        var i = from; while (i < refN) { val v = ref[i.toInt() and MASK].toDouble(); s += v * v; i += 8 }
        return s / (RATE * 3 / 8) > 300.0 * 300.0
    }
    val ready get() = lag != Int.MIN_VALUE

    fun start(): Boolean {
        val r0 = Capture.recorder(projection) ?: return false
        rec = r0; going = true
        refOffset = -1
        r0.startRecording()
        thread = Thread({
            val b = ShortArray(160)
            while (going) {
                val k = r0.read(b, 0, b.size); if (k <= 0) continue
                for (i in 0 until k) ref[((refN + i).toInt() and MASK)] = b[i]
                refN += k
            }
        }, "at-music-ears").apply { priority = Thread.MAX_PRIORITY - 1; start() }
        Log.i(TAG, "music ears: capture on")
        return true
    }

    /* raw microphone in (n samples); out: n samples to hear (cleaned and held back, or the raw ones until ready) */
    fun process(buf: ShortArray, n: Int, out: ShortArray) {
        if (refOffset < 0) refOffset = refN                                    // the two counts start together
        for (i in 0 until n) mic[((micN + i).toInt() and MASK)] = buf[i]
        micN += n
        if (!ready) {
            // the first 4 s with sound in the reference: the delay, worked out on its own thread
            if (searching == null && micN >= RATE * 4 && refOffset >= 0 && refLoud()) {
                val upTo = micN
                searching = Thread({ val l = coarse(upTo); found = l }, "at-music-delay").apply { priority = Thread.MIN_PRIORITY; start() }
            }
            val f = found
            if (f != Int.MIN_VALUE) { lag = f; outN = micN; Log.i(TAG, "music ears: delay ${lag * 1000 / RATE} ms") }
            System.arraycopy(buf, 0, out, 0, n); return
        }
        if (micN - lastTrack >= 8000) { lastTrack = micN; track() }
        // clean every whole block whose reference has arrived
        val N = EchoCanceller.N
        while (true) {
            val refAt = outN + lag + refOffset + 64                           // (64: the filter sees the sound a little before its echo)
            if (refAt + N > refN || outN + N > micN) break
            if (refAt < refN - RING + N || outN < micN - RING + N) { outN = micN - RATE; continue }   // (fell behind: skip)
            for (i in 0 until N) { m[i] = mic[((outN + i).toInt() and MASK)].toFloat(); r[i] = if (refAt + i >= 0) ref[((refAt + i).toInt() and MASK)].toFloat() else 0f }
            aec.process(m, r, o)
            for (i in 0 until N) outQ[((outW + i).toInt() and MASK)] = o[i].toInt().coerceIn(-32768, 32767).toShort()
            outW += N; outN += N
        }
        // out: n cleaned samples if there are, else what there is padded with the oldest raw (only at the start)
        val have = (outW - outR).toInt()
        if (have >= n) { for (i in 0 until n) out[i] = outQ[((outR + i).toInt() and MASK)]; outR += n }
        else { for (i in 0 until n) out[i] = if (i < have) outQ[((outR + i).toInt() and MASK)] else 0; outR += have }
    }

    /* stop; what was held back (raw: the cleaner had not got to it), for her ears to hear at once */
    fun drain(): ShortArray {
        going = false
        try { thread?.join(300) } catch (e: Exception) {}
        try { rec?.stop(); rec?.release() } catch (e: Exception) {}
        rec = null
        val pending = (outW - outR).toInt().coerceAtLeast(0)
        val raw = if (ready) (micN - outN).toInt().coerceIn(0, RATE * 2) else 0
        val a = ShortArray(pending + raw)
        for (i in 0 until pending) a[i] = outQ[((outR + i).toInt() and MASK)]
        for (i in 0 until raw) a[pending + i] = mic[((outN + i).toInt() and MASK)]
        Log.i(TAG, "music ears: off (${a.size} samples given back)")
        return a
    }

    /* the delay: the capture -0.5 s .. +2 s after the microphone (on this Echo about +0.63 s). 1.5 s of microphone,
     * ending 2 s before upTo (so every delay tried has its reference), against the reference: at 1 kHz (16-sample
     * sums), then 4 samples, then 1; normalised correlation. (Its own thread.) */
    private fun coarse(upTo: Long): Int {
        fun sum(buf: ShortArray, at: Long, k: Int): Float { var s = 0; for (q in 0 until k) s += buf[((at + q).toInt() and MASK)]; return s.toFloat() }
        val m0 = upTo - RATE * 7 / 2
        fun search(ds: Int, from: Int, to: Int, step: Int): Int {
            val len = RATE * 3 / 2 / ds
            val a = FloatArray(len) { sum(mic, m0 + it.toLong() * ds, ds) }
            var ea = 0.0; for (v in a) ea += v.toDouble() * v
            var best = from; var bv = -2.0
            var l = from
            while (l <= to) {
                var acc = 0.0; var eb = 0.0
                for (j in 0 until len) {
                    val rp = m0 + j.toLong() * ds + l + refOffset
                    if (rp < refN - RING || rp + ds > refN) continue
                    val s = sum(ref, rp, ds); acc += a[j] * s; eb += s.toDouble() * s
                }
                val c = if (eb > 0) acc / Math.sqrt(ea * eb) else -2.0
                if (c > bv) { bv = c; best = l }
                l += step
            }
            if (ds == 16) Log.d(TAG, "music ears: delay search %.2f at %d".format(bv, best))
            return best
        }
        val c1 = search(16, -RATE / 2, 2 * RATE, 16)
        val c2 = search(4, c1 - 32, c1 + 32, 4)
        return search(1, c2 - 6, c2 + 6, 1)
    }
    private fun fine(around: Int, span: Int): Int {
        val from = micN - RATE * 2                                            // (2 s back: its capture has arrived)
        var bl = around; var bc = -1e30
        for (l in around - span..around + span) {
            var acc = 0.0
            for (i in 0 until 2400) {
                val rp = from + i + l + refOffset
                if (rp < refN - RING || rp >= refN) continue
                acc += mic[((from + i).toInt() and MASK)].toDouble() * ref[rp.toInt() and MASK]
            }
            if (acc > bc) { bc = acc; bl = l }
        }
        return bl
    }

    /* every quarter second: the delay again near the current one; changed only when two in a row agree */
    private fun track() {
        val l = fine(lag, 80)
        if (abs(l - lag) <= 3) { cand = Int.MIN_VALUE; return }
        if (cand != Int.MIN_VALUE && abs(l - cand) <= 3) { Log.d(TAG, "music ears: delay ${lag} -> $l"); lag = l; cand = Int.MIN_VALUE } else cand = l
    }
}
