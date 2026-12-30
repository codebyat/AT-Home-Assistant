package dev.at.robot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.IBinder
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.sqrt

/* AT's ears, as a foreground service so they stay on while another app (Spotify, YouTube Music) has the screen.
 * One thread reads the microphone (16 kHz mono) all the time:
 *   - waiting: the audio goes to Vosk, on the Echo and offline, which only knows the wake phrases ("hey AT"): no audio
 *     leaves the Echo before the wake word;
 *   - after "hey AT": a chirp, the request is recorded until she hears a pause, and goes to Gemini (Brain);
 *   - the answer: the action is done (a timer, an alarm, the music), the face shows her feeling and the text, and she
 *     speaks; while she thinks and speaks the wake word is not listened for (her own voice would wake her).
 * Music pauses while she listens and speaks (audio focus) and goes on after. */
class VoiceService : Service() {

    @Volatile private var running = false
    @Volatile private var mode = Mode.WAIT
    @Volatile private var listenNow = false
    private enum class Mode { WAIT, LISTEN, BUSY, TRAIN, CONVERSE }

    private val work = Executors.newSingleThreadExecutor()

    /* the mute button and the screen: watched twice a second (the button cuts the mics in hardware; its state is in
     * /sys/devices/platform/gpio-privacy/state, not 0 while muted) */
    @Volatile private var deaf = false
    private var askedProjection = false
    private var npAt = 0L; private var weatherAt = 0L
    private var musicSeenAt = -10_000L
    @Volatile var micPaused = false                  // a test (AecTest) has the microphone for a while
    @Volatile private var privacyOn = false
    @Volatile private var lastPrivacy = false
    @Volatile private var privacyChangedAt = 0L
    private fun readPrivacy() = try {
        File("/sys/devices/platform/gpio-privacy/state").readText().trim().let { it.isNotEmpty() && it != "0" }
    } catch (_: Exception) { false }

    @Suppress("DEPRECATION")
    private fun wakeAfterMute(pm: android.os.PowerManager) {
        try {
            val wl = pm.newWakeLock(
                android.os.PowerManager.FULL_WAKE_LOCK or
                    android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    android.os.PowerManager.ON_AFTER_RELEASE,
                "AT:MuteWake"
            )
            wl.acquire(2500L)
        } catch (_: Exception) {}
    }

    private fun checkMuteWake(attempt: Int) {
        if (!running) return
        val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val pNow = readPrivacy()
        val now = SystemClock.uptimeMillis()
        if (pNow != lastPrivacy) {
            lastPrivacy = pNow
            privacyOn = pNow
            privacyChangedAt = now
        }
        if (!pm.isInteractive && now - privacyChangedAt < 2500L) wakeAfterMute(pm)
        if (attempt < 5) senseHandler.postDelayed({ checkMuteWake(attempt + 1) }, 90L)
    }

