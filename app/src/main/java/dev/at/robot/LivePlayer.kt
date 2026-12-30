package dev.at.robot

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/* Plays AT's voice as it comes from Gemini Live (24 kHz mono 16-bit, in pieces), at once; its loudness moves her mouth.
 * finish() says no more is coming this turn; onDrained runs once all of it has been heard. */
class LivePlayer(private val onLevel: (Float) -> Unit, private val onStart: () -> Unit, private val onDrained: () -> Unit) {
    private val q = LinkedBlockingQueue<ShortArray>()
    @Volatile private var running = true
    @Volatile private var ending = false
    @Volatile var speaking = false; private set
    @Volatile var pitch = 1f                                 // > 1: higher (the Buddy voice), same speed
    private val shifter = PitchShifter(1f)
    private val shifted = ShortArray(RATE / 25)
    private var written = 0L
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 5 * 2))
        .setTransferMode(AudioTrack.MODE_STREAM).build()

    init { Thread(::run, "at-live-voice").start() }

    fun feed(pcm: ShortArray) { if (running) { ending = false; q.offer(pcm) } }
    fun finish() { ending = true }
    /* cut short (interrupted, a tap): what is queued goes */
    fun flush() { q.clear(); try { track.pause(); track.flush() } catch (e: Exception) {}; written = 0; ending = true }
    fun release() { running = false; q.clear() }

    private fun run() {
        val step = RATE / 25                                        // 40 ms: the mouth's pace
        while (running) {
            val p = q.poll(50, TimeUnit.MILLISECONDS)
            if (p == null) {
                if (speaking && ending && track.playbackHeadPosition.toLong() >= written - RATE / 50) {
                    speaking = false; onLevel(0f)
                    try { track.pause() } catch (e: Exception) {}
                    onDrained()
                }
                continue
            }
            if (!speaking) { speaking = true; shifter.reset(); try { track.play() } catch (e: Exception) {}; onStart() }
            shifter.ratio = pitch
            var i = 0
            while (i < p.size && running) {
                val n = minOf(step, p.size - i)
                var s = 0.0
                for (k in i until i + n) s += p[k].toDouble() * p[k]
                if (pitch != 1f) {
                    shifter.process(p, i, n, shifted)
                    for (k in 0 until n) shifted[k] = (shifted[k] * VOICE_SCALE).toInt().toShort()
                    track.write(shifted, 0, n)
                } else {
                    for (k in 0 until n) shifted[k] = (p[i + k] * VOICE_SCALE).toInt().toShort()
                    track.write(shifted, 0, n)
                }
                written += n
                onLevel((sqrt(s / n) / 6000.0).toFloat().coerceIn(0f, 1f))
                i += n
            }
        }
        try { track.stop() } catch (e: Exception) {}
        track.release()
    }

    companion object {
        const val RATE = 24000
        private const val VOICE_SCALE = 0.68f    // (~ -3.3 dB) keeps AT's assistant voice balanced with music & VoIP calls
    }
}
