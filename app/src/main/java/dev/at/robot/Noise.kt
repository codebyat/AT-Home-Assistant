package dev.at.robot

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/* Sleep sounds, made on the Echo (nothing to download): rain, waves, a fan, white noise. They play for so many
 * minutes and fade out over the last thirty seconds. */
object Noise {
    private const val RATE = 22050
    @Volatile private var thread: Thread? = null
    @Volatile private var stopAt = 0L
    @Volatile var kind: String? = null; private set

    fun play(kind: String, minutes: Int) {
        stop()
        this.kind = kind
        stopAt = SystemClock.uptimeMillis() + minutes.coerceIn(1, 600) * 60_000L
        val t = Thread({ run(kind) }, "at-noise"); thread = t; t.start()
        Log.i("AT", "noise: $kind for $minutes min")
    }

    fun stop() { val t = thread; thread = null; kind = null; t?.join(500) }
    val playing get() = thread != null

    private fun run(kind: String) {
        val me = Thread.currentThread()
        val n = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(n).build()
        track.play()
        val buf = ShortArray(1024)
        val rnd = Random(SystemClock.uptimeMillis())
        var brown = 0f; val pink = FloatArray(3); var lp = 0f; var t = 0L; var drop = 0f
        var fade = 0f
        try {
            while (thread === me) {
                val left = stopAt - SystemClock.uptimeMillis()
                if (left <= 0) break
                for (i in buf.indices) {
                    val w = rnd.nextFloat() * 2 - 1
                    brown = (brown + w * 0.02f) * 0.998f
                    pink[0] = 0.997f * pink[0] + w * 0.029f; pink[1] = 0.985f * pink[1] + w * 0.032f; pink[2] = 0.95f * pink[2] + w * 0.048f
                    val pk = (pink[0] + pink[1] + pink[2] + w * 0.02f)
                    val s = when (kind) {
                        "rain" -> {                                    // a hiss and little drops
                            if (rnd.nextFloat() < 0.0009f) drop = 0.6f + rnd.nextFloat() * 0.4f
                            drop *= 0.992f
                            lp += (w - lp) * 0.35f
                            pk * 0.9f + lp * drop * 0.35f
                        }
                        "waves" -> {                                   // brown noise swelling every 8 s or so
                            val swell = 0.35f + 0.65f * ((sin(2 * PI * t / (RATE * 8.5)) + 1) / 2).toFloat()
                            brown * 3.2f * swell + pk * 0.15f * swell
                        }
                        "fan" -> { lp += (w - lp) * 0.08f; lp * 1.6f + brown * 1.5f + 0.02f * sin(2 * PI * 120 * t / RATE).toFloat() }
                        else -> w * 0.35f                              // white
                    }
                    fade = minOf(1f, fade + 1f / RATE)                    // a second in
                    val out = s * fade * (if (left < 30_000) left / 30_000f else 1f)
                    buf[i] = (out.coerceIn(-1f, 1f) * 9000).toInt().toShort()
                    t++
                }
                track.write(buf, 0, buf.size)
            }
        } catch (e: Exception) { Log.w("AT", "noise: ${e.message}") }
        track.stop(); track.release()
        if (thread === me) { thread = null; this.kind = null }
    }
}