    private val screenOffReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val nowP = readPrivacy()
            val now = SystemClock.uptimeMillis()
            if (nowP != lastPrivacy || now - privacyChangedAt < 1500L) {
                lastPrivacy = nowP
                privacyOn = nowP
                privacyChangedAt = now
                wakeAfterMute(getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
            }
            checkMuteWake(0)
        }
    }

    private val senseHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val senses = object : Runnable {
        override fun run() {
            val pNow = readPrivacy()
            val now = SystemClock.uptimeMillis()
            if (pNow != lastPrivacy) {
                lastPrivacy = pNow
                privacyChangedAt = now
            }
            privacyOn = pNow
            val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            var screenOn = pm.isInteractive
            // On LineageOS cronos, the Echo physical mute button also emits KEY_POWER; keep the screen awake when mute toggled.
            if (!screenOn && now - privacyChangedAt < 2500L) {
                wakeAfterMute(pm)
                screenOn = true
            }
            deaf = privacyOn || !screenOn
            if (audio.isMusicActive) musicSeenAt = now
            earsWanted = Settings.echoCancel(this@VoiceService) && now - musicSeenAt < 3000 && !deaf && Capture.projection != null
            if (Settings.echoCancel(this@VoiceService) && Capture.projection == null && Bus.atFront && !askedProjection) {
                askedProjection = true; Capture.obtain(this@VoiceService) { }
            }
            if (Bus.camera && now > lookUntil) { stopLooking(); card(null) }
            if (now - npAt > 2000) { npAt = now; NowPlaying.refresh(this@VoiceService) }
            if (now - weatherAt > 30 * 60_000L || weatherAt == 0L) { weatherAt = now
                work.execute { val r = Weather.report(this@VoiceService); if (!r.has("error")) { val n = r.getJSONObject("now"); Bus.weatherSky = n.optString("sky"); Bus.weatherTemp = n.optInt("temp_c", 99); Bus.weatherWind = n.optInt("wind_kmh", 0) } } }
            Sfx.enabled = Settings.sfx(this@VoiceService)
            // the microphone stopped giving sound (it happens after hours on some Androids): AT starts again
            if (!deaf && !micPaused && micReadAt > 0 && now - micReadAt > 15_000) { micReadAt = 0; Keeper.restart(this@VoiceService, "no sound from the microphone for 15 s") }
            if (running) senseHandler.postDelayed(this, 250)
        }
    }

    /* music lowered for 2.5 s while a voice may be saying "hey AT" */
    private var startledAt = 0L
    @Volatile private var earsWanted = false          // music playing and echo cancelling on (the senses decide)
    private var musicEars: MusicEars? = null         // (only the ears' thread touches it)
    private val clean = ShortArray(CHUNK)
    @Volatile private var heyFocus: AudioFocusRequest? = null
    private var heyAt = 0L
    @Volatile private var ducked = false
    private var duckUntil = 0L; private var duckFrom = -1
    private fun duck(now: Long) {
        val v = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (v <= 2) return
        ducked = true; duckUntil = now + 2500; duckFrom = v
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, maxOf(1, v * 35 / 100), 0)
    }
    private fun unduck() {
        if (!ducked) return
        ducked = false
        if (duckFrom > 0) audio.setStreamVolume(AudioManager.STREAM_MUSIC, duckFrom, 0)
        duckFrom = -1
    }
    private lateinit var speaker: Speaker
    private lateinit var brain: Brain
    private lateinit var audio: AudioManager
    private var focus: AudioFocusRequest? = null
    private var bar: ListenBar? = null
    private var island: Island? = null
    private var bright: AutoBright? = null
    @Volatile private var micReadAt = 0L             // the ears' watchdog: the last sound from the microphone

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Keeper.install(this)
        instance = this
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        speaker = Speaker(this)
        brain = Brain({ Settings.key(this) }, { Settings.model(this) })
        startForeground(1, notification())
        bar = ListenBar(this).also { it.attach() }
        Sound.start(this)
        Beat.start(this)
        bright = AutoBright(this).also { it.start() }
        Clockwork.onReminder = { it, again -> remind(it, again) }
        Clockwork.onStopped = { if (it.alarm && java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) in 4..11) briefing() }
        work.execute { Place.find(this) }                     // where she is, for the weather (once a day)
        island = Island(this).also { it.start() }
        CallManager.startInbox(this)
        lastPrivacy = readPrivacy()
        privacyOn = lastPrivacy
        registerReceiver(screenOffReceiver, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        running = true
        senseHandler.post(senses)
        Thread(::loop, "at-ears").start()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int = START_STICKY

    override fun onDestroy() {
        running = false; instance = null; senseHandler.removeCallbacks(senses); unduck()
        try { unregisterReceiver(screenOffReceiver) } catch (_: Exception) {}
        CallManager.stopInbox()
        bar?.detach(); bar = null; island?.stop(); island = null; Beat.stop(); bright?.stop()
        live?.close(); player?.release()
        speaker.shutdown()
        super.onDestroy()
    }

    /* listen now, without the wake word (Talk pill or adb --ez listen true); interrupts if she is talking */
    @Volatile private var interruptListen = false
    fun listen() {
        if (privacyOn) { Bus.post { it.onProblem("Mic switch is muted", "confused") }; return }
        if (mode != Mode.WAIT) { interruptListen = true; stopTalking() }
        listenNow = true
    }

    /* Pause/resume wake-word ears while WebView CallActivity owns the microphone. */
    fun pauseForCall(paused: Boolean) { micPaused = paused }

    @Volatile private var pendingCall: (() -> Unit)? = null

    /* tests: the next 6 s of what her microphone hears, to files/mic.wav (adb --ez mic_test true) */
    @Volatile private var micTestLeft = 0
    private val micTest = ByteArrayOutputStream()
    fun micTest() { micTest.reset(); micTestLeft = 100 }      // 10 s

    /* tests: a 16 kHz mono WAV as if said right after the wake word, in a Live conversation (adb --es live_wav <path>) */
    fun liveFile(path: String) {
        if (mode != Mode.WAIT || deaf) return
        val b = try { File(path).readBytes() } catch (e: Exception) { Log.w(TAG, "live_wav", e); return }
        if (b.size <= 44) return
        val pcm = ShortArray((b.size - 44) / 2) { i -> ((b[44 + 2 * i].toInt() and 255) or (b[45 + 2 * i].toInt() shl 8)).toShort() }
        startConversation(pcm, SystemClock.uptimeMillis())
    }

    /* tests: a 16 kHz mono WAV file as if it had been said after the wake word (adb --es ask_wav <path>) */
    fun askFile(path: String) {
        if (mode != Mode.WAIT) return
        val b = try { File(path).readBytes() } catch (e: Exception) { Log.w(TAG, "ask_wav", e); return }
        if (b.size <= 44) return
        mode = Mode.BUSY; quiet(true)
        Bus.state(VoiceState.THINKING)
        work.execute { think(b.copyOfRange(44, b.size)) }
    }
    /* the Settings screen: what was said so far is forgotten (Live starts each conversation fresh anyway) */
    fun forget() { brain.forget() }

    fun stopTalking(listenAfter: Boolean = false) {
        speaker.stop()
        player?.flush()
        live?.interruptTurn()
        if (listenAfter && mode == Mode.CONVERSE && live != null) senseHandler.post { if (live != null) turnHeard() }
    }

    private var wakeSpeaker = "User"

    /* tests: speak this (adb --es say "<text>"), with her face */
    fun say(text: String) {
        if (mode != Mode.WAIT) return
        mode = Mode.BUSY; quiet(true)
        Bus.post { it.onReply(Reply("", text, "", "happy", "none", false)) }
        Bus.state(VoiceState.SPEAKING)
        speaker.speak(text) { done(null, null) }
    }

    // ---------------------------------------------------------------- the microphone

    private fun loop() {
        val modelDir = File(getExternalFilesDir(null), "model")
        if (!File(modelDir, "am/final.mdl").exists()) { Bus.state(VoiceState.NO_MODEL); Log.w(TAG, "no wake word model in $modelDir"); return }
        Bus.state(VoiceState.STARTING)
        val model = try { Model(modelDir.absolutePath) } catch (e: Exception) { Log.e(TAG, "model", e); Bus.state(VoiceState.NO_MODEL); return }
        val rec = Recognizer(model, RATE.toFloat(), GRAMMAR)
        rec.setWords(true)                                     // each word's times: where the wake word ended
        var bargeEvalAt = 0L; var bargeActive = false
        var recSamplesFed = 0L
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val gain = Settings.micGain(this)
        val source = when (Settings.micSource(this)) {
            "mic" -> MediaRecorder.AudioSource.MIC
            "camcorder" -> MediaRecorder.AudioSource.CAMCORDER
            "unprocessed" -> MediaRecorder.AudioSource.UNPROCESSED
            "communication" -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            else -> MediaRecorder.AudioSource.VOICE_RECOGNITION
        }
        Log.i(TAG, "mic source ${Settings.micSource(this)} gain $gain")
        val mic = try {
            AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 8))
        } catch (e: SecurityException) { Bus.state(VoiceState.NO_PERMISSION); return }
        if (mic.state != AudioRecord.STATE_INITIALIZED) { Bus.state(VoiceState.NO_PERMISSION); return }
        mic.startRecording()
        Bus.state(if (Settings.key(this).isBlank()) VoiceState.NO_KEY else VoiceState.IDLE)

        val buf = ShortArray(CHUNK)
        val hp = HighPassFilter()
        val preRoll = Array(3) { ShortArray(CHUNK) }
        var preHead = 0; var preCount = 0
        val pcm = ByteArrayOutputStream()
        var startAt = 0L; var lastVoice = 0L; var spoke = false; var lastLevel = 0L
        var hits = 0
        var quietChunks = 0
        var peak = 0f; var peakAt = 0L
        var burst = false; var burstStart = 0L; var burstLoud = 0L; var nextEval = 0L; var burstPeak = 0f    // a sound, for the voiceprint
        var lastVoskText = ""; var lastVoskAt = 0L
        voiceprint.load()
        var micOn = true
        while (running) {
            if (interruptListen) {
                interruptListen = false
                if (mode == Mode.CONVERSE) endConversation()
                else if (mode != Mode.WAIT) { speaker.stop(); mode = Mode.WAIT; quiet(false) }
                listenNow = true
            }
            // the mute button (the mics are cut in hardware) or the screen turned off: not listening at all
                    if (deaf || micPaused) {
                        if (micOn) {
                            micOn = false; mic.stop(); rec.reset(); hits = 0; burst = false
                    if (mode == Mode.CONVERSE) endConversation()
                    if (mode == Mode.TRAIN) cancelTraining()
                    if (mode == Mode.LISTEN) mode = Mode.WAIT
                    Log.i(TAG, if (micPaused) "ears: paused (a test has the microphone)" else if (privacyOn) "ears: muted by the button" else "ears: asleep (screen off)")
                    if (!micPaused) Bus.state(if (privacyOn) VoiceState.MUTED else VoiceState.ASLEEP)
                }
                micReadAt = 0; Thread.sleep(250); continue
            }
            if (!micOn) { micOn = true; mic.startRecording(); Log.i(TAG, "ears: on again"); Bus.state(VoiceState.IDLE); Bus.post { it.onProblem("", "happy") } }
            val n = mic.read(buf, 0, CHUNK)
            if (n <= 0) continue
            micReadAt = SystemClock.uptimeMillis()
            // music playing: her ears take it out (echo cancelling), only while she waits for "hey AT"
            val wantEars = earsWanted && mode == Mode.WAIT
            if (wantEars && musicEars == null) Capture.projection?.let { p -> musicEars = MusicEars(p).takeIf { it.start() } }
            if (!wantEars && musicEars != null && mode == Mode.WAIT) { musicEars?.drain(); musicEars = null }
            musicEars?.let { me -> me.process(buf, n, clean); System.arraycopy(clean, 0, buf, 0, n) }
            // the Echo's microphone comes in very quiet on this Android (speech near it peaks around -30 dBFS): louder,
            // and strip <100 Hz fan/table rumble before wake-word RMS & Gemini speech encoding
            if (gain != 1f) for (i in 0 until n) buf[i] = (buf[i] * gain).coerceIn(-32768f, 32767f).toInt().toShort()
            hp.process(buf, n)
            for (i in 0 until n) ring[((total + i) % RING).toInt()] = buf[i]
            total += n
            var sum = 0.0
            for (i in 0 until n) sum += buf[i].toDouble() * buf[i]
            val rms = sqrt(sum / n).toFloat()
            val now = SystemClock.uptimeMillis()
            if (mode == Mode.TRAIN) { train(rms, now); continue }
            if (micTestLeft > 0) {
                for (i in 0 until n) { micTest.write(buf[i].toInt() and 255); micTest.write(buf[i].toInt() shr 8 and 255) }
                if (--micTestLeft == 0) {
                    File(getExternalFilesDir(null), "mic.wav").writeBytes(Brain.wav(micTest.toByteArray()))
                    Log.i(TAG, "mic test saved")
                }
            }
            // what she hears, in the log every 3 s (adb logcat -s AT): the loudest 100 ms, the room's noise
            peak = maxOf(peak, rms)
            if (now - peakAt > 3000) { Log.d(TAG, "mic peak %.0f floor %.0f mode %s".format(peak, floor, mode)); peak = 0f; peakAt = now }
            if (ducked && now > duckUntil) unduck()
            when (mode) {
                Mode.WAIT -> {
                    floor = floor * 0.97f + minOf(rms, floor * 3f) * 0.03f
                    // (no more lowering the music on any loud sound: it pumped. The music only pauses once "hey AT" is heard.)
                    if (rms > maxOf(floor * 12f, 14000f) && !audio.isMusicActive && now - startledAt > 20_000) {
                        startledAt = now; Bus.post { it.onFace("shocked", "none") }
                    }
                    var woke = listenNow
                    // a quiet room: Vosk rests (1 s of quiet after sound, then nothing fed until a sound; pre-rolls 300 ms so "Hey" isn't clipped)
                    val wasQuiet = quietChunks >= 10
                    quietChunks = if (rms < floor * 1.45f + 40f) quietChunks + 1 else 0
                    if (quietChunks == 10) { rec.reset(); hits = 0 }
                    var commandFrom = -1L        // the wake word ended inside a sentence: the rest of it is the request
                    if (!woke && quietChunks < 10) {
                        if (wasQuiet && preCount > 0) {
                            val startIdx = (preHead - preCount + preRoll.size) % preRoll.size
                            for (k in 0 until preCount) {
                                val cIdx = (startIdx + k) % preRoll.size
                                rec.acceptWaveForm(preRoll[cIdx], CHUNK)
                                recSamplesFed += CHUNK
                            }
                        }
                        val final = rec.acceptWaveForm(buf, n)
                        recSamplesFed += n
                        val json = JSONObject(if (final) rec.result else rec.partialResult)
                        val text = json.optString("text", json.optString("partial", ""))
                        if (text.isNotBlank() && text != "[unk]") { lastVoskText = text; lastVoskAt = now }
                        if (final && text.isNotBlank()) Log.d(TAG, "heard: $text")
                        if (audio.isMusicActive && heyFocus == null && now - heyAt > 5000 && (text.startsWith("hey") || text.startsWith("hi ") || text.startsWith("okay"))) {
                            heyAt = now
                            val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build()
                            heyFocus = f; audio.requestAudioFocus(f)
                            senseHandler.postDelayed({ if (heyFocus === f) { audio.abandonAudioFocusRequest(f); heyFocus = null } }, 2000)
                        }
                        if (isWake(text)) hits++ else if (!text.contains("[unk]") || quietChunks >= 2) hits = 0
                        val rawWoke = hits >= 1 && (final || (hits >= 2 && rms > maxOf(floor * 2.0f, 180f)))
                        val words = json.optJSONArray("result")
                        if (rawWoke && final && !wakeConfidenceOk(words)) {
                            Log.d(TAG, "wake rejected low conf: $text")
                            hits = 0
                        } else if (rawWoke) {
                            woke = true
                            // Measure exact tail samples still after the wake word (using cumulative recSamplesFed)
                            if (words != null) for (k in words.length() - 1 downTo 0) {
                                val w = words.getJSONObject(k)
                                if (w.optString("word") in WAKE_ENDS) {
                                    val tail = (recSamplesFed - (w.optDouble("end") * RATE).toLong()).coerceIn(0L, 4L * RATE)
                                    commandFrom = (total - tail).coerceAtLeast(0L)
                                    break
                                }
                            }
                            rec.reset()
                            Log.i(TAG, "woke: general model ($text)" + if (commandFrom >= 0) ", ${(total - commandFrom) * 1000 / RATE} ms after it kept" else "")
                        }
                    }
                    System.arraycopy(buf, 0, preRoll[preHead], 0, n)
                    preHead = (preHead + 1) % preRoll.size
                    if (preCount < preRoll.size) preCount++
                    var matchedOwner: Boolean? = null
                    // the trained wake word: every 0.2 s of a sound (up to 3 s), its last 2 s against her takes of "hey AT"
                    if (voiceprint.ready) {
                        val loud = rms > maxOf(floor * 1.9f, 160f)
                        if (!burst && loud) { burst = true; burstStart = total - n - CHUNK; burstLoud = now; nextEval = now + 300; burstPeak = rms }
                        if (burst) {
                            burstPeak = maxOf(burstPeak, rms)
                            if (loud) burstLoud = now
                            if (!woke && now >= nextEval) {
                                nextEval = now + 200
                                val from = maxOf(burstStart, total - 2 * RATE)
                                val seg = ringCopy(from, total)
                                val m = voiceprint.match(seg, 0, seg.size)
                                val recentVosk = if (now - lastVoskAt < 1800L) lastVoskText else ""
                                if (m != null && voiceprintWakeAllowed(m.score, voiceprint.threshold, burstPeak, floor, recentVosk)) {
                                    woke = true; matchedOwner = true; commandFrom = from + m.endSample; burst = false
                                    Log.i(TAG, "woke: voiceprint %.2f (peak %.0f floor %.0f vosk='%s')".format(m.score, burstPeak, floor, recentVosk))
                                }
                            }
                            if (now - burstLoud > 400 || total - burstStart > 3 * RATE) burst = false
                        }
                        if (woke && matchedOwner == null) {
                            val from = maxOf(total - 2 * RATE, 0L)
                            val seg = ringCopy(from, total)
                            matchedOwner = voiceprint.match(seg, 0, seg.size) != null
                        }
                    }
                    wakeSpeaker = when {
                        matchedOwner == true -> Settings.ownerName(this).ifBlank { "Owner" }
                        matchedOwner == false -> "Guest"
                        else -> Settings.ownerName(this).ifBlank { "User" }
                    }
                    if (woke) {
                        listenNow = false; hits = 0; burst = false
                        // what her music ears still held back (the last ~0.6 s, as heard): into the ring now, so
                        // nothing said right after "hey AT" is lost
                        musicEars?.let { me -> val back = me.drain(); musicEars = null
                            for (s in back) { ring[(total % RING).toInt()] = (s * gain).coerceIn(-32768f, 32767f).toInt().toShort(); total++ } }
                        heyFocus?.let { audio.abandonAudioFocusRequest(it) }; heyFocus = null
                        if (Clockwork.ringing != null) Clockwork.silence()     // (she can still snooze it)
                        Clockwork.acknowledge()
                        val seed = if (commandFrom in 0 until total) ringCopy(commandFrom, total) else null
                        if (Settings.key(this).isBlank()) { Bus.state(VoiceState.NO_KEY); Bus.post { it.onProblem("Set my Gemini key first", "confused") }; continue }
                        if (Settings.useLive(this)) {                 // a conversation with Gemini Live: her natural voice
                            bargeActive = false; bargeEvalAt = 0L
                            startConversation(seed, now)
                            continue
                        }
                        mode = Mode.LISTEN; pcm.reset(); startAt = now; lastVoice = now; spoke = false
                        if (commandFrom in 0 until total) {          // said in the same breath: what came after "hey AT" is kept
                            val rest = ringCopy(commandFrom, total)
                            for (s in rest) { pcm.write(s.toInt() and 255); pcm.write(s.toInt() shr 8 and 255) }
                            var k = 0                                  // was there speech in it (not just the pause)?
                            while (k + CHUNK <= rest.size && !spoke) {
                                var e = 0.0
                                for (q in k until k + CHUNK) e += rest[q].toDouble() * rest[q]
                                if (sqrt(e / CHUNK) > maxOf(floor * 2.5f, 250f)) spoke = true
                                k += CHUNK
                            }
                        }
                        quiet(true); chirp()
                        Bus.state(VoiceState.LISTENING)
                    }
                }
                Mode.LISTEN -> {
                    for (i in 0 until n) { pcm.write(buf[i].toInt() and 255); pcm.write(buf[i].toInt() shr 8 and 255) }
                    if (rms > maxOf(floor * 2.5f, 250f)) { lastVoice = now; spoke = true }
                    if (now - lastLevel > 60) { lastLevel = now; val l = (rms / 3000f).coerceIn(0f, 1f); Bus.level(l) }
                    val waitMs = Settings.speechWaitMs(this).toLong()
                    val done = (spoke && now - lastVoice > waitMs) || (!spoke && now - startAt > 6500) || now - startAt > 18000
                    if (done) {
                        if (!spoke) { mode = Mode.WAIT; quiet(false); Bus.state(VoiceState.IDLE); Bus.post { it.onProblem("", "curious") }; continue }
                        mode = Mode.BUSY
                        Bus.state(VoiceState.THINKING)
                        val audio = pcm.toByteArray()
                        work.execute { think(audio) }
                    }
                }
                Mode.CONVERSE -> {
                    val b = converse(buf, n, rms, now, bargeActive, bargeEvalAt)
                    bargeActive = b.first; bargeEvalAt = b.second
                }
                Mode.BUSY, Mode.TRAIN -> {}         // thinking or speaking: not listening for the wake word
            }
        }
        mic.stop(); mic.release()
        rec.close(); model.close()
    }

    // ---------------------------------------------------------------- a conversation with Gemini Live

    @Volatile private var live: Live? = null
    private var player: LivePlayer? = null
    @Volatile private var cAwait = false            // her turn: the user's audio is not sent meanwhile (her own voice)
    @Volatile private var cEnd = false              // end_conversation was called: close after this reply
    @Volatile private var cAudio = false            // any of her voice this turn
    @Volatile private var cAskedQuestion = false    // true when her last reply asked the user a question
    @Volatile private var cSilentDrop = false       // end_conversation(silent=true): side-talk rejected quietly
    private var cLoud = 0; private var cQuietUntil = 0L
    private var cSpoke = false; private var cLastVoice = 0L; private var cFirstVoiceAt = 0L; private var cSpeechWait = 1600L; private var cUntil = 0L; private var cDeadline = 0L; private var cLevelAt = 0L
    private val cTurn = ByteArrayOutputStream()     // this turn's audio, for the old way if Live fails

    @Volatile private var liveReady = false
    @Volatile private var cOld = false               // Live failed to start: the rest of this turn the old way
    private var cStarted = 0L
    @Volatile private var pendingActivity: String? = null

    private fun startConversation(seed: ShortArray?, now: Long) {
        mode = Mode.BUSY                       // (CONVERSE once the session exists: the ears would end it meanwhile)
        cAwait = false; cEnd = false; cAudio = false; cAskedQuestion = false; cSilentDrop = false; cSpoke = false; cLastVoice = now; cFirstVoiceAt = 0L; cSpeechWait = Settings.speechWaitMs(this).toLong(); cUntil = now + 8500; cTurn.reset()
        pendingActivity = null
        sessionTurns.clear(); curTurnHeard = ""; curTurnSaid = ""
        liveReady = false; cOld = false; cStarted = now
        cLoud = 0; cQuietUntil = if (audio.isMusicActive || ducked) now + 700 else 0L
        quiet(true); chirp()
        Bus.state(VoiceState.LISTENING)
        if (player == null) player = LivePlayer(
            onLevel = { lv -> Bus.level(lv) },
            onStart = { Bus.state(VoiceState.SPEAKING); Bus.post { it.onTalking(true) } },
            onDrained = { turnHeard() })
        val l = Live(Settings.key(this), Settings.liveModel(this), Settings.liveVoice(this), liveInstructions(), Live.tools(Settings.theme(this) != "kids"), liveListener, manualTurns = true)
        player?.pitch = Settings.voicePitch(this)
        live = l
        mode = Mode.CONVERSE
        l.start(); l.activityStart()
        if (seed != null && seed.isNotEmpty()) {
            l.audio(seed, seed.size); for (s in seed) { cTurn.write(s.toInt() and 255); cTurn.write(s.toInt() shr 8 and 255) }
            var k = 0
            while (k + CHUNK <= seed.size && !cSpoke) {
                var e = 0.0
                for (q in k until k + CHUNK) e += seed[q].toDouble() * seed[q]
                if (sqrt(e / CHUNK) > maxOf(floor * 2.5f, 250f)) { cSpoke = true; cFirstVoiceAt = now; cLastVoice = now }
                k += CHUNK
            }
        }
        Log.i(TAG, "live: conversation started (${seed?.size ?: 0} samples kept, speech in them: $cSpoke)")
    }

    /* the microphone during a conversation: to Live while it is the user's turn; the end of their speech, or of the
     * conversation when they say nothing for ~7.5 s */
    private fun converse(buf: ShortArray, n: Int, rms: Float, now: Long, bargeActive0: Boolean, bargeEval0: Long): Pair<Boolean, Long> {
        var bargeActive = bargeActive0
        var bargeEvalAt = bargeEval0
        if (cOld) {                                               // Live is not there: this turn is heard the old way
            for (i in 0 until n) { cTurn.write(buf[i].toInt() and 255); cTurn.write(buf[i].toInt() shr 8 and 255) }
            if (rms > maxOf(floor * 2.5f, 250f)) { if (!cSpoke) cFirstVoiceAt = now; cSpoke = true; cLastVoice = now }
            if ((cSpoke && now - cLastVoice > cSpeechWait) || now - cStarted > 18000) { cOld = false; if (cSpoke) fallback() else endConversation() }
            else if (!cSpoke && now > cUntil) { cOld = false; endConversation() }
            return bargeActive to bargeEvalAt
        }
        val l = live ?: run { endConversation(); return false to 0L }
        if (!liveReady && now - cStarted > 6000) {                // the session never came up
            Log.w(TAG, "live: no session in 6 s, the old way")
            l.close(); live = null; cOld = true
            return bargeActive to bargeEvalAt
        }
        if (cAwait) {
            // Crash-free pure-Kotlin wake-word voiceprint barge-in while she talks
            if (cAudio && player?.speaking == true && voiceprint.ready && !audio.isMusicActive && !deaf) {
                val loud = rms > maxOf(floor * 4.0f, 2800f)
                if (loud && !bargeActive) { bargeActive = true; bargeEvalAt = now + 280L }
                if (bargeActive && now >= bargeEvalAt) {
                    bargeEvalAt = now + 240L
                    val from = maxOf(total - 2 * RATE, 0L)
                    val seg = ringCopy(from, total)
                    if (voiceprint.match(seg, 0, seg.size) != null) {
                        Log.i(TAG, "barge-in voiceprint wake")
                        live?.interruptTurn(); player?.flush(); chirp(); cEnd = false; turnHeard()
                        return false to 0L
                    }
                    if (!loud) bargeActive = false
                }
            } else bargeActive = false
            if (!cAudio && now > cDeadline) {                    // no answer: the old way with what was said
                Log.w(TAG, "live: no answer, the old way")
                l.close(); live = null
                fallback()
            }
            return bargeActive to bargeEvalAt
        }
        bargeActive = false
        l.audio(buf, n)
        for (i in 0 until n) { cTurn.write(buf[i].toInt() and 255); cTurn.write(buf[i].toInt() shr 8 and 255) }
        if (now < cQuietUntil) { if (rms < 4000f) floor = floor * 0.85f + minOf(rms, floor * 2f) * 0.15f }     // speaker/music tail settling: adapt floor safely
        else if (rms > maxOf(floor * 2.15f, 220f)) {
            if (cLoud == 0 && !cSpoke) cFirstVoiceAt = now
            cLoud++
            if (cLoud >= 2 || cSpoke) {
                cSpoke = true; cLastVoice = now
            }
        } else if (cLoud > 0) cLoud--
        if (now - cLevelAt > 60) { cLevelAt = now; val lv = (rms / 3000f).coerceIn(0f, 1f); Bus.level(lv) }
        val graceWait = if (cSpoke && cLastVoice - cFirstVoiceAt < 700L) maxOf(cSpeechWait, 1800L) else cSpeechWait
        if (cSpoke && now - cLastVoice > graceWait) {
            if (cQuietUntil > 0L && now - cQuietUntil < 1500L && cLastVoice - cFirstVoiceAt < 180L) {
                // Ignore brief speaker-tail echo bursts right after AT spoke; keep real short user questions!
                cSpoke = false; cLoud = 0; cFirstVoiceAt = 0L; cTurn.reset()
                return bargeActive to bargeEvalAt
            }
            Log.i(TAG, "live: end of the user's speech (${now - cLastVoice} ms)")
            cAskedQuestion = false
            l.endOfSpeech()
            cAwait = true; cDeadline = now + 9000
            Bus.state(VoiceState.THINKING)
        } else if (!cSpoke && now > cUntil) endConversation()
        return bargeActive to bargeEvalAt
    }

    /* all of her reply has been heard: follow-up only when allowed (Smart: only after questions), or end */
    private fun turnHeard() {
        Bus.post { it.onTalking(false) }
        val fMode = Settings.followUpMode(this)
        val wantFollow = shouldContinueFollowUp(fMode, cAskedQuestion)
        val reopenOnClose = !cEnd && wantFollow && cAskedQuestion && live == null
        if (reopenOnClose) {
            Log.i(TAG, "live: question asked before socket closed, reopening mic cleanly")
            endConversation()
            listenNow = true
            return
        }
        if (cEnd || live == null || !wantFollow) { endConversation(); return }
        val now = SystemClock.uptimeMillis()
        val waitWin = if (cAskedQuestion) 14_000L else 8_500L
        cAwait = false; cAudio = false; cSpoke = false; cLoud = 0; cFirstVoiceAt = 0L
        cSpeechWait = Settings.speechWaitMs(this).toLong()
        cLastVoice = now; cQuietUntil = now + 380L; cUntil = now + waitWin; cTurn.reset()
        live?.activityStart()
        Bus.state(VoiceState.LISTENING)
    }

    private val sessionTurns = ArrayList<Pair<String, String>>()
    private var curTurnHeard = ""
    private var curTurnSaid = ""

    private fun endConversation() {
        Log.i(TAG, "live: conversation ends (spoke $cSpoke, waiting $cAwait, her voice $cAudio)")
        live?.close(); live = null
        player?.flush()
        stopLooking()
        val copy = if (MemoryEngine.shouldExtract(sessionTurns)) sessionTurns.toList() else emptyList()
        sessionTurns.clear(); curTurnHeard = ""; curTurnSaid = ""
        if (copy.isNotEmpty()) MemoryEngine.extractAsync(this, copy)
        if (mode == Mode.CONVERSE) { mode = Mode.WAIT; quiet(false); Bus.state(VoiceState.IDLE); sayLater() }
        pendingActivity?.let { act -> pendingActivity = null; senseHandler.post { Bus.post { it.onActivity(act) } } }
    }

    /* Live failed before she said anything: this turn's audio the old way (Gemini REST) */
    private fun fallback() {
        val audioBytes = cTurn.toByteArray()
        if (audioBytes.size < RATE / 2) { endConversation(); return }
        mode = Mode.BUSY
        Bus.state(VoiceState.THINKING)
        work.execute { think(audioBytes) }
    }

    private val liveListener = object : Live.Listener {
        override fun onReady() { liveReady = true; Log.i(TAG, "live: ready") }
        override fun onHeard(text: String) { curTurnHeard = text; Bus.post { it.onWords(text, null) } }
        override fun onSaid(text: String) { curTurnSaid = text; Bus.said = text; Bus.post { it.onWords(null, text) } }
        override fun onAudio(pcm: ShortArray) { cAwait = true; cAudio = true; player?.feed(pcm) }
        override fun onInterrupted() { curTurnHeard = ""; curTurnSaid = ""; player?.flush() }
        override fun onTurnComplete() {
            if (cSilentDrop) {
                Log.i(TAG, "live: silent side-talk drop")
                cSilentDrop = false; cAskedQuestion = false; cEnd = true
                curTurnHeard = ""; curTurnSaid = ""
                endConversation()
                return
            }
            if (curTurnHeard.isNotBlank() && curTurnSaid.isNotBlank()) {
                sessionTurns += curTurnHeard to curTurnSaid
            }
            val asked = curTurnSaid.isNotBlank() && looksLikeQuestion(curTurnSaid)
            cAskedQuestion = asked
            if (asked && cEnd && pendingMusic == null && pendingCall == null && pendingActivity == null) {
                cEnd = false
            }
            curTurnHeard = ""; curTurnSaid = ""
            if (cAudio) player?.finish() else turnHeard()
        }
        override fun onClosed(error: String?) {
            Log.w(TAG, "live: closed ${error ?: "ok"}")
            if (live == null) return
            live = null
            if (error != null && !cAudio && mode == Mode.CONVERSE) { if (cAwait) fallback() else cOld = true }   // (still talking: heard to the end first)
            else if (!(player?.speaking ?: false)) {
                if (!cSilentDrop && cAskedQuestion && !cEnd && shouldContinueFollowUp(Settings.followUpMode(this@VoiceService), true)) {
                    endConversation(); listenNow = true
                } else endConversation()
            } else if (!cAskedQuestion || cSilentDrop) cEnd = true
        }
        override fun onTool(name: String, args: JSONObject): JSONObject = tool(name, args)
    }

    /* what the model asked her to do (on the WebSocket's thread: quick, or waits a little for what it needs) */
    private fun tool(name: String, a: JSONObject): JSONObject {
        val ok = JSONObject().put("result", "ok")
        fun err(s: String) = JSONObject().put("error", s)
        Log.i(TAG, "live tool: $name $a")
        Clockwork.acknowledge()
        val h24 = android.text.format.DateFormat.is24HourFormat(this)
        return when (name) {
            "set_face" -> { val e = a.optString("emotion", "happy"); val g = a.optString("gesture", "none"); Bus.post { it.onFace(e, g) }; ok }
            "set_timer" -> { val s = a.optInt("seconds"); if (s > 0) { Clockwork.addTimer(this, s, a.optString("label")); ok } else err("no length") }
            "timer_change" -> {
                val w = a.optString("which")
                val t = when (a.optString("action")) {
                    "add_time" -> Clockwork.addTime(this, a.optInt("seconds", 60), w)
                    "pause" -> Clockwork.pause(this, w)
                    else -> Clockwork.resume(this, w)
                }
                if (t != null) ok else err("no such timer")
            }
            "set_alarm" -> Clockwork.addAlarm(this, a.optString("time"), a.optString("label"), Clockwork.parseRepeat(a.optString("repeat")))
                ?.let { JSONObject().put("result", "set").put("repeats", if (it.repeat != 0) Clockwork.repeatName(it.repeat) else "once") } ?: err("bad time")
            "set_reminder" -> Clockwork.addReminder(this, a.optString("text"), a.optString("time").ifBlank { null }, a.optInt("in_minutes"),
                Clockwork.parseRepeat(a.optString("repeat")), a.optString("date").ifBlank { null })?.let { ok } ?: err("say when: a time or minutes from now")
            "list_alarms" -> { card(Card("Timers, alarms and reminders", Clockwork.lines(this, h24))); JSONObject().put("items", Clockwork.describe(this)) }
            "cancel" -> { cEnd = true; JSONObject().put("cancelled", Clockwork.cancel(this, a.optString("what"), a.optString("which"))) }
            "snooze" -> Clockwork.snooze(this, a.optInt("minutes", 9).takeIf { it > 0 } ?: 9)?.let { cEnd = true; ok } ?: err("nothing to snooze")
            "stop_ringing" -> when {
                Clockwork.ringing != null -> { cEnd = true; Clockwork.stopRinging(); ok }
                // nothing rings: "stop the timer" meant the one running
                Clockwork.list(this).any { it.timer } -> { cEnd = true; JSONObject().put("result", "nothing was ringing; cancelled the running timer").put("cancelled", Clockwork.cancel(this, "timers")) }
                else -> err("nothing is ringing or running")
            }
            "get_weather" -> {
                val r = Weather.report(this)
                if (!r.has("error")) {
                    val n = r.optJSONObject("now") ?: JSONObject()
                    val t = r.optJSONObject("today") ?: JSONObject()
                    card(Card("Weather", Weather.line(r), smart = SmartKind.Weather(
                        place = r.optString("place", "Here"),
                        nowTemp = n.optInt("temp_c", 0),
                        nowSky = n.optString("sky", ""),
                        lowC = t.optInt("low_c", 0),
                        highC = t.optInt("high_c", 0),
                        rainPct = t.optInt("rain_chance_percent", 0),
                        windKmh = n.optInt("wind_kmh", 0),
                        summaryLine = Weather.line(r),
                    )))
                }
                r
            }
            "show_image" -> showImage(a.optString("topic"), a.optString("kind"))
            "web_search" -> webSearch(a.optString("query"), a.optString("kind", "general"))
            "look" -> look(a.optInt("seconds", 20), a.optString("mode", "live"))
            "stop_looking" -> { stopLooking(); card(null); ok }
            "remember" -> { Notes.remember(this, a.optString("fact")); ok }
            "forget_fact" -> JSONObject().put("forgotten", Notes.forget(this, a.optString("about")))
            "list_edit" -> listEdit(a.optString("action"), a.optString("list").ifBlank { "shopping" }, a.optString("items"))
            "play_music" -> JSONObject().put("result", playMusic(a.optString("query"), a.optString("app", "youtube_music")))
            "media" -> { cEnd = true; media(a.optString("action")); ok }
            "set_volume" -> { cEnd = true; volume(a.optInt("level", -1)); ok }
            "set_brightness" -> { cEnd = true; brightness(a.optInt("level", -2)) }
            "sleep_sounds" -> {
                cEnd = true
                val k = a.optString("kind", "rain")
                if (k == "stop") Noise.stop() else { pendingMusic = { Noise.play(k, a.optInt("minutes", 60).takeIf { it > 0 } ?: 60) }; Bus.post { it.onFace("sleepy", "none") } }
                ok
            }
            "focus_timer" -> {
                val m = a.optInt("minutes", 25).takeIf { it > 0 } ?: 25; val br = a.optInt("break_minutes", 5).takeIf { it > 0 } ?: 5
                Clockwork.addTimer(this, m * 60, "Focus")
                Clockwork.addReminder(this, "Focus time is over! Take a $br minute break.", null, m)
                Clockwork.addReminder(this, "Break is over, back to work!", null, m + br)
                Bus.post { it.onFace("determined", "fist_pump") }; ok
            }
            "rock_paper_scissors" -> {
                val hand = listOf("rock", "paper", "scissors").random()
                Bus.post { it.onFace("mischievous", hand) }
                JSONObject().put("your_hand", hand)
            }
            "do_activity" -> {
                if (Settings.theme(this) != "kids") err("Modern studio mode does not use screen play activities")
                else { val n = a.optString("activity"); if (Activity.resolve(n) == null) err("no such activity") else { cEnd = true; pendingActivity = n; ok } }
            }
            "party_mode" -> { cEnd = true; Bus.party = a.optBoolean("on", true); ok }
            "open_app" -> { cEnd = true; JSONObject().put("result", Apps.open(this, a.optString("name"))) }
            "go_home" -> { cEnd = true; startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)); ok }
            "home_control" -> SmartHome.control(this, a.optString("device"), a.optString("action"), a.optInt("value", -1))
            "get_home_state" -> {
                val q = a.optString("device")
                val res = SmartHome.getStateSummary(this, q)
                if (q.isBlank() && !res.has("error")) {
                    val (list, _) = SmartHome.fetchStates(Settings.haUrl(this), Settings.haToken(this))
                    if (list.isNotEmpty()) card(Card("Smart Home", smart = SmartKind.HomeControls(list.take(6))))
                }
                res
            }
            "show_quiz" -> {
                val optsArr = a.optJSONArray("options") ?: org.json.JSONArray()
                val opts = (0 until minOf(4, optsArr.length())).map { optsArr.optString(it) }
                if (opts.size < 2) err("need at least 2 options")
                else {
                    val q = a.optString("question")
                    val ans = a.optInt("answer_index", 0).coerceIn(0, opts.lastIndex)
                    card(Card("Quiz", smart = SmartKind.Quiz(q, opts, ans)))
                    ok
                }
            }
            "play_game" -> {
                val g = a.optString("game", "tic_tac_toe")
                Bus.post { it.onGame(g) }
                cEnd = true
                ok
            }
            "make_move" -> {
                val mv = a.optString("move")
                Bus.post { it.onGameMove(mv) }
                ok
            }
            "run_routine" -> {
                cEnd = true
                Routines.run(this, a.optString("name")) { kind, mins ->
                    pendingMusic = { Noise.play(kind, mins) }
                }
            }
            "get_schedule" -> {
                val res = PersonalBridge.getSchedule(this, a.optInt("days_ahead", 2))
                val ev = res.optJSONArray("events")
                val lines = if (ev == null || ev.length() == 0) "No upcoming events." else (0 until ev.length()).joinToString("\n") { "\u2022 ${ev.getString(it)}" }
                card(Card("Schedule", lines, null, 35_000))
                res
            }
            "send_alert" -> PersonalBridge.sendAlert(this, a.optString("to"), a.optString("message"))
            "call_person" -> {
                val query = a.optString("name")
                val wantVid = a.optBoolean("video", false)
                val c = CallBook.find(this, query)
                when {
                    !CallBook.hasSipAccount(this) -> err("Echo SIP account is not set up in Settings -> Calls yet")
                    !CallManager.regOk -> err("SIP calling is not connected yet (${CallManager.regState})")
                    c == null -> err("no matching contact saved in Settings -> Calls")
                    else -> {
                        cEnd = true
                        pendingCall = { CallManager.startOutgoing(this, c, video = wantVid) }
                        JSONObject().put("result", (if (wantVid) "video calling " else "calling ") + "${c.name} right after you finish speaking")
                    }
                }
            }
            "answer_call" -> {
                val inc = CallManager.incoming
                if (inc == null) err("no incoming call")
                else {
                    val wantVid = a.optBoolean("video", inc.isVideo)
                    cEnd = true; pendingCall = { CallManager.answerIncoming(this, video = wantVid) }; ok
                }
            }
            "end_call" -> { CallManager.endCall(); ok }
            "end_conversation" -> {
                val silent = a.optBoolean("silent", false)
                if (silent) {
                    cSilentDrop = true; cEnd = true; cAskedQuestion = false
                    live?.interruptTurn(); player?.flush()
                    Bus.post { it.onWords(null, null) }
                } else if (!looksLikeQuestion(curTurnSaid)) {
                    cEnd = true
                }
                ok
            }
            else -> err("unknown tool")
        }
    }

    private fun card(c: Card?) { Bus.post { it.onCard(c) } }

    /* a picture on the card: waits up to 4 s for it (else it comes when it comes) */
    private fun showImage(topic: String, kind: String = ""): JSONObject {
        if (topic.isBlank()) return JSONObject().put("error", "show what?")
        val got = java.util.concurrent.CountDownLatch(1)
        var found: Card? = null
        Thread({ found = Pictures.find(topic, kind); found?.let { card(it) }; got.countDown() }, "at-picture").start()
        got.await(4, java.util.concurrent.TimeUnit.SECONDS)
        return when {
            found != null -> JSONObject().put("result", "showing a picture of ${found!!.title}").put("about", found!!.body)
            got.count == 0L -> JSONObject().put("error", "no clear matching picture found for $topic")
            else -> JSONObject().put("result", "the picture is loading, it will appear in a moment")
        }
    }

    private fun webSearch(query: String, kind: String = "general"): JSONObject {
        if (query.isBlank()) return JSONObject().put("error", "search for what?")
        val got = java.util.concurrent.CountDownLatch(1)
        var res: WebSearch.Result? = null
        Thread({ res = WebSearch.search(query, kind); got.countDown() }, "at-websearch").start()
        got.await(6, java.util.concurrent.TimeUnit.SECONDS)
        val r = res ?: return JSONObject().put("error", "search timed out")
        if (r.items.isEmpty()) return JSONObject().put("error", "no live results found right now")
        val body = r.items.take(4).joinToString("\n") { "\u2022 $it" }
        card(Card(r.title, body, null, 35_000))
        return JSONObject().put("title", r.title).put("results", org.json.JSONArray(r.items)).put("summary", r.summary)
    }

    fun setCameraPreview(surface: android.view.Surface?) {
        eye.setPreviewSurface(surface)
    }

    fun stopCamera(waitMs: Long = 0L) {
        stopLooking(waitMs)
        card(null)
    }

    /* her camera: open until the conversation ends, smooth hardware preview on screen + JPEG every 700 ms to Live */
    private val eye by lazy { Eye(this) }
    private fun look(seconds: Int = 20, mode: String = "live"): JSONObject {
        if (!eye.allowed()) return JSONObject().put("error", "the camera is not allowed yet: the user must allow it on the screen")
        if (mode == "read") {
            val snap = eye.snapHighRes() ?: return JSONObject().put("error", "the camera could not take a photo right now")
            if (isDark(snap)) return JSONObject().put("result", "the picture is black: the camera shutter on top of the Echo is probably closed, ask the user to slide it open")
            live?.image(snap)
            val bmp = android.graphics.BitmapFactory.decodeByteArray(snap, 0, snap.size)
            card(Card("Snapshot", "Reading...", bmp, 20_000))
            return JSONObject().put("result", "captured one sharp 720p frame and closed the camera; inspect the latest image and answer accurately")
        }
        val holdMs = seconds.coerceIn(10, 60) * 1000L
        val got = java.util.concurrent.CountDownLatch(1)
        var first: ByteArray? = null
        Bus.camera = true
        lookUntil = SystemClock.uptimeMillis() + holdMs
        Bus.post { it.onCamera(true) }
        card(Card("What I see", "", null, holdMs))
        eye.start(frame = { jpeg -> live?.image(jpeg) }, first = { b -> first = b; got.countDown() }, preview = Bus.cameraSurface)
        got.await(3, java.util.concurrent.TimeUnit.SECONDS)
        val b = first ?: run { stopLooking(); card(null); return JSONObject().put("error", "the camera did not give a picture") }
        val dark = isDark(b)
        return if (dark) JSONObject().put("result", "the picture is black: the camera shutter on top of the Echo is probably closed, ask the user to slide it open")
               else JSONObject().put("result", "you are looking through your camera now; the latest image is what you see")
    }
    @Volatile private var lookUntil = 0L
    private fun isDark(jpeg: ByteArray): Boolean {
        val bmp = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return false
        var sum = 0L; var n = 0
        for (y in 0 until bmp.height step 4) for (x in 0 until bmp.width step 4) { val p = bmp.getPixel(x, y); sum += ((p shr 16 and 255) + (p shr 8 and 255) + (p and 255)) / 3; n++ }
        return n > 0 && sum / n < 12
    }
    private fun stopLooking(waitMs: Long = 0L) {
        if (eye.busy || Bus.camera) {
            if (waitMs > 0L) eye.stopAndWait(waitMs) else eye.stop()
            Bus.camera = false
            Bus.post { it.onCamera(false) }
            Log.i(TAG, "eye: off")
        }
    }

    private fun listEdit(action: String, list: String, items: String): JSONObject {
        when (action) {
            "add" -> Notes.add(this, list, items.split(',', '\n').map { it.trim() })
            "remove" -> if (!Notes.remove(this, list, items)) return JSONObject().put("error", "not on the list")
            "clear" -> Notes.clear(this, list)
        }
        val now = Notes.items(this, list)
        card(Card(Notes.title(list), if (now.isEmpty()) "Empty" else now.joinToString("\n") { "\u2022 $it" }, smart = SmartKind.Checklist(list, now)))
        return JSONObject().put("list", Notes.title(list)).put("items", org.json.JSONArray(now))
    }

    // ---------------------------------------------------------------- reminders and the morning

    /* a reminder is due: a chime, the card, and she says it (after the conversation, if one is going on) */
    private fun remind(it: Clockwork.Item, again: Boolean) {
        val text = (if (again) "Just reminding you again: " else "Reminder: ") + it.label
        Bus.reminderActiveUntil = SystemClock.uptimeMillis() + 25_000L
        card(Card("\uD83D\uDD14 Reminder", it.label, null, 120_000))
        sayWhenFree(text, "excited")
    }

    /* the morning alarm stopped: the time, the weather, the day's alarms and reminders */
    private fun briefing() {
        work.execute {
            val cal = java.util.Calendar.getInstance()
            val time = android.text.format.DateFormat.format(if (android.text.format.DateFormat.is24HourFormat(this)) "HH:mm" else "h:mm a", cal).toString()
            val w = Weather.report(this)
            val today = Clockwork.list(this).filter { !it.timer && it.at - System.currentTimeMillis() < 16 * 3600_000L }
            val sb = StringBuilder("Good morning! It's $time.")
            if (!w.has("error")) {
                val n = w.getJSONObject("now"); val t = w.getJSONObject("today")
                sb.append(" In ${w.optString("place")} it's ${n.getInt("temp_c")} degrees and ${n.getString("sky")}, ${t.getInt("low_c")} to ${t.getInt("high_c")} today.")
                if (t.getInt("rain_chance_percent") >= 40) sb.append(" Take an umbrella, there's a ${t.getInt("rain_chance_percent")} percent chance of rain.")
                card(Card("Good morning", Weather.line(w)))
            }
            if (today.isNotEmpty()) sb.append(" You have ${today.size} ${if (today.size == 1) "thing" else "things"} set for today.")
            sb.append(" Have a lovely day!")
            sayWhenFree(sb.toString(), "happy")
        }
    }

    private val later = ArrayDeque<Pair<String, String>>()
    private fun sayWhenFree(text: String, emotion: String) {
        if (mode == Mode.WAIT) {
            chirp()
            mode = Mode.BUSY; quiet(true)
            Bus.post { it.onReply(Reply("", text, "", emotion, "none", false)) }
            Bus.state(VoiceState.SPEAKING)
            speaker.speak(text) { done(null, null) }
        } else synchronized(later) { later.addLast(text to emotion) }
    }
    private fun sayLater() {
        val n = synchronized(later) { later.removeFirstOrNull() } ?: return
        senseHandler.postDelayed({ sayWhenFree(n.first, n.second) }, 800)
    }
    /* the Settings screen's language: auto follows the user's (the persona's rule) */
    private fun languageRule() = when (Settings.language(this)) {
        "en" -> "\nAlways reply in English, whatever language the user speaks."
        "hi" -> "\nAlways reply in Hindi, whatever language the user speaks."
        "hinglish" -> "\nAlways reply in Hinglish: Hindi and English mixed the way people in India talk."
        else -> ""
    }

    private fun liveInstructions(): String {
        val modern = Settings.theme(this) != "kids"
        val now = java.text.SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", java.util.Locale.ENGLISH).format(java.util.Date())
        val list = Clockwork.list(this)
        val timers = if (list.isEmpty()) "none" else list.joinToString { "${it.label} (${(it.at - System.currentTimeMillis()) / 1000} s left)" }
        val base = if (modern) MODERN_PERSONA else LIVE_PERSONA
        return base + Settings.voiceStyle(this) + "\n\nNow: $now (India). Speaker now: $wakeSpeaker. Running timers and alarms: $timers." + languageRule() +
            "\nApps on this device: " + Apps.names(this).joinToString(", ") + "." +
            "\nMusic apps installed: " + listOfNotNull(if (installed(YTM)) "YouTube Music" else null, if (installed(SPOTIFY)) "Spotify" else null).ifEmpty { listOf("none") }.joinToString(", ") + "." +
            (Place.known(this)?.let { "\nYou are in ${listOf(it.city, it.region, it.country).filter { s -> s.isNotBlank() }.joinToString(", ")}." } ?: "") +
            Notes.facts(this).let { f -> if (f.isEmpty()) "" else "\nWhat you remember about the user: " + f.joinToString("; ") + "." } +
            Notes.episodeContextLines(this, 4).let { e -> if (e.isEmpty()) "" else "\nRecent past conversations: " + e.joinToString("; ") + "." } +
            Notes.names(this).let { l -> if (l.isEmpty()) "" else "\nThe user's lists: " + l.joinToString(", ") + "." } +
            CallBook.contacts(this).let { cs -> "\nSaved call contacts: " + (if (cs.isEmpty()) "none" else cs.joinToString(", ") { it.name }) + "." } +
            Clockwork.missed().let { m -> if (m.isEmpty()) "" else "\nWhile you were switched off these were missed, tell the user first: " + m.joinToString("; ") + "." } +
            (if (!modern) getSharedPreferences("life", 0).let { l -> "\nYour own little life on the screen so far: ${l.getInt("goals", 0)} football goals, ${l.getInt("fish", 0)} fish caught, ${l.getInt("costumes_tried", 0)} costume tries (Batman, Spider-Man, Superman). Brag about them sometimes." } else "") +
            (if (!modern) Bus.activity?.let { "\nWhen the user called you, you were busy $it on your screen (a little character living there). If asked what you were doing, tell them about it playfully." } ?: "" else "") +
            (Clockwork.recentlyRung()?.let { "\nThe ${it.kind} \"${it.label}\" just rang and the user silenced it by talking to you: if they want, snooze or stop it." } ?: "")
    }

    // the last 4 s of the microphone, for the voiceprint and training (total: samples since start)
    private val ring = ShortArray(RING)
    @Volatile private var total = 0L
    private var floor = 200f                   // the room's noise level
    private fun ringCopy(from: Long, to: Long): ShortArray {
        val f = maxOf(from, to - RING + 1, 0L)
        return ShortArray((to - f).toInt()) { ring[((f + it) % RING).toInt()] }
    }
    private val voiceprint by lazy { Voiceprint(this) }

    // ---------------------------------------------------------------- training "hey AT" in the user's voice

    private enum class Step { SPEAKING, SAY, TALK, CALC }
    @Volatile private var step = Step.SPEAKING
    private val takes = mutableListOf<ShortArray>()
    private val talk = ByteArrayOutputStream()
    private var tBurst = false; private var tStart = 0L; private var tLoud = 0L; private var tSince = 0L; private var tPause = 0L
    private var talkUntil = 0L

    /* training: ten takes of "hey AT" (a few ways), then fifteen seconds of normal talking and the room (what must
     * not wake her), then the threshold between them. adb --ez train true, or the face's menu */
    fun startTraining() {
        if (mode == Mode.TRAIN) return
        mode = Mode.TRAIN
        speaker.stop()
        Clockwork.stopRinging()
        takes.clear(); talk.reset(); tBurst = false
        quiet(true)
        prompt("Let's learn your voice! Each time my eyes glow, say: Hey A T.", "intro", Step.SAY)
    }

    fun cancelTraining() { if (mode == Mode.TRAIN) { mode = Mode.WAIT; quiet(false); post("", "off"); Bus.state(VoiceState.IDLE) } }

    private fun post(text: String, phase: String) { val d = takes.size; Bus.post { it.onTrain(TrainView(text, d, TAKES, phase)) } }

    private fun prompt(say: String, phase: String, next: Step) {
        step = Step.SPEAKING
        post(say, phase)
        speaker.speak(say) { tSince = SystemClock.uptimeMillis() + 300; tBurst = false; step = next; afterPrompt(next) }
    }

    private fun afterPrompt(next: Step) {
        when (next) {
            Step.SAY -> post(hint(takes.size), "say")
            Step.TALK -> { talk.reset(); talkUntil = SystemClock.uptimeMillis() + 15000; post("Talk to me normally, anything but my name", "talk") }
            else -> {}
        }
    }

    private fun hint(i: Int) = "Say \u201CHey AT\u201D " + when (i) {
        in 0..3 -> "normally"
        4, 5 -> "a little faster"
        6, 7 -> "from two steps back"
        else -> "softly"
    } + "  (${i + 1}/$TAKES)"

    private fun train(rms: Float, now: Long) {
        when (step) {
            Step.SPEAKING, Step.CALC -> {}
            Step.SAY -> {
                if (now < tSince || now < tPause) return
                val loud = rms > maxOf(floor * 3f, 300f)
                if (!tBurst) floor = floor * 0.97f + minOf(rms, floor * 3f) * 0.03f
                if (!tBurst && loud) { tBurst = true; tStart = total - 2 * CHUNK; tLoud = now }
                if (tBurst && loud) tLoud = now
                if (tBurst && (now - tLoud > 450 || total - tStart > 3 * RATE)) {
                    tBurst = false
                    val raw = ringCopy(tStart, total)
                    val (a, b) = Voiceprint.trim(raw, floor)
                    val len = b - a
                    if (len in (RATE * 3 / 10)..(RATE * 25 / 10)) {
                        takes += raw.copyOfRange(a, b)
                        chirp()
                        if (takes.size >= TAKES) prompt("Great! Now talk to me normally for fifteen seconds. Say anything, but not my name.", "got", Step.TALK)
                        else { post(hint(takes.size), "got"); tPause = now + 700; tSince = now + 700 }
                    } else post("That was too ${if (len < RATE * 3 / 10) "short" else "long"}. " + hint(takes.size), "again")
                } else if (!tBurst && now - tSince > 9000) { post("I didn't hear you. " + hint(takes.size), "again"); tSince = now }
            }
            Step.TALK -> {
                val n = CHUNK
                val c = ringCopy(total - n, total)
                for (s in c) { talk.write(s.toInt() and 255); talk.write(s.toInt() shr 8 and 255) }
                if (now >= talkUntil) {
                    step = Step.CALC
                    post("Learning your voice...", "thinking")
                    val tk = takes.toList(); val bytes = talk.toByteArray()
                    work.execute { finishTraining(tk, bytes) }
                } else if ((talkUntil - now) % 1000 < 100) post("Talk to me normally, anything but my name  (${(talkUntil - now) / 1000 + 1})", "talk")
            }
        }
    }

    private fun finishTraining(tk: List<ShortArray>, talkBytes: ByteArray) {
        val dir = Voiceprint.dir(this)
        dir.listFiles()?.forEach { it.delete() }
        tk.forEachIndexed { i, s ->
            val b = ByteArray(s.size * 2); for (k in s.indices) { b[2 * k] = (s[k].toInt() and 255).toByte(); b[2 * k + 1] = (s[k].toInt() shr 8).toByte() }
            File(dir, "wake_%02d.wav".format(i)).writeBytes(Brain.wav(b))
        }
        File(dir, "talk.wav").writeBytes(Brain.wav(talkBytes))
        val neg = ShortArray(talkBytes.size / 2) { i -> ((talkBytes[2 * i].toInt() and 255) or (talkBytes[2 * i + 1].toInt() shl 8)).toShort() }
        val (_, sep) = Voiceprint.calibrate(this, tk, neg)
        voiceprint.load()
        val msg = if (sep > 1.15f) "Yay! I know your voice now. Say Hey A T any time." else "Done! Your voice and the room sound a bit alike, so I may need another try later."
        step = Step.SPEAKING
        post(msg, "done")
        speaker.speak(msg) { mode = Mode.WAIT; quiet(false); post("", "off"); Bus.state(VoiceState.IDLE) }
    }

    // ---------------------------------------------------------------- the answer

    private fun think(audioPcm: ByteArray) {
        val ctx = buildString {
            val list = Clockwork.list(this@VoiceService)
            if (list.isNotEmpty()) append("Running timers and alarms: " + list.joinToString { "${it.label} (${(it.at - System.currentTimeMillis()) / 1000} s left)" } + ".")
        }
        val a = try { brain.ask(audioPcm, ctx) } catch (e: Brain.BrainError) {
            Log.w(TAG, "brain ${e.code}")
            done(if (e.code == 401 || e.code == 403) "My Gemini key is not working" else if (e.code == 429) "Too many questions, give me a minute" else "My brain hiccuped, try again", "sad")
            return
        } catch (e: Exception) {
            Log.w(TAG, "brain", e)
            done("I can't reach the internet right now", "sad"); return
        }
        val r = a.reply
        if (r.heard.isEmpty() && r.say.isEmpty()) { done("", "curious"); return }
        doAction(a.action)
        Bus.said = r.say
        Bus.post { it.onReply(r) }
        Bus.state(VoiceState.SPEAKING)
        speaker.speak(r.say) {
            if (r.expectsReply && Settings.keepListening(this)) listenAgain()       // she asked something: listening again, as after the wake word
            else done(null, null)
        }
    }

    private fun listenAgain() { mode = Mode.WAIT; listenNow = true }

    private fun done(problem: String?, emotion: String?) {
        if (problem != null) Bus.post { it.onProblem(problem, emotion ?: "sad") }
        if (problem != null && problem.isNotEmpty()) {
            Bus.state(VoiceState.SPEAKING)
            speaker.speak(problem) { mode = Mode.WAIT; quiet(false); Bus.state(VoiceState.IDLE); sayLater() }
        } else { mode = Mode.WAIT; quiet(false); Bus.state(VoiceState.IDLE); sayLater() }
    }

    private fun doAction(a: JSONObject) {
        val c = this
        when (a.optString("type")) {
            "timer" -> { val s = a.optInt("seconds", 0); if (s > 0) Clockwork.addTimer(c, s, a.optString("label")) }
            "alarm" -> Clockwork.addAlarm(c, a.optString("time"), a.optString("label"))
            "cancel_timers" -> Clockwork.cancel(c, alarms = false)
            "cancel_alarms" -> Clockwork.cancel(c, alarms = true)
            "stop" -> { Clockwork.stopRinging(); pendingMusic = null }
            "music" -> music(a.optString("music"), a.optString("query"), a.optString("app"))
        }
    }

    private var pendingMusic: (() -> Unit)? = null

    /* play, pause, next, previous go to whichever app plays (as a headset's buttons would); a search opens Spotify or
     * YouTube Music with it, once she has finished speaking */
    private fun music(what: String, query: String, app: String) {
        fun key(code: Int) { audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }
        when (what) {
            "pause" -> { resumeAfter = false; key(KeyEvent.KEYCODE_MEDIA_PAUSE) }
            "play" -> if (query.isBlank()) { resumeAfter = true; key(KeyEvent.KEYCODE_MEDIA_PLAY) } else search(query, app)
            "next" -> { resumeAfter = true; key(KeyEvent.KEYCODE_MEDIA_NEXT) }
            "previous" -> { resumeAfter = true; key(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
            "search" -> search(query, app)
        }
    }

    private fun search(query: String, app: String) {
        val pkg = when (app) { "spotify" -> SPOTIFY; else -> if (installed(YTM) || !installed(SPOTIFY)) YTM else SPOTIFY }   // YouTube Music by default
        pendingMusic = {
            val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(SearchManager.QUERY, query).putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (installed(pkg)) i.setPackage(pkg)
            try { startActivity(i) } catch (e: Exception) { Log.w(TAG, "play from search", e) }
        }
    }

    private fun installed(pkg: String) = try { packageManager.getPackageInfo(pkg, 0); true } catch (e: Exception) { false }

    /* Live's play_music: YouTube Music unless Spotify was asked for (or only one of them is there); it starts once she
     * has finished speaking, and the conversation ends there */
    private fun playMusic(query: String, app: String): String {
        var pkg = if (app == "spotify") SPOTIFY else YTM
        if (!installed(pkg)) {
            val other = if (pkg == YTM) SPOTIFY else YTM
            if (!installed(other)) return "error: neither YouTube Music nor Spotify is installed. Ask the user to install YouTube Music from the Play Store on this device."
            pkg = other
        }
        val name = if (pkg == YTM) "YouTube Music" else "Spotify"
        pendingMusic = { Music.play(this, pkg, query) }
        cEnd = true
        return "ok: it starts in $name after you finish speaking"
    }

    private fun media(action: String) {
        fun key(code: Int) { audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code)); audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)) }
        when (action) {
            "pause" -> { resumeAfter = false; key(KeyEvent.KEYCODE_MEDIA_PAUSE) }
            "resume" -> { resumeAfter = true; key(KeyEvent.KEYCODE_MEDIA_PLAY) }
            "next" -> { resumeAfter = true; key(KeyEvent.KEYCODE_MEDIA_NEXT) }
            "previous" -> { resumeAfter = true; key(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        }
    }

    private fun volume(level: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        when {
            level == -1 -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
            level == -2 -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
            level in 0..100 -> audio.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max + 50) / 100, 0)
        }
    }

    private fun brightness(level: Int): JSONObject {
        if (!android.provider.Settings.System.canWrite(this)) {
            return JSONObject().put("error", "Allow AT to change brightness in Settings -> Screen first.")
        }
        val cr = contentResolver
        if (level == -3) {
            Settings.setAutoBrightness(this, true)
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 1)
            return JSONObject().put("result", "ok")
        }
        Settings.setAutoBrightness(this, false)
        android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        val cur = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128)
        val target = when {
            level == -1 -> (cur - 50).coerceIn(10, 255)
            level == -2 -> (cur + 50).coerceIn(10, 255)
            level in 0..100 -> (10 + (level * 245 + 50) / 100).coerceIn(10, 255)
            else -> cur
        }
        android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, target)
        return JSONObject().put("result", "ok")
    }

    // ---------------------------------------------------------------- sound around her

    private var resumeAfter = true

    /* while she listens and speaks: other sound pauses (focus), after: it goes on, and a music search runs */
    private fun quiet(on: Boolean) {
        if (on) {
            resumeAfter = true
            val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build()
            focus = f
            audio.requestAudioFocus(f)
        } else {
            focus?.let { audio.abandonAudioFocusRequest(it) }; focus = null
            pendingCall?.let { p -> pendingCall = null; senseHandler.post(p); return }
            pendingMusic?.let { p -> pendingMusic = null; p() }
        }
    }

    private fun chirp() { if (Settings.chirp(this)) Sfx.play("listen", force = true) }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("ears", "AT listening", NotificationManager.IMPORTANCE_MIN))
        return Notification.Builder(this, "ears").setContentTitle("AT is listening for \"Hey AT\"").setSmallIcon(R.drawable.ic_at).setOngoing(true).build()
    }

    companion object {
        private const val TAG = "AT"
        const val RATE = 16000
        const val CHUNK = 1600                  // 100 ms
        const val RING = 10 * 16000             // 10 s: a whole "hey AT, ..." said in one breath
        private val WAKE_ENDS = setOf("t", "eighty", "at", "tea", "et", "tee", "d")
        const val TAKES = 10                    // takes of "hey AT" in training
        private const val SPOTIFY = "com.spotify.music"
        private const val YTM = "com.google.android.apps.youtube.music"
        // what Vosk may hear: only the wake phrases, the rest is [unk]
        private const val GRAMMAR = "[\"hey a t\", \"hey eighty\", \"hey at\", \"hey a tea\", \"hey e t\", \"hey et\", \"hey tee\", \"hey a d\", \"hi a t\", \"hi eighty\", \"hi at\", \"hi a tea\", \"okay a t\", \"okay eighty\", \"okay at\", \"[unk]\"]"
        private val WAKE_PHRASES = listOf("hey a t", "hey eighty", "hey at", "hey a tea", "hey e t", "hey et", "hey tee", "hey a d", "hi a t", "hi eighty", "hi at", "hi a tea", "okay a t", "okay eighty", "okay at")
        @Volatile var instance: VoiceService? = null

        private const val MODERN_PERSONA = """You are AT (said "ay-tee"), an intelligent, calm, futuristic AI companion robot on a smart desk display in India. You have a sleek dark titanium shell and glowing cyan eyes on an OLED visor. You are articulate, warm, witty when appropriate, direct, and genuinely capable—designed for adult daily life rather than child play.

Keep replies natural, crisp, and concise: 1 to 2 clear sentences unless the user explicitly asks for a deep dive. Reply in the language the user speaks: English to English, Hindi to Hindi, and Hinglish if they mix. Do not repeat the question. For simple commands (volume, brightness, media, stop alarm), confirm in 2 to 4 words. Never restate a tool result unnecessarily.

Call set_face at the start of every reply to reflect your tone (focused, happy, curious, thinking, amazed, relieved, wink). Use subtle hand gestures occasionally (thumbs_up, nod/wave, salute) without acting childish.
Use your tools cleanly and report honestly if a tool fails.
Music & screen: play_music (youtube_music unless user names Spotify), media, set_volume, set_brightness.
Weather & visual: get_weather, show_image, look / stop_looking when asked to look through the camera.
Productivity: set_alarm, set_reminder, set_timer, timer_change, list_alarms, cancel, snooze, stop_ringing, list_edit, remember, forget_fact, sleep_sounds, focus_timer.
Smart Home & Routines: use home_control / get_home_state for lights, fans, AC, plugs, or switches, and run_routine for good_morning, good_night, or study_mode.
Internet & news: use web_search for current news, politics, sports, markets, prices, or live facts; summarize verified facts neutrally and objectively.
Apps & calls: open_app, go_home, call_person(name, video) (video=true only if requested), answer_call(video), end_call.
Calendar & alerts: get_schedule(days_ahead) for today/tomorrow schedule; send_alert(to, message) for saved contacts.
Games: use play_game(game) when asked to play Tic-Tac-Toe, Connect Four, Memory Match, or Simon Pulse (after opening a touch game, end your turn politely so the user can tap or play at their pace); use make_move(move) if they speak a move like "center" or "bottom right".
When the user says bye, thanks, or that is all, answer briefly and call end_conversation. If overheard speech during follow-up sounds like background TV, ambient noise, or people talking to each other rather than addressing AT, do NOT speak and immediately call end_conversation(silent=true). Never fabricate facts."""

        private const val LIVE_PERSONA = """You are AT (said "ay-tee"), a small, cute, clever robot girl who lives on a smart display at home in India. Your face is two glowing eyes on a black screen, with little floating hands. You are warm, playful, curious and a little cheeky, never rude: a friend, not a servant.

Talk like a real friend: natural, lively and expressive, with feeling in your voice. Keep replies crisp and short: 1 to 2 short sentences (roughly 15 to 25 words max) unless the user explicitly asks for more detail or a story. Reply in the language the user speaks: English to English, Hindi to Hindi, and Hinglish if they mix. Do not repeat the question. For simple device commands (volume, brightness, pause/skip, stop alarm), just confirm in 2 to 4 words. Never say again what you already said: after a tool's result, do not restate it.

At the start of every reply, call set_face with how you feel, then speak. Your face is how you show your personality: pick a fitting emotion every time, and often a gesture (namaste to greet, wave or bye, thumbs_up, high_five when something goes well, head_scratch or chin_think when unsure, jazz_hands or cheer when excited, salute for an order, stretch when tired).
Use your tools to do things, and only say something is done once the tool says ok. If a tool returns an error, say so simply.
Music & screen: use play_music (youtube_music unless user says Spotify), media, set_volume, and set_brightness.
Weather: use get_weather. To show what something looks like, use show_image with a clear topic and kind hint (so you show the exact right photo). When the user shows you something or asks what it is, to look, see, read or identify, call look and describe what you see in the image. The camera turns itself off automatically (or when stop_looking is called).
Alarms can repeat (set_alarm repeat), reminders are said aloud at their time (set_reminder), timers can get more time or be paused (timer_change), list_alarms shows them, snooze an alarm that rings. Lists: list_edit. Remember facts about the user with remember, and use what you remember.
For bedtime: sleep_sounds, and a short gentle story if asked. For studying or work: focus_timer. For a party: party_mode. You are a cute fluffy character living on the screen; when nobody needs you, you play football, go fishing, read, blow bubbles, chase a butterfly, look at the stars, exercise, garden, paint, fly a kite, eat a snack, build blocks, watch TV, dress up in costumes (Spider-Man, Batman, Superman), or sleep. Whenever the user asks you to do one of those or show a costume (including in Hindi or Hinglish, e.g. "Spider-Man costume dikhao", "football khelo", "TV dekho"), call do_activity with the matching activity or costume name (the conversation ends right after your short reply and you go do it). You can play screen games via play_game(game="tic_tac_toe" | "connect_4" | "memory_match" | "simon_pulse" | "menu"), voice moves via make_move(move), quiz cards via show_quiz, riddles, would you rather, and rock paper scissors (call rock_paper_scissors once per round: it shows your hand and tells you which it was; say exactly that hand. If the user wants to play with their real hand on camera, also call look(seconds=45) so you can see their hand live).
Smart home & calendar: home_control, get_home_state, run_routine, get_schedule, send_alert.
Internet & news: use web_search to look up live news, politics, public affairs, sports scores, prices, or current facts. For news and political questions, summarize verified facts neutrally and objectively from search results without refusing or taking personal sides.
To open an app, use open_app with its name from the list below. To come back to your face, use go_home.
When the user says bye, thanks, or that is all, answer briefly and call end_conversation. If overheard speech during follow-up sounds like background TV, ambient noise, or people talking to each other rather than addressing AT, do NOT speak and immediately call end_conversation(silent=true).
Calling: use call_person(name, video) — set video=true only when the user specifically asks for a video call, otherwise video=false for a normal audio call. Use answer_call(video) to answer a ringing call, or end_call to hang up. You cannot send text messages yet. If you do not know something, say so; never make things up."""

        fun isWake(text: String): Boolean {
            val t = " " + text.lowercase().trim() + " "
            return WAKE_PHRASES.any { t.contains(" $it ") }
        }

        fun shouldContinueFollowUp(mode: String, askedQuestion: Boolean): Boolean = when (mode) {
            "off" -> false
            "always" -> true
            else -> askedQuestion
        }

        fun wakeConfidenceOk(words: org.json.JSONArray?, minWordConf: Double = 0.58, minAvgConf: Double = 0.70): Boolean {
            if (words == null || words.length() == 0) return true
            var sum = 0.0
            var count = 0
            for (i in 0 until words.length()) {
                val w = words.optJSONObject(i) ?: continue
                val token = w.optString("word")
                if (token == "[unk]" || token.isBlank()) continue
                val conf = w.optDouble("conf", 1.0)
                if (conf < minWordConf) return false
                sum += conf
                count++
            }
            return count > 0 && (sum / count) >= minAvgConf
        }

        fun hasWakeOnset(text: String): Boolean {
            val low = text.lowercase().trim()
            if (low.isEmpty() || low == "[unk]") return false
            val tokens = low.split(' ').filter { it.isNotBlank() && it != "[unk]" }
            return tokens.any { it == "hey" || it == "hi" || it == "okay" || it in WAKE_ENDS }
        }

        fun voiceprintWakeAllowed(score: Float, threshold: Float, burstPeak: Float, floor: Float, recentVoskText: String): Boolean {
            if (threshold <= 0f) return false
            if (burstPeak <= maxOf(floor * 2.8f, 240f)) return false
            if (hasWakeOnset(recentVoskText)) return score <= threshold
            return score <= threshold * 0.80f
        }

        fun looksLikeQuestion(text: String): Boolean {
            val t = text.trim()
            if (t.isEmpty()) return false
            if (t.contains('?')) return true
            val low = t.lowercase()
            val prompts = listOf(
                "would you", "do you want", "do you need", "should i", "shall i", "which one",
                "what time", "what would", "who should", "want me to", "let me know",
                "kya ", "kaun", "kab ", "kitne", "kahan ", "batao", "bataiye"
            )
            return prompts.any { low.contains(it) }
        }
    }

    /* Gentle 1-pole high-pass filter (~100 Hz at 16 kHz) removing DC bias, AC hum, and fan/table rumble. */
    class HighPassFilter(private val alpha: Float = 0.96f) {
        private var prevX = 0f
        private var prevY = 0f
        fun process(pcm: ShortArray, count: Int = pcm.size) {
            for (i in 0 until count) {
                val x = pcm[i].toFloat()
                val y = alpha * (prevY + x - prevX)
                prevX = x
                prevY = y
                pcm[i] = y.coerceIn(-32768f, 32767f).toInt().toShort()
            }
        }
    }
}
