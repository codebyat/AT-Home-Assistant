package dev.at.robot

import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.log10
import kotlin.math.sqrt

/* Measuring echo cancellation on the Echo (step 1 of the music fix), with music playing:
 *   adb shell am start -n dev.at.robot/.MainActivity --ez aec_test true
 * Her ears pause; then 8 s each of
 *   A: the microphone as her ears hear it now (unprocessed, no effects),
 *   B: VOICE_COMMUNICATION in IN_COMMUNICATION mode, with Android's echo canceller and noise suppressor on,
 *   C: VOICE_COMMUNICATION with the effects but the normal audio mode,
 * saved to files/aec-A.wav, -B, -C, and the loudness of each in the log ("aec:"). Then her ears again. */
object AecTest {
    private const val TAG = "AT"
    private const val RATE = 16000

    fun run(c: Context) {
        val vs = VoiceService.instance
        Thread({
            vs?.micPaused = true
            Thread.sleep(800)
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            try {
                Log.i(TAG, "aec: available echo canceller ${AcousticEchoCanceler.isAvailable()}, noise suppressor ${NoiseSuppressor.isAvailable()}, gain control ${AutomaticGainControl.isAvailable()}")
                val a = record(c, "A", MediaRecorder.AudioSource.UNPROCESSED, false)
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                val b = try { record(c, "B", MediaRecorder.AudioSource.VOICE_COMMUNICATION, true) } finally { am.mode = AudioManager.MODE_NORMAL }
                val cc = record(c, "C", MediaRecorder.AudioSource.VOICE_COMMUNICATION, true)
                Log.i(TAG, "aec: A %.1f dBFS, B %.1f dBFS, C %.1f dBFS (music only: lower is better; B and C against A)".format(a, b, cc))
            } catch (e: Exception) { Log.w(TAG, "aec: ${e.message}") }
            finally { am.mode = AudioManager.MODE_NORMAL; vs?.micPaused = false }
        }, "at-aec-test").start()
    }

    /* the microphone and what the Echo plays, both at once for 12 s (files/cap-mic.wav, cap-ref.wav): for working
     * out the echo canceller on the PC.  adb ... --ez cap_test true   (with music playing) */
    fun capture(c: Context) {
        Capture.obtain(c) { p ->
            if (p == null) { Log.w(TAG, "aec: no projection"); return@obtain }
            val vs = VoiceService.instance
            Thread({
                vs?.micPaused = true
                Thread.sleep(800)
                val ref = Capture.recorder(p) ?: run { vs?.micPaused = false; return@Thread }
                val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val mic = AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400))
                val om = ByteArrayOutputStream(); val or = ByteArrayOutputStream()
                val bm = ShortArray(160); val br = ShortArray(160)
                var rs = 0.0; var rn = 0L
                // the reference on its own thread (both read in 10 ms pieces)
                val going = java.util.concurrent.atomic.AtomicBoolean(true)
                val rt = Thread {
                    while (going.get()) { val k = ref.read(br, 0, 160); if (k > 0) synchronized(or) { for (i in 0 until k) { or.write(br[i].toInt() and 255); or.write(br[i].toInt() shr 8 and 255); rs += br[i].toDouble() * br[i]; rn++ } } }
                }
                ref.startRecording(); mic.startRecording(); rt.start()
                val until = System.currentTimeMillis() + 12_000
                while (System.currentTimeMillis() < until) { val k = mic.read(bm, 0, 160); if (k > 0) for (i in 0 until k) { om.write(bm[i].toInt() and 255); om.write(bm[i].toInt() shr 8 and 255) } }
                going.set(false); rt.join(500)
                mic.stop(); mic.release(); ref.stop(); ref.release()
                File(c.getExternalFilesDir(null), "cap-mic.wav").writeBytes(Brain.wav(om.toByteArray()))
                File(c.getExternalFilesDir(null), "cap-ref.wav").writeBytes(Brain.wav(synchronized(or) { or.toByteArray() }))
                val lvl = if (rn > 0) 20 * log10(maxOf(sqrt(rs / rn), 1.0) / 32768.0) else -99.0
                Log.i(TAG, "aec: capture test done: reference %.1f dBFS over %d samples, microphone %d samples".format(lvl, rn, om.size() / 2))
                vs?.micPaused = false
            }, "at-cap-test").start()
        }
    }

    /* 8 s from this source; the level in dBFS (raw, no gain added) */
    private fun record(c: Context, name: String, source: Int, effects: Boolean): Double {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400))
        var aec: AcousticEchoCanceler? = null; var ns: NoiseSuppressor? = null
        if (effects) {
            aec = AcousticEchoCanceler.create(r.audioSessionId)?.also { it.enabled = true }
            ns = NoiseSuppressor.create(r.audioSessionId)?.also { it.enabled = true }
            Log.i(TAG, "aec: $name effects: echo canceller ${aec?.enabled}, noise suppressor ${ns?.enabled}")
        }
        val buf = ShortArray(1600); val out = ByteArrayOutputStream()
        var sum = 0.0; var n = 0L
        r.startRecording()
        val until = System.currentTimeMillis() + 8000
        var skip = 5                                                         // the first half second: settling
        while (System.currentTimeMillis() < until) {
            val k = r.read(buf, 0, buf.size); if (k <= 0) continue
            for (i in 0 until k) { out.write(buf[i].toInt() and 255); out.write(buf[i].toInt() shr 8 and 255) }
            if (skip-- > 0) continue
            for (i in 0 until k) { sum += buf[i].toDouble() * buf[i]; n++ }
        }
        r.stop(); r.release(); aec?.release(); ns?.release()
        File(c.getExternalFilesDir(null), "aec-$name.wav").writeBytes(Brain.wav(out.toByteArray()))
        val rms = if (n > 0) sqrt(sum / n) else 0.0
        return 20 * log10(maxOf(rms, 1.0) / 32768.0)
    }
}
