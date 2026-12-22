package dev.at.robot

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.util.Timer
import kotlin.concurrent.schedule

/* AT's voice for whatever she says outside a Gemini Live conversation (an answer the old way, a problem, training):
 * always her own Live voice (Leda), never another one. A short Live session is given the words and reads them out; if
 * that fails she says nothing aloud (the words are on the screen anyway). */
class Speaker(private val c: Context) {
    @Volatile private var live: Live? = null
    @Volatile private var onDone: (() -> Unit)? = null
    @Volatile private var heard = false
    private val player = LivePlayer(
        onLevel = { lv -> Bus.level(lv) },
        onStart = { Bus.post { it.onTalking(true) } },
        onDrained = { finish() })
    private var timer: Timer? = null

    private fun finish() {
        timer?.cancel(); timer = null
        live?.close(); live = null
        Bus.post { it.onTalking(false) }; Bus.level(0f)
        val d = onDone; onDone = null
        d?.invoke()
    }

    fun speak(text: String, done: () -> Unit) {
        if (text.isBlank()) { done(); return }
        val key = Settings.key(c)
        if (key.isBlank()) { done(); return }
        stop()
        onDone = done; heard = false
        player.pitch = Settings.voicePitch(c)
        val l = Live(key, Settings.liveModel(c), Settings.liveVoice(c), READER + Settings.voiceStyle(c), JSONArray(), object : Live.Listener {
            override fun onReady() {}
            override fun onHeard(text: String) {}
            override fun onSaid(text: String) {}
            override fun onAudio(pcm: ShortArray) { heard = true; player.feed(pcm) }
            override fun onTool(name: String, args: JSONObject) = JSONObject().put("result", "ok")
            override fun onInterrupted() {}
            override fun onTurnComplete() { if (heard) player.finish() else finish() }
            override fun onClosed(error: String?) { if (error != null) Log.w(TAG, "voice: $error"); if (!heard) finish() }
        })
        live = l
        l.start()
        l.text(text)
        // no sound within 8 s (no network, no session): silent, the words stay on the screen
        timer = Timer().apply { schedule(8000) { if (!heard) { Log.w(TAG, "voice: no sound in 8 s"); finish() } } }
    }

    fun stop() {
        timer?.cancel(); timer = null
        live?.close(); live = null
        player.flush()
        val d = onDone; onDone = null
        if (d != null) { Bus.post { it.onTalking(false) }; d() }
    }

    fun shutdown() { stop(); player.release() }

    companion object {
        private const val TAG = "AT"
        // (no accent asked for: "from India" here gave her a put-on accent unlike her conversations)
        private const val READER = "You read out messages for a friendly assistant. The user sends you words to say. " +
            "Speak exactly those words, word for word, in your own natural voice, warm and friendly, in the language they are written in. " +
            "Add nothing, answer nothing, leave nothing out."
    }
}
