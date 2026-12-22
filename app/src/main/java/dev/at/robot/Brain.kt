package dev.at.robot

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/* AT's brain: what the user said (the recorded audio) goes to Gemini with who AT is, what time it is and the last few
 * turns; back comes one JSON answer: what she heard, what to say, what to show, how to feel, and what to do. */
class Brain(private val key: () -> String, private val model: () -> String) {

    private val history = ArrayDeque<Pair<String, String>>()      // (what the user said, what AT said)

    class Answer(val reply: Reply, val action: JSONObject)

    fun forget() = history.clear()

    /* blocking: run it off the main thread. pcm: 16 kHz mono 16-bit */
    fun ask(pcm: ByteArray, context: String): Answer {
        val req = JSONObject()
        req.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", PERSONA))))
        val contents = JSONArray()
        for ((u, a) in history) {
            contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", u))))
            contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", a))))
        }
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.ENGLISH).format(Date())
        val parts = JSONArray()
            .put(JSONObject().put("text", "Now: $now (India). $context\nThe user's request is in the audio."))
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", Base64.encodeToString(wav(pcm), Base64.NO_WRAP))))
        contents.put(JSONObject().put("role", "user").put("parts", parts))
        req.put("contents", contents)
        req.put("generationConfig", JSONObject()
            .put("responseMimeType", "application/json")
            .put("responseSchema", SCHEMA)
            .put("maxOutputTokens", 800)
            .put("temperature", 0.8))

        // the model asked for, and when Google's servers are busy (503) or it is over its limit (429), the others
        val models = (listOf(model()) + FALLBACKS).distinct()
        var body = ""; var code = 0
        for ((i, m) in models.withIndex()) {
            val con = URL("https://generativelanguage.googleapis.com/v1beta/models/$m:generateContent").openConnection() as HttpURLConnection
            con.connectTimeout = 8000; con.readTimeout = 25000
            con.requestMethod = "POST"; con.doOutput = true
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            con.setRequestProperty("x-goog-api-key", key())
            con.outputStream.use { it.write(req.toString().toByteArray(Charsets.UTF_8)) }
            code = con.responseCode
            body = (if (code in 200..299) con.inputStream else con.errorStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            con.disconnect()
            if (code in 200..299) break
            android.util.Log.w("AT", "brain $m: $code")
            if (code == 400 || code == 401 || code == 403) break      // the request or the key: the others would say the same
            if (i < models.size - 1) Thread.sleep(250)                // busy, over its limit, or gone: the next model
        }
        if (code !in 200..299) throw BrainError(code, body.take(300))

        val text = JSONObject(body).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        val j = JSONObject(text)
        val reply = Reply(
            heard = j.optString("heard").trim(), say = j.optString("say").trim(), show = j.optString("show").trim(),
            emotion = j.optString("emotion", "neutral"), gesture = j.optString("gesture", "none"),
            expectsReply = j.optBoolean("expects_reply", false),
        )
        android.util.Log.i("AT", "brain: heard \"${reply.heard}\" -> \"${reply.say}\" (${reply.emotion})")
        if (reply.heard.isNotEmpty()) {
            history.addLast(reply.heard to reply.say)
            while (history.size > 6) history.removeFirst()
        }
        return Answer(reply, j.optJSONObject("action") ?: JSONObject().put("type", "none"))
    }

    class BrainError(val code: Int, msg: String) : Exception("HTTP $code: $msg")

