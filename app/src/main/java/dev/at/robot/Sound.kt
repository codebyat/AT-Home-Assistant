package dev.at.robot

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.util.Log

/* The equaliser, bass boost and loudness boost on everything the Echo plays (Android's global output, session 0),
 * kept in AT's settings and put back when she starts. Levels: millibels for the equaliser's bands, 0..1000 for bass,
 * millibels of gain for loudness. */
object Sound {
    private const val TAG = "AT"
    private const val FILE = "sound"
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var loud: LoudnessEnhancer? = null

    fun start(c: Context) {
        if (eq != null) return
        try { eq = Equalizer(1000, 0) } catch (e: Exception) { Log.w(TAG, "sound: equaliser ${e.message}") }
        try { bass = BassBoost(1000, 0) } catch (e: Exception) { Log.w(TAG, "sound: bass ${e.message}") }
        try { loud = LoudnessEnhancer(0) } catch (e: Exception) { Log.w(TAG, "sound: loudness ${e.message}") }
        apply(c)
    }

    fun available() = eq != null
    fun bands(): Int = eq?.numberOfBands?.toInt() ?: 0
    fun range(): Pair<Int, Int> = eq?.bandLevelRange?.let { it[0].toInt() to it[1].toInt() } ?: (-1500 to 1500)
    fun centreHz(b: Int): Int = (eq?.getCenterFreq(b.toShort()) ?: 0) / 1000
    fun presets(): List<String> = eq?.let { e -> (0 until e.numberOfPresets).map { e.getPresetName(it.toShort()) } } ?: emptyList()

    private fun p(c: Context) = c.getSharedPreferences(FILE, 0)
    fun enabled(c: Context) = p(c).getBoolean("on", true)
    fun band(c: Context, b: Int) = p(c).getInt("band$b", 0)
    fun bassLevel(c: Context) = p(c).getInt("bass", 0)
    fun loudness(c: Context) = p(c).getInt("loud", 0)

    fun setEnabled(c: Context, on: Boolean) { p(c).edit().putBoolean("on", on).apply(); apply(c) }
    fun setBand(c: Context, b: Int, mB: Int) { p(c).edit().putInt("band$b", mB).apply(); try { eq?.setBandLevel(b.toShort(), mB.toShort()) } catch (e: Exception) {} }
    fun setBass(c: Context, v: Int) { p(c).edit().putInt("bass", v).apply(); apply(c) }
    fun setLoudness(c: Context, mB: Int) { p(c).edit().putInt("loud", mB).apply(); apply(c) }

    /* a preset: its band levels become the user's */
    fun usePreset(c: Context, i: Int) {
        val e = eq ?: return
        try {
            e.usePreset(i.toShort())
            val ed = p(c).edit()
            for (b in 0 until e.numberOfBands) ed.putInt("band$b", e.getBandLevel(b.toShort()).toInt())
            ed.apply()
        } catch (x: Exception) { Log.w(TAG, "sound: preset ${x.message}") }
    }

    fun reset(c: Context) { p(c).edit().clear().apply(); apply(c) }

    /* Temporary compressor-limited loudness boost during VoIP calls (zero PCM clipping); pass 0 to restore normal mix. */
    fun setCallBoost(c: Context, mB: Int) {
        try {
            if (mB > 0) {
                loud?.let { it.setTargetGain(mB); it.enabled = true }
            } else {
                apply(c)
            }
        } catch (e: Exception) { Log.w(TAG, "sound: callBoost ${e.message}") }
    }

    private fun apply(c: Context) {
        val on = enabled(c)
        try {
            eq?.let { e -> for (b in 0 until e.numberOfBands) e.setBandLevel(b.toShort(), band(c, b).toShort()); e.enabled = on }
            bass?.let { it.setStrength(bassLevel(c).toShort()); it.enabled = on && bassLevel(c) > 0 }
            loud?.let { it.setTargetGain(loudness(c)); it.enabled = on && loudness(c) > 0 }
        } catch (e: Exception) { Log.w(TAG, "sound: ${e.message}") }
    }
}
