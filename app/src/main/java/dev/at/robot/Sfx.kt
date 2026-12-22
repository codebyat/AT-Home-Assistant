package dev.at.robot

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/* Her little sound effects, made on the Echo (no files): boing, pop, thump, splash, cheer, poof, door, whoosh, snore.
 * Always soft: 25% of the media volume (15% at night), and silent while music plays or she listens or talks
 * (Settings > Sound > Sound effects turns them off). Each is made once, then played from memory. */
object Sfx {
    private const val RATE = 22050
    private val cache = HashMap<String, ShortArray>()
    private val lastPlayedAt = HashMap<String, Long>()
    var enabled = true

    fun play(name: String, force: Boolean = false) {
        if (!enabled && !force) return
        val s = Bus.state
        if (!force && (s == VoiceState.LISTENING || s == VoiceState.SPEAKING || s == VoiceState.THINKING || Beat.playing)) return
        val now = android.os.SystemClock.uptimeMillis()
        synchronized(lastPlayedAt) {
            val prev = lastPlayedAt[name] ?: 0L
            if (now - prev < 180L) return
            lastPlayedAt[name] = now
        }
        val pcm = synchronized(cache) { cache.getOrPut(name) { make(name) } }
        if (pcm.isEmpty()) return
        Thread({
            try {
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
                t.write(pcm, 0, pcm.size)
                val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                t.setVolume(if (force) 0.28f else if (h >= 22 || h < 7) 0.15f else 0.25f)
                t.play()
                Thread.sleep(pcm.size * 1000L / RATE + 100)
                t.release()
            } catch (e: Exception) { Log.w("AT", "sfx: ${e.message}") }
        }, "at-sfx").start()
    }

    private fun make(name: String): ShortArray {
        val rnd = Random(name.hashCode())
        fun buf(sec: Float) = FloatArray((RATE * sec).toInt())
        fun env(i: Int, n: Int, a: Float = 0.01f, d: Float = 4f) = (minOf(1f, i / (RATE * a))) * exp(-d * i.toFloat() / n)
        val out: FloatArray = when (name) {
            "boing" -> buf(0.45f).also { b -> var ph = 0f; for (i in b.indices) { val t = i.toFloat() / RATE
                val f = 220f + 260f * exp(-t * 7f) + 40f * sin(2 * PI.toFloat() * 14f * t); ph += 2 * PI.toFloat() * f / RATE; b[i] = sin(ph) * env(i, b.size, d = 3.5f) } }
            "pop" -> buf(0.12f).also { b -> var ph = 0f; for (i in b.indices) { val f = 900f * exp(-i / (RATE * 0.02f)) + 300f; ph += 2 * PI.toFloat() * f / RATE; b[i] = sin(ph) * env(i, b.size, 0.002f, 9f) } }
            "thump" -> buf(0.25f).also { b -> var ph = 0f; for (i in b.indices) { val f = 90f + 60f * exp(-i / (RATE * 0.03f)); ph += 2 * PI.toFloat() * f / RATE; b[i] = sin(ph) * env(i, b.size, 0.003f, 8f) } }
            "splash" -> buf(0.6f).also { b -> var lp = 0f; for (i in b.indices) { lp += ((rnd.nextFloat() * 2 - 1) - lp) * 0.25f; b[i] = lp * 1.6f * env(i, b.size, 0.005f, 5f) } }
            "cheer" -> buf(0.9f).also { b -> val notes = floatArrayOf(523f, 659f, 784f, 1047f); for (i in b.indices) { val t = i.toFloat() / RATE; val k = minOf(3, (t / 0.12f).toInt())
                var v = 0f; for (j in 0..k) v += sin(2 * PI.toFloat() * notes[j] * t) * 0.3f; b[i] = v * env(i, b.size, 0.005f, 2.5f) } }
            "poof" -> buf(0.5f).also { b -> var lp = 0f; for (i in b.indices) { val t = i.toFloat() / RATE; lp += ((rnd.nextFloat() * 2 - 1) - lp) * 0.08f
                b[i] = (lp * 2.2f + 0.25f * sin(2 * PI.toFloat() * (1500f + 1500f * t) * t)) * env(i, b.size, 0.01f, 5f) } }
            "door" -> buf(0.5f).also { b -> var ph = 0f; for (i in b.indices) { val t = i.toFloat() / RATE; val f = 160f + 120f * sin(t * 9f); ph += 2 * PI.toFloat() * f / RATE
                b[i] = ((ph % (2 * PI.toFloat())) / PI.toFloat() - 1f) * 0.35f * env(i, b.size, 0.03f, 3f) } }
            "whoosh" -> buf(0.6f).also { b -> var lp = 0f; for (i in b.indices) { val t = i.toFloat() / b.size; lp += ((rnd.nextFloat() * 2 - 1) - lp) * (0.05f + 0.25f * t); b[i] = lp * 2f * sin(PI.toFloat() * t) } }
            "snore" -> buf(1.2f).also { b -> var lp = 0f; for (i in b.indices) { val t = i.toFloat() / b.size; lp += ((rnd.nextFloat() * 2 - 1) - lp) * 0.03f
                b[i] = lp * 2.5f * sin(PI.toFloat() * t) * (0.6f + 0.4f * sin(2 * PI.toFloat() * 35f * t * 1.2f)) } }
            "listen" -> buf(0.24f).also { b ->
                val split = (RATE * 0.075f).toInt()
                for (i in b.indices) {
                    val t = i.toFloat() / RATE
                    var v = sin(2 * PI.toFloat() * 659.25f * t) * (0.55f * minOf(1f, i / (RATE * 0.008f)) * exp(-10f * t))
                    if (i >= split) {
                        val t2 = (i - split).toFloat() / RATE
                        v += (sin(2 * PI.toFloat() * 987.77f * t2) + 0.18f * sin(2 * PI.toFloat() * 1975.5f * t2)) *
                            (0.62f * minOf(1f, (i - split) / (RATE * 0.008f)) * exp(-12f * t2))
                    }
                    b[i] = v * 0.7f
                }
            }
            else -> FloatArray(0)
        }
        return ShortArray(out.size) { (out[it] * 16000).toInt().coerceIn(-32768, 32767).toShort() }
    }
}
