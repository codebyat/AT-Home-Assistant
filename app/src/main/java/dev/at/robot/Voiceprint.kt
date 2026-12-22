package dev.at.robot

import android.content.Context
import android.util.Log
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/* "Hey AT" in the user's own voice: the takes from training (files/voice/wake_N.wav, 16 kHz mono) as MFCC templates,
 * and how close a sound must come to them to wake her (the threshold, from training too).
 *
 * A sound is scored by dynamic time warping (DTW: it lines up two takes said faster or slower) against every template,
 * with an open end, so "hey AT, what's the time" said in one breath matches the start; the score is the mean of the
 * two closest templates. Lower is closer. Training sets the threshold between how close her takes are to each other
 * (each against the rest) and how close normal talking and the room come. */
class Voiceprint(private val c: Context) {
    private var templates: List<Array<FloatArray>> = emptyList()
    var threshold = 0f; private set
    val ready get() = templates.size >= 3 && threshold > 0f

    class Match(val score: Float, val endSample: Int)

    fun load() {
        val dir = dir(c)
        templates = (dir.listFiles { f -> f.name.startsWith("wake_") && f.name.endsWith(".wav") } ?: emptyArray())
            .sortedBy { it.name }.mapNotNull { f -> readWav(f)?.let { Mfcc.features(it) } }.filter { it.size >= 15 }
        threshold = c.getSharedPreferences("voiceprint", 0).getFloat("threshold", 0f) * Settings.sensitivity(c)
        Log.i(TAG, "voiceprint: ${templates.size} templates, threshold $threshold")
    }

    /* pcm[from until to]: does it begin with "hey AT"? null if not (or no training yet) */
    fun match(pcm: ShortArray, from: Int, to: Int): Match? {
        if (!ready) return null
        val f = Mfcc.features(pcm, from, to)
        if (f.size < 15) return null
        val m = score(f, templates)
        return if (m.first <= threshold) Match(m.first, from + m.second * Mfcc.HOP + Mfcc.FRAME) else null
    }

    companion object {
        private const val TAG = "AT"
        fun dir(c: Context) = File(c.getExternalFilesDir(null), "voice").apply { mkdirs() }

        /* (the mean of the two closest templates' open-end DTW, the frame in f where the closest one ended) */
        fun score(f: Array<FloatArray>, tpl: List<Array<FloatArray>>): Pair<Float, Int> {
            val all = tpl.map { openEnd(it, f) }.sortedBy { it.first }
            if (all.isEmpty()) return Float.MAX_VALUE to 0
            val s = if (all.size >= 2) (all[0].first + all[1].first) / 2 else all[0].first
            return s to all[0].second
        }

        /* the template t found inside s (subsequence DTW: it may start and end anywhere in s, after at least 60 % of
         * t's length): the best path's cost over its length, and where in s it ended */
        fun openEnd(t: Array<FloatArray>, s: Array<FloatArray>): Pair<Float, Int> {
            val n = t.size; val m = s.size
            if (n == 0 || m == 0) return Float.MAX_VALUE to 0
            val inf = Float.MAX_VALUE / 4
            var prev = FloatArray(m) { inf }; var cur = FloatArray(m)
            var prevL = IntArray(m); var curL = IntArray(m)
            for (i in 0 until n) {
                for (j in 0 until m) {
                    val d = Mfcc.dist(t[i], s[j])
                    if (i == 0) { cur[j] = d; curL[j] = 1; continue }     // it may start anywhere in s
                    var best = inf; var bl = 0
                    if (i > 0 && prev[j] < best) { best = prev[j]; bl = prevL[j] }
                    if (j > 0 && cur[j - 1] < best) { best = cur[j - 1]; bl = curL[j - 1] }
                    if (i > 0 && j > 0 && prev[j - 1] <= best) { best = prev[j - 1]; bl = prevL[j - 1] }
                    cur[j] = best + d; curL[j] = bl + 1
                }
                val t1 = prev; prev = cur; cur = t1
                val t2 = prevL; prevL = curL; curL = t2
            }
            var bestS = Float.MAX_VALUE; var bestJ = m - 1
            for (j in (n * 0.6).toInt().coerceAtMost(m - 1) until m) {
                val v = prev[j] / prevL[j]
                if (v < bestS) { bestS = v; bestJ = j }
            }
            return bestS to bestJ
        }

        fun readWav(f: File): ShortArray? = try {
            val b = f.readBytes()
            if (b.size <= 44) null else ShortArray((b.size - 44) / 2) { i -> ((b[44 + 2 * i].toInt() and 255) or (b[45 + 2 * i].toInt() shl 8)).toShort() }
        } catch (e: Exception) { null }

        /* the stretch of a take that has speech in it, with 0.12 s either side: (from, to) */
        fun trim(pcm: ShortArray, floor: Float): Pair<Int, Int> {
            val chunk = 320
            var first = -1; var last = -1
            var i = 0
            while (i + chunk <= pcm.size) {
                var s = 0.0
                for (k in i until i + chunk) s += pcm[k].toDouble() * pcm[k]
                if (sqrt(s / chunk) > maxOf(floor * 3f, 200f)) { if (first < 0) first = i; last = i + chunk }
                i += chunk
            }
            if (first < 0) return 0 to 0
            return max(0, first - 1920) to min(pcm.size, last + 1920)
        }

        /* After training: the threshold. pos: the takes; neg: normal talking and the room (any length).
         * Returns (threshold, how well they part: > 1 good) and saves it. */
        fun calibrate(c: Context, pos: List<ShortArray>, neg: ShortArray): Pair<Float, Float> {
            val feats = pos.map { Mfcc.features(it) }.filter { it.size >= 15 }
            val p = feats.indices.map { i -> score(feats[i], feats.filterIndexed { k, _ -> k != i }).first }.sorted()
            // the room and normal talking: 1.2 s windows every 0.3 s
            val nScores = mutableListOf<Float>()
            var at = 0
            while (at + 19200 <= neg.size) {
                val f = Mfcc.features(neg, at, at + 19200)
                if (f.size >= 15) nScores += score(f, feats).first
                at += 4800
            }
            nScores.sort()
            val pHigh = p[(p.size * 0.8).toInt().coerceAtMost(p.size - 1)]
            val nLow = if (nScores.isEmpty()) pHigh * 1.6f else nScores[(nScores.size * 0.02).toInt()]
            // where the takes and normal talking overlap, under the talking: fewer false wakes, and the general model
            // still wakes her for the takes it misses
            val th = if (nLow > pHigh) (pHigh + nLow) / 2 else nLow * 0.95f
            val sep = nLow / pHigh
            c.getSharedPreferences("voiceprint", 0).edit().putFloat("threshold", th).putFloat("separation", sep).apply()
            Log.i(TAG, "voiceprint: takes ${p.joinToString { "%.2f".format(it) }}; room/talk lowest ${"%.2f".format(nLow)}; threshold ${"%.2f".format(th)}")
            return th to sep
        }
    }
}