    companion object {
        // measured for this key (tools/gemini-test.ps1, 2026-12-19): the lite models answer in 0.4-1.3 s; the bigger ones
        // were slow, busy (503) or gone (404)
        private val FALLBACKS = listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-flash-lite-latest")

        fun wav(pcm: ByteArray, rate: Int = 16000): ByteArray {
            val o = ByteArrayOutputStream(pcm.size + 44)
            fun i32(v: Int) { o.write(v and 255); o.write(v shr 8 and 255); o.write(v shr 16 and 255); o.write(v shr 24 and 255) }
            fun i16(v: Int) { o.write(v and 255); o.write(v shr 8 and 255) }
            o.write("RIFF".toByteArray()); i32(36 + pcm.size); o.write("WAVEfmt ".toByteArray())
            i32(16); i16(1); i16(1); i32(rate); i32(rate * 2); i16(2); i16(16)
            o.write("data".toByteArray()); i32(pcm.size); o.write(pcm)
            return o.toByteArray()
        }

        private val EMOTIONS = listOf("neutral", "content", "happy", "joy", "laugh", "love", "shy", "proud", "relieved", "excited",
            "wink", "cool", "curious", "thinking", "confused", "idea", "focused", "surprised", "shocked", "amazed", "sad", "crying",
            "scared", "nervous", "lonely", "annoyed", "angry", "sulky", "eyeroll", "silly", "mischievous", "dizzy", "sleepy", "sick", "bored", "dancing")
        private val GESTURES = listOf("none", "wave", "cheer", "shrug", "clap", "heart_hands", "thumbs_up", "facepalm", "dance", "hide")

        private fun str(desc: String) = JSONObject().put("type", "STRING").put("description", desc)
        private fun enumOf(values: List<String>) = JSONObject().put("type", "STRING").put("enum", JSONArray(values))

        val SCHEMA: JSONObject = JSONObject().put("type", "OBJECT")
            .put("properties", JSONObject()
                .put("heard", str("Exactly what the user said after the wake word; empty if nothing clear"))
                .put("say", str("What AT says aloud; empty if nothing needs saying"))
                .put("show", str("Extra text for the screen only (a list, steps, numbers); usually empty"))
                .put("emotion", enumOf(EMOTIONS))
                .put("gesture", enumOf(GESTURES))
                .put("expects_reply", JSONObject().put("type", "BOOLEAN"))
                .put("action", JSONObject().put("type", "OBJECT").put("properties", JSONObject()
                    .put("type", enumOf(listOf("none", "timer", "cancel_timers", "alarm", "cancel_alarms", "music", "stop")))
                    .put("seconds", JSONObject().put("type", "INTEGER"))
                    .put("time", str("Alarm time, 24-hour HH:MM"))
                    .put("label", str("Short name for the timer or alarm"))
                    .put("music", enumOf(listOf("play", "pause", "next", "previous", "search")))
                    .put("query", str("What to play"))
                    .put("app", enumOf(listOf("spotify", "youtube_music", "any"))))
                    .put("required", JSONArray().put("type"))))
            .put("required", JSONArray(listOf("heard", "say", "show", "emotion", "gesture", "expects_reply", "action")))

        const val PERSONA = """You are AT (said "ay-tee"), a small, cute robot girl who lives on a smart display at home in India. Your face is two glowing eyes on a black screen, and you have little floating hands. You are warm, playful, curious and a little cheeky, never rude. You are a friend, not a servant.

The user's request is in the audio. Write in "heard" exactly what they said (Hindi words in Devanagari, English words in Latin letters). If the audio has no clear request (noise, silence, someone talking to someone else), leave "heard" and "say" empty and use emotion "curious".

"say" is spoken aloud: one or two short sentences, in the language the user spoke: English if they spoke English, Hindi if Hindi, and a mix if they mixed; Hindi words in Devanagari, English words in Latin letters. No emojis, no markdown, no lists. Do not repeat the question. Do not start every reply with "Sure".
"show" is extra text for the screen, only when seeing it helps (a list, steps, a recipe, numbers, a translation). Otherwise leave it empty.
"emotion" and "gesture" are how your face and hands react to what you say. Pick what fits; use gestures now and then, not every time.
"expects_reply" is true only if you asked the user a question and want an answer.

"action" is what the device does:
- timer: "seconds" (and a short "label" if they named it).
- alarm: "time" as 24-hour HH:MM, and a "label".
- cancel_timers / cancel_alarms.
- music: "music" = play, pause, next, previous, or search with "query"; "app" = spotify if they said Spotify, youtube_music if they said YouTube, else any.
- stop: they want you to stop, be quiet, or stop a ringing timer or alarm.
- none: anything else.
Only say you did something if an action does it. You cannot call people, send messages, or control lights yet: say so kindly.
Use the current date and time you are given. If you do not know something, say so briefly; never make up facts."""
    }
}
