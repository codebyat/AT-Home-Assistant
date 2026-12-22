package dev.at.robot

import kotlin.math.abs

/* Her voice a little higher without speeding it up (the "Buddy" voice: a squishy cartoon character, still natural):
 * a two-head granular pitch shifter. Two read heads move through a short delay line faster than it is written
 * (ratio > 1: higher), half a window apart, each faded with a triangle, so their sum is smooth. Window 40 ms at
 * 24 kHz; cheap enough for the Echo in real time. */
class PitchShifter(var ratio: Float, private val win: Int = 960) {
    private val n = 4096
    private val buf = FloatArray(n)
    private var w = 0
    private var d = win.toFloat()                 // the first head's delay behind the writer, win .. 0

    fun reset() { java.util.Arrays.fill(buf, 0f); w = 0; d = win.toFloat() }

    fun process(x: ShortArray, from: Int, len: Int, out: ShortArray) {
        if (abs(ratio - 1f) < 0.005f) { System.arraycopy(x, from, out, 0, len); return }
        val step = ratio - 1f
        for (i in 0 until len) {
            buf[w] = x[from + i].toFloat()
            var y = 0f
            for (h in 0..1) {
                var dh = d + h * win / 2f
                if (dh >= win) dh -= win
                val g = 1f - abs(2f * dh / win - 1f)               // triangle: 0 at the ends, 1 in the middle
                val pos = w - dh - 1
                val p0 = kotlin.math.floor(pos).toInt(); val fr = pos - p0
                val a = buf[(p0 + n) and (n - 1)]; val b = buf[(p0 + 1 + n) and (n - 1)]
                y += g * (a + (b - a) * fr)
            }
            out[i] = y.toInt().coerceIn(-32768, 32767).toShort()
            d -= step; if (d < 0f) d += win; if (d >= win) d -= win
            w = (w + 1) and (n - 1)
        }
    }
}
