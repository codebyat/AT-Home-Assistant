package dev.at.robot

import android.util.Base64
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/* One conversation with Gemini Live (speech in, speech out, free on the user's Gemini key): a WebSocket session that
 * hears the microphone as it comes and answers in a natural voice at once, with what was heard and said as text, and
 * tool calls for what AT does (her face, timers, music, apps...). Audio sent before the session is up waits, so
 * nothing said right after "hey AT" is lost. */
class Live(
    private val key: String, private val model: String, private val voice: String,
    private val instructions: String, private val tools: JSONArray, private val l: Listener,
    private val manualTurns: Boolean = false,      // the Echo says when the user starts and stops (activityStart/End)
) {
    interface Listener {
        fun onReady()
        fun onHeard(text: String)                 // what the user said so far (this turn)
        fun onSaid(text: String)                  // what AT says so far (this turn)
        fun onAudio(pcm: ShortArray)              // 24 kHz mono
        fun onTool(name: String, args: JSONObject): JSONObject
        fun onInterrupted()
        fun onTurnComplete()
        fun onClosed(error: String?)              // null: closed as asked
    }

    @Volatile private var ws: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var closed = false
    @Volatile private var dropTurn = false
    private val pending = ArrayDeque<String>()
    private var heard = StringBuilder(); private var said = StringBuilder()

    /* repeats: Live sometimes says its answer a second time, as a new turn nobody asked for (after a tool's result,
     * or when both the Echo and the server decide the user stopped). Such a turn (none of the user's words since her
     * last one) is held back until its first words are known: dropped if they are what she just said, else played. */
    private var prevSaid = ""
    @Volatile private var endSent = false           // the Echo said the user stopped, since her last turn: a real new turn                       // her last finished turn's words
    private var turnStarted = false                 // this turn has had any of her audio or words
    private var followUp = false                    // this turn began without the user saying anything new
    private var decided = true                      // follow-up: known whether it is a repeat
    private var dropping = false                    // this turn is a repeat: her audio is not played
    private val held = ArrayList<ShortArray>(); private var heldSamples = 0

    private fun beginTurn() {
        if (turnStarted) return
        turnStarted = true
        followUp = heard.isBlank() && prevSaid.isNotBlank() && !endSent
        decided = !followUp; dropping = false
    }

    private fun decide(final: Boolean) {
        if (decided) return
        val words = said.toString().trim()
        if (!final && wordsOf(words).size < 5 && heldSamples < 24000 * 3) return     // (3 s of audio at most)
        decided = true
        dropping = repeats(words, prevSaid)
        if (dropping) Log.i(TAG, "live: a repeat dropped: \"${words.take(80)}\"")
        else for (p in held) l.onAudio(p)
        held.clear(); heldSamples = 0
    }

    fun start() {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        ws = client.newWebSocket(Request.Builder().url(url).header("x-goog-api-key", key).build(), object : WebSocketListener() {
            override fun onOpen(w: WebSocket, r: Response) {
                val setup = JSONObject().put("setup", JSONObject()
                    .put("model", "models/$model")
                    .put("generationConfig", JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instructions))))
                    .put("tools", tools)
                    .put("inputAudioTranscription", JSONObject())
                    .put("outputAudioTranscription", JSONObject())
                    .put("realtimeInputConfig", JSONObject().put("automaticActivityDetection",
                        // manual: the server never misses a turn it did not hear start (music, a quiet voice)
                        if (manualTurns) JSONObject().put("disabled", true)
                        else JSONObject().put("silenceDurationMs", 700).put("prefixPaddingMs", 200))))
                w.send(setup.toString())
            }
            override fun onMessage(w: WebSocket, text: String) = handle(text)
            override fun onMessage(w: WebSocket, bytes: ByteString) = handle(bytes.utf8())
            override fun onFailure(w: WebSocket, t: Throwable, r: Response?) {
                if (closed) return
                closed = true
                Log.w(TAG, "live failed: ${r?.code} ${t.message}")
                l.onClosed("${r?.code ?: ""} ${t.message ?: t.javaClass.simpleName}".trim())
            }
            override fun onClosing(w: WebSocket, code: Int, reason: String) {     // the server's refusal comes here
                if (code != 1000) Log.w(TAG, "live closing $code: ${reason.take(200)}")
                w.close(code, null)
                if (closed) return
                closed = true
                l.onClosed(if (code == 1000) null else "$code ${reason.take(120)}")
            }
            override fun onClosed(w: WebSocket, code: Int, reason: String) {
                if (closed) return
                closed = true
                l.onClosed(if (code == 1000) null else "$code $reason")
            }
        })
    }

    /* 16 kHz mono from the microphone */
    fun audio(pcm: ShortArray, n: Int) {
        if (closed) return
        var at = 0
        while (at < n) {                                          // in 100 ms pieces, as the server expects them
            val k = minOf(1600, n - at)
            val b = ByteArray(k * 2)
            for (i in 0 until k) { b[2 * i] = (pcm[at + i].toInt() and 255).toByte(); b[2 * i + 1] = (pcm[at + i].toInt() shr 8).toByte() }
            val msg = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
                .put("data", Base64.encodeToString(b, Base64.NO_WRAP)).put("mimeType", "audio/pcm;rate=16000"))).toString()
            at += k
            val queued = synchronized(pending) {
                if (!ready) { pending.addLast(msg); while (pending.size > 100) pending.removeFirst(); true } else false   // (10 s at most)
            }
            if (!queued) ws?.send(msg)
        }
    }

    /* a turn as text (for Speaker: words to be said in her voice); waits for the session like audio does */
    fun text(t: String) {
        val msg = JSONObject().put("clientContent", JSONObject()
            .put("turns", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", t)))))
            .put("turnComplete", true)).toString()
        val queued = synchronized(pending) { if (!ready) { pending.addLast(msg); true } else false }
        if (!queued) ws?.send(msg)
    }

    /* the user stopped talking (as the Echo heard it): answer now, without waiting for the server's own pause */
    fun endOfSpeech() {
        endSent = true
        if (manualTurns) { if (activityOpen) { activityOpen = false; send(JSONObject().put("realtimeInput", JSONObject().put("activityEnd", JSONObject())).toString()) } }
        else if (ready && !closed) ws?.send(JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString())
    }

    /* what her camera sees now (a JPEG), as Live's video input */
    fun image(jpeg: ByteArray) {
        send(JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject()
            .put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)).put("mimeType", "image/jpeg"))).toString())
    }

    /* manual turns: the user's turn begins (sent before its audio; waits for the session like audio does) */
    @Volatile private var activityOpen = false
    private var startFirst: String? = null
    fun activityStart() {
        dropTurn = false
        if (!manualTurns || activityOpen) return
        activityOpen = true
        val msg = JSONObject().put("realtimeInput", JSONObject().put("activityStart", JSONObject())).toString()
        val early = synchronized(pending) { if (!ready) { startFirst = msg; true } else false }   // (never dropped from the queue)
        if (!early) ws?.send(msg)
    }

    /* Instantly drop remaining audio/text of the current server turn during voice or touch barge-in. */
    fun interruptTurn() {
        dropTurn = true
        synchronized(this) { held.clear(); heldSamples = 0 }
    }

    private fun send(msg: String) {
        if (closed) return
        val queued = synchronized(pending) { if (!ready) { pending.addLast(msg); true } else false }
        if (!queued) ws?.send(msg)
    }

    fun close() { if (!closed) { closed = true; ws?.close(1000, "bye") } }

    private fun handle(text: String) {
        val m = try { JSONObject(text) } catch (e: Exception) { return }
        if (m.has("setupComplete")) {
            synchronized(pending) {
                ready = true
                startFirst?.let { ws?.send(it) }; startFirst = null
                while (pending.isNotEmpty()) ws?.send(pending.removeFirst())
            }
            l.onReady(); return
        }
        m.optJSONObject("toolCall")?.let { tc ->
            val calls = tc.optJSONArray("functionCalls") ?: JSONArray()
            val out = JSONArray()
            for (i in 0 until calls.length()) {
                val c = calls.getJSONObject(i)
                val res = try { l.onTool(c.optString("name"), c.optJSONObject("args") ?: JSONObject()) } catch (e: Exception) { JSONObject().put("error", e.message) }
                out.put(JSONObject().put("id", c.optString("id")).put("name", c.optString("name")).put("response", res))
            }
            ws?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", out)).toString())
        }
        val sc = m.optJSONObject("serverContent") ?: return
        sc.optJSONObject("inputTranscription")?.optString("text")?.let { if (it.isNotEmpty()) { heard.append(it); l.onHeard(heard.toString().trim()) } }
        sc.optJSONObject("outputTranscription")?.optString("text")?.let {
            if (it.isNotEmpty() && !dropTurn) { beginTurn(); said.append(it); decide(false); if (!dropping && decided) l.onSaid(said.toString().trim()) }
        }
        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) for (i in 0 until parts.length()) {
            val d = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
            if (!d.optString("mimeType").startsWith("audio")) continue
            val b = Base64.decode(d.getString("data"), Base64.DEFAULT)
            val pcm = ShortArray(b.size / 2) { k -> ((b[2 * k].toInt() and 255) or (b[2 * k + 1].toInt() shl 8)).toShort() }
            if (dropTurn) continue
            beginTurn()
            when {
                !decided -> synchronized(this) { held.add(pcm); heldSamples += pcm.size; decide(false) }
                !dropping -> l.onAudio(pcm)
            }
        }
        if (sc.optBoolean("interrupted")) l.onInterrupted()
        if (sc.optBoolean("turnComplete")) {
            decide(true)
            Log.i(TAG, "live: heard \"${heard.toString().trim()}\" -> said \"${said.toString().trim()}\"" + if (dropping || dropTurn) " (not played)" else "")
            if (!dropping && !dropTurn && said.isNotBlank()) prevSaid = said.toString().trim()
            if (!dropTurn) l.onTurnComplete()
            heard = StringBuilder(); said = StringBuilder()
            turnStarted = false; followUp = false; decided = true; dropping = false; dropTurn = false; endSent = false
        }
    }

    companion object {
        private const val TAG = "AT"

        /* words, lower case, letters and digits of any script (Hindi too) */
        fun wordsOf(s: String): List<String> =
            s.lowercase().map { if (Character.isLetterOrDigit(it)) it else ' ' }.joinToString("").split(' ').filter { it.isNotEmpty() }

        /* is this (the start of) what she said before? most of its words were in it */
        fun repeats(now: String, before: String): Boolean {
            val a = wordsOf(now); val b = wordsOf(before).toSet()
            if (a.size < 2 || b.isEmpty()) return false
            return a.count { it in b }.toFloat() / a.size >= 0.6f
        }
        private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()

        private fun fn(name: String, desc: String, props: JSONObject = JSONObject(), required: List<String> = emptyList()) =
            JSONObject().put("name", name).put("description", desc).put("parameters",
                JSONObject().put("type", "OBJECT").put("properties", props).put("required", JSONArray(required)))
        private fun s(d: String) = JSONObject().put("type", "STRING").put("description", d)
        private fun en(d: String, v: List<String>) = JSONObject().put("type", "STRING").put("description", d).put("enum", JSONArray(v))
        private fun i(d: String) = JSONObject().put("type", "INTEGER").put("description", d)

        val EMOTIONS = listOf("neutral", "content", "happy", "joy", "laugh", "giggle", "love", "shy", "embarrassed", "proud", "smug",
            "relieved", "grateful", "excited", "starstruck", "party", "wink", "cool", "curious", "thinking", "confused", "suspicious",
            "idea", "focused", "determined", "surprised", "shocked", "amazed", "wow", "sad", "crying", "touched", "pleading", "worried",
            "scared", "nervous", "lonely", "annoyed", "angry", "sulky", "eyeroll", "sassy", "silly", "mischievous", "hungry", "dizzy",
            "sleepy", "sick", "bored", "sigh", "sneeze", "hiccup", "dancing", "humming", "namaste", "salute")
        val GESTURES = listOf("none", "wave", "bye", "cheer", "shrug", "clap", "heart_hands", "thumbs_up", "facepalm", "dance", "hide",
            "namaste", "salute", "high_five", "jazz_hands", "fist_pump", "head_scratch", "chin_think", "stretch", "peekaboo", "self_hug")

        /* what AT can do, for the model */
        fun tools(modern: Boolean = false): JSONArray {
            val fns = JSONArray()
                .put(fn("set_face", "Show how you feel on your face, with a hand gesture now and then. Call it at the start of every reply, before speaking.",
                    JSONObject().put("emotion", en("feeling", EMOTIONS)).put("gesture", en("hand gesture, usually none", GESTURES)), listOf("emotion")))
                .put(fn("set_timer", "Start a countdown timer.", JSONObject().put("seconds", i("length in seconds")).put("label", s("short name, optional")), listOf("seconds")))
                .put(fn("timer_change", "Change a running timer: add time, pause or resume it.",
                    JSONObject().put("action", en("what", listOf("add_time", "pause", "resume"))).put("seconds", i("for add_time"))
                        .put("which", s("the timer's name, optional")), listOf("action")))
                .put(fn("set_alarm", "Set an alarm, once or repeating.", JSONObject().put("time", s("24-hour HH:MM")).put("label", s("short name, optional"))
                    .put("repeat", s("once (default), daily, weekdays, weekends, or days like mon,wed,fri")), listOf("time")))
                .put(fn("set_reminder", "Remind the user of something: at a time (once, on a calendar date, or repeating), or in some minutes. You will say it aloud then.",
                    JSONObject().put("text", s("what to remind, short, as you will say it")).put("time", s("24-hour HH:MM, or empty"))
                        .put("date", s("calendar date YYYY-MM-DD, optional")).put("in_minutes", i("minutes from now, or 0"))
                        .put("repeat", s("once (default), daily, weekdays, weekends, or days")), listOf("text")))
                .put(fn("list_alarms", "Show and tell the timers, alarms and reminders that are set."))
                .put(fn("cancel", "Cancel timers, alarms or reminders: all of a kind, or the one named or at a time.",
                    JSONObject().put("what", en("what", listOf("timers", "alarms", "reminders", "all"))).put("which", s("its name or HH:MM, or empty for all")), listOf("what")))
                .put(fn("snooze", "Snooze the alarm that is ringing or just rang.", JSONObject().put("minutes", i("default 9"))))
                .put(fn("stop_ringing", "Stop a ringing timer or alarm (if none rings, it cancels the running timer). To cancel one that is not ringing, use cancel."))
                .put(fn("get_weather", "The weather where the user is: now, today and tomorrow. Also shows it on screen."))
                .put(fn("show_image", "Show a clear picture of something on the screen (a place, animal, fruit, famous person, monument...).",
                    JSONObject().put("topic", s("what to show, in English")).put("kind", s("short category hint to avoid wrong matches, e.g. fruit, animal, person, car, monument, optional")), listOf("topic")))
                .put(fn("web_search", "Search the internet for current news, politics, public affairs, sports scores, prices, or live facts.",
                    JSONObject().put("query", s("concise English search query")).put("kind", en("type of query", listOf("general", "news"))), listOf("query")))
                .put(fn("look", "Look through your camera to see what the user shows you or read documents/homework/labels. Use mode=read for one crisp 720p shot to read text, or mode=live for continuous games like rock paper scissors.",
                    JSONObject().put("seconds", i("how long to keep live camera open: default 20, use 45 for games"))
                        .put("mode", en("capture mode: live (default) or read (one crisp shot)", listOf("live", "read")))))
                .put(fn("stop_looking", "Turn your camera off now (it also turns off by itself 15 seconds after you look)."))
                .put(fn("remember", "Remember a fact about the user for the future (name, likes, birthdays...).", JSONObject().put("fact", s("the fact, short")), listOf("fact")))
                .put(fn("forget_fact", "Forget something you were asked to remember.", JSONObject().put("about", s("what it was about")), listOf("about")))
                .put(fn("list_edit", "Change a list (shopping, to-do or any name): add items, remove one, clear it, or show it.",
                    JSONObject().put("action", en("what", listOf("add", "remove", "clear", "show"))).put("list", s("the list's name, default shopping"))
                        .put("items", s("for add: the items, comma separated; for remove: the item")), listOf("action")))
                .put(fn("play_music", "Play a song, artist, album, playlist or mood. App: youtube_music unless the user names Spotify.",
                    JSONObject().put("query", s("what to play")).put("app", en("which app", listOf("youtube_music", "spotify"))), listOf("query")))
                .put(fn("media", "Control what is playing.", JSONObject().put("action", en("action", listOf("pause", "resume", "next", "previous"))), listOf("action")))
                .put(fn("set_volume", "Change the volume.", JSONObject().put("level", i("0 to 100, or -1 quieter, -2 louder")), listOf("level")))
                .put(fn("set_brightness", "Change the screen brightness.", JSONObject().put("level", i("0 to 100, -1 dimmer, -2 brighter, or -3 auto brightness")), listOf("level")))
                .put(fn("sleep_sounds", "Play calming sleep sounds, or stop them.", JSONObject().put("kind", en("sound", listOf("rain", "waves", "fan", "white", "stop")))
                    .put("minutes", i("how long, default 60")), listOf("kind")))
                .put(fn("focus_timer", "A focus (Pomodoro) session: work minutes, then a break reminder.", JSONObject().put("minutes", i("default 25")).put("break_minutes", i("default 5"))))
                .put(fn("party_mode", "Dance party: your face dances and glows to the music. on or off.", JSONObject().put("on", JSONObject().put("type", "BOOLEAN")), listOf("on")))
                .put(fn("rock_paper_scissors", "Your throw in rock paper scissors: the Echo picks your hand at random and shows it. Call it once per round, then say what you threw and who won."))
            if (!modern) {
                fns.put(fn("do_activity", "Go and do an activity or try on a superhero costume on your screen right after your short reply (use when the user asks you to play, watch TV, sleep, or wear a costume like spiderman, batman, superman).",
                    JSONObject().put("activity", en("which activity or costume", Activity.NAMES)), listOf("activity")))
            }
            fns.put(fn("open_app", "Open an app on this device by its name.", JSONObject().put("name", s("the app's name")), listOf("name")))
                .put(fn("go_home", "Close the app on screen and show your face again."))
                .put(fn("home_control", "Control a smart home device via Home Assistant (lights, fans, AC, switches, curtains).",
                    JSONObject().put("device", s("device or room name (English or Hinglish, e.g. bedroom light, hall pankha, ac, geyser)"))
                        .put("action", en("action", listOf("turn_on", "turn_off", "toggle", "set_brightness", "set_temperature", "set_fan_speed")))
                        .put("value", i("optional numeric value: brightness/fan 0..100 or temperature 16..32")), listOf("device", "action")))
                .put(fn("get_home_state", "Check the current on/off state of a smart home device or all devices.",
                    JSONObject().put("device", s("device or room name, or empty for all devices"))))
                .put(fn("run_routine", "Run a multi-step daily routine scene.",
                    JSONObject().put("name", en("which routine", listOf("good_morning", "good_night", "study_mode"))), listOf("name")))
                .put(fn("get_schedule", "Read upcoming calendar events, alarms, and reminders for today or the next few days.",
                    JSONObject().put("days_ahead", i("number of days ahead, default 2"))))
                .put(fn("send_alert", "Send a quick push alert/message to a saved contact (CallBook) via Home Assistant.",
                    JSONObject().put("to", s("saved contact name")).put("message", s("short message text")), listOf("to", "message")))
                .put(fn("show_quiz", "Show an interactive 4-option multiple choice quiz card on screen for the user to tap.",
                    JSONObject().put("question", s("short question"))
                        .put("options", JSONObject().put("type", "ARRAY").put("description", "2 to 4 short answer options").put("items", JSONObject().put("type", "STRING")))
                        .put("answer_index", i("0-based index (0..3) of the right option")), listOf("question", "options", "answer_index")))
                .put(fn("play_game", "Open an interactive turn-based touch mini-game card on screen (tic_tac_toe, connect_4, memory_match, simon_pulse, or menu).",
                    JSONObject().put("game", en("which game", listOf("tic_tac_toe", "connect_4", "memory_match", "simon_pulse", "menu"))), listOf("game")))
                .put(fn("make_move", "Play the user's spoken move on the currently open Tic-Tac-Toe or Connect-4 board (e.g. top left, center, bottom right, column 3).",
                    JSONObject().put("move", s("board position or column number")), listOf("move")))
                .put(fn("call_person", "Start an audio or video call to a saved contact (rings their iPhone).",
                    JSONObject().put("name", s("contact name")).put("video", JSONObject().put("type", "BOOLEAN").put("description", "true only if the user asked for a video call, false for normal audio call")), listOf("name")))
                .put(fn("answer_call", "Answer a ringing incoming call."))
                .put(fn("end_call", "Hang up the current audio call."))
                .put(fn("end_conversation", "Stop listening after this reply (when user says bye/thanks, or set silent=true if audio is unrelated room chatter/TV).",
                    JSONObject().put("silent", JSONObject().put("type", "BOOLEAN").put("description", "true if speech was background chatter or not directed to AT, so AT drops back to idle without speaking"))))
            return JSONArray().put(JSONObject().put("functionDeclarations", fns))
        }
    }
}
