package dev.at.robot

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/* What music is playing on the Echo sounds like, for her face to move with it: Android's Visualizer on everything
 * the Echo plays (session 0; needs the microphone permission, which AT has). Every second: is music playing
 * (AudioManager.isMusicActive) and she is not talking? Then the Visualizer runs, else it rests.
 *   bands: BANDS levels 0..1, low to high (log spaced, 40 Hz to 12 kHz), each to its own recent loudest;
 *   beat:  1 at a kick or snare (the low end jumps over its recent average), falling back to 0 in about 0.25 s. */
object Beat {
    const val BANDS = 16
    private const val TAG = "AT"
    private val main = Handler(Looper.getMainLooper())
    private var vis: Visualizer? = null
    private var audio: AudioManager? = null

    @Volatile var playing = false; private set
    val bands = FloatArray(BANDS)
    @Volatile var beat = 0f; private set
    @Volatile var beatAt = 0L; private set

    private val peak = FloatArray(BANDS) { 1f }
    private var lowAvg = 0f
    private var started = false

    fun start(c: Context) {
        if (started) return
        started = true
        audio = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        main.post(watch)
    }

    fun stop() { started = false; main.removeCallbacks(watch); off() }

    private val watch = object : Runnable {
        override fun run() {
            val busy = Bus.state == VoiceState.LISTENING || Bus.state == VoiceState.THINKING || Bus.state == VoiceState.SPEAKING
            val music = audio?.isMusicActive == true && !busy
            if (music && vis == null) on()
            if (!music && vis != null) off()
            playing = music && vis != null
            if (started) main.postDelayed(this, 1000)
        }
    }

    private fun on() {
        try {
            val v = Visualizer(0)
            v.captureSize = Visualizer.getCaptureSizeRange()[1].coerceAtMost(1024)
            val rate = Visualizer.getMaxCaptureRate()          // milliHz: 20 a second on most phones
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(v: Visualizer, w: ByteArray, r: Int) {}
                override fun onFftDataCapture(v: Visualizer, fft: ByteArray, r: Int) = fft(fft, r)
            }, rate, false, true)
            v.enabled = true
            vis = v
            Log.i(TAG, "beat: listening to the music (${v.captureSize} points, ${rate / 1000} a second)")
        } catch (e: Exception) { Log.w(TAG, "beat: no visualizer: ${e.message}"); vis = null }
    }

    private fun off() {
        vis?.let { try { it.enabled = false; it.release() } catch (e: Exception) {} }
        vis = null; playing = false
        bands.fill(0f); beat = 0f
    }

    /* fft: [dc, nyquist, re1, im1, re2, im2, ...] for 0 .. rate/2 (rate in milliHz) */
    private fun fft(f: ByteArray, rateMilliHz: Int) {
        val n = f.size / 2
        val nyq = rateMilliHz / 2000f
        val now = SystemClock.uptimeMillis()
        var low = 0f
        for (b in 0 until BANDS) {
            val lo = 40f * (12000f / 40f).pow(b / BANDS.toFloat())
            val hi = 40f * (12000f / 40f).pow((b + 1) / BANDS.toFloat())
            val k0 = (lo / nyq * n).toInt().coerceIn(1, n - 1)
            val k1 = (hi / nyq * n).toInt().coerceIn(k0 + 1, n)
            var e = 0f
            for (k in k0 until k1) e = max(e, hypot(f[2 * k].toFloat(), f[2 * k + 1].toFloat()))
            val db = ln(1f + e)                                    // 0 .. about 5
            if (b < 3) low += db
            peak[b] = max(peak[b] * 0.995f, max(db, 0.8f))           // each band to its own recent loudest
            val v = (db / peak[b]).coerceIn(0f, 1f)
            bands[b] = if (v > bands[b]) v else bands[b] * 0.75f + v * 0.25f   // up at once, down softly
        }
        // a beat: the low end well over its average, and not twice within 250 ms
        if (low > lowAvg * 1.35f && low > 2f && now - beatAt > 250) { beat = 1f; beatAt = now }
        else beat *= 0.7f
        lowAvg = lowAvg * 0.92f + low * 0.08f
    }
}
