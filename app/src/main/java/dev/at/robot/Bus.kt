package dev.at.robot

import android.os.Handler
import android.os.Looper

/* How the voice side (VoiceService, Brain, Clockwork) tells the face what happens. All in one process: a listener the
 * activity sets, called on the main thread. */
enum class VoiceState { STARTING, NO_PERMISSION, NO_MODEL, NO_KEY, IDLE, LISTENING, THINKING, SPEAKING, MUTED, ASLEEP }

data class Reply(
    val heard: String, val say: String, val show: String,
    val emotion: String, val gesture: String, val expectsReply: Boolean,
)

/* training: what to show (text), takes so far of total, and the phase: intro say got again talk thinking done off */
data class TrainView(val text: String, val done: Int, val total: Int, val phase: String)

interface UiListener {
    fun onTrain(t: TrainView)
    fun onWords(heard: String?, say: String?)    // a conversation's words as they come (null: unchanged)
    fun onFace(emotion: String, gesture: String) // how she feels about what she says
    fun onVoiceState(s: VoiceState)
    fun onLevel(level: Float)                 // the microphone while she listens, 0..1
    fun onReply(r: Reply)
    fun onTalking(on: Boolean)
    fun onTimers(items: List<Clockwork.Item>)
    fun onRing(label: String?)                // a timer or alarm rings (null: stopped)
    fun onProblem(text: String, emotion: String)
    fun onCard(c: Card?)
    fun onActivity(name: String)              // start doing something by herself ("go play football")
    fun onIncomingCall(caller: String?, video: Boolean = false) {}
    fun onCamera(on: Boolean) {}
    fun onGame(name: String) {}
    fun onGameMove(move: String) {}
}

object Bus {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var ui: UiListener? = null
    @Volatile var state: VoiceState = VoiceState.STARTING; private set

    /* the listening line over every app (ListenBar): her state and the sound's level, whatever is on screen */
    @Volatile var bar: ((VoiceState?, Float?) -> Unit)? = null
    @Volatile var atFront = false
    @Volatile var buddyLook = true                 // the character look (her own listening signs: no line on top)                 // her face or her Settings on screen (else the Island shows her)
    @Volatile var lastLevel = 0f; private set
    @Volatile var said = ""
    @Volatile var camera = false                   // she is looking through the camera
    @Volatile var cameraSurface: android.view.Surface? = null
    @Volatile var party = false
    @Volatile var weatherSky = ""; @Volatile var weatherTemp = 99     // the weather now (for her world: rain, a scarf)
    @Volatile var weatherWind = 0                                   // km/h (kite / windy day)
    @Volatile var reminderActiveUntil = 0L                          // shows a reminder note prop briefly
    @Volatile var activity: String? = null         // what she is doing by herself now (for "what are you doing?")                    // party mode: dancing and colours to the music                        // what she says now (the Island shows it)       // the last sound level, for the Island

    fun post(f: (UiListener) -> Unit) { main.post { ui?.let(f) } }
    fun state(s: VoiceState) { state = s; if (s == VoiceState.LISTENING) said = ""; post { it.onVoiceState(s) }; main.post { bar?.invoke(s, null) } }
    fun level(l: Float) { lastLevel = l; post { it.onLevel(l) }; main.post { bar?.invoke(null, l) } }
}
