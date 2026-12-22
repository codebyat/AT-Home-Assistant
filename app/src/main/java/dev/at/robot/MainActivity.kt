package dev.at.robot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Outline
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout

/* AT's screen. Full screen, always on, landscape, above the lock screen; Back does nothing (she is the home screen).
 * It starts her ears (VoiceService) once the microphone is allowed, and passes what they hear to the face.
 * From a PC:
 *   adb shell am start -n dev.at.robot/.MainActivity --es gemini_key <key>      (once: her brain's key)
 *   adb shell am start -n dev.at.robot/.MainActivity --ez listen true           (listen now, no wake word)
 *   adb shell am start -n dev.at.robot/.MainActivity --es expr love [--el hold 5000] [--es gesture WAVE]
 *   adb shell am start -n dev.at.robot/.MainActivity --ez demo true */
class MainActivity : Activity(), UiListener {
    private lateinit var face: FaceView
    private lateinit var camView: TextureView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Keeper.install(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true)          // she is the screen: above the lock screen, and she wakes it
        setTurnScreenOn(true)
        face = FaceView(this)
        camView = TextureView(this).apply {
            visibility = View.GONE
            clipToOutline = true
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    st.setDefaultBufferSize(480, 360)
                    val s = Surface(st)
                    Bus.cameraSurface = s
                    VoiceService.instance?.setCameraPreview(s)
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    val prev = Bus.cameraSurface
                    Bus.cameraSurface = null
                    VoiceService.instance?.setCameraPreview(null)
                    prev?.release()
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        val root = FrameLayout(this).apply {
            addView(face, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(camView, FrameLayout.LayoutParams(1, 1))
        }
        setContentView(root)
        face.post {
            val fw = face.width.toFloat(); val fh = face.height.toFloat()
            if (fw > 0 && fh > 0) {
                val maxH = fh * 0.78f
                val cw = minOf(fw * 0.54f, maxH * 4f / 3f).toInt()
                val ch = (cw * 3f / 4f).toInt()
                val cl = (fw * 0.43f + (fw * 0.54f - cw) / 2f).toInt()
                val ct = (fh * 0.06f).toInt()
                camView.layoutParams = FrameLayout.LayoutParams(cw, ch).apply { leftMargin = cl; topMargin = ct; gravity = Gravity.TOP or Gravity.START }
                camView.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, out: Outline) { out.setRoundRect(0, 0, v.width, v.height, fh * 0.03f) }
                }
            }
        }
        Bus.ui = this
        Clockwork.rescheduleAll(this)
        handle(intent)
        startEars()
    }

    private var askedCapture = false

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, code: Int, data: Intent?) {
        super.onActivityResult(req, code, data)
        if (req == 7) Capture.got(applicationContext, code, data)
    }

    override fun onDestroy() { if (Bus.ui === this) Bus.ui = null; super.onDestroy() }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onPause() { Bus.atFront = false; super.onPause() }

    override fun onResume() {
        super.onResume()
        Bus.atFront = true
        Bus.ui = this
        face.onVoice(Bus.state)
        face.clockDelay = Settings.clockDelay(this)
        face.buddyMode = Settings.look(this) == "buddy"
        face.modernTheme = Settings.theme(this) != "kids"
        face.outfit = Settings.outfit(this)
        Bus.buddyLook = face.buddyMode
        // the echo canceller's permission (playback capture), asked from here while she is in front: Android gives it
        // at once (AT is allowed with appops PROJECT_MEDIA), before any music plays
        if (Settings.echoCancel(this) && Capture.projection == null && !askedCapture) {
            askedCapture = true
            try { startActivityForResult((getSystemService(MEDIA_PROJECTION_SERVICE) as android.media.projection.MediaProjectionManager).createScreenCaptureIntent(), 7) }
            catch (e: Exception) { android.util.Log.w("AT", "capture: ${e.message}") }
        }
        face.onTimers(Clockwork.list(this))
        Clockwork.ringing?.let { face.onRing(it) }
        face.onIncomingCall(CallManager.incoming?.caller, CallManager.incoming?.isVideo == true)
        onCamera(Bus.camera)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { /* the home screen stays */ }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        startEars()
    }

    private fun startEars() {
        // the microphone (needed), and the camera and location (asked once; she works without them)
        val want = arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA, Manifest.permission.ACCESS_COARSE_LOCATION)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        val asked = getSharedPreferences("at", 0).getBoolean("asked_perms", false)
        if (want.isNotEmpty() && (!asked || Manifest.permission.RECORD_AUDIO in want)) {
            getSharedPreferences("at", 0).edit().putBoolean("asked_perms", true).apply()
            if (Manifest.permission.RECORD_AUDIO in want) Bus.state(VoiceState.NO_PERMISSION)
            requestPermissions(want.toTypedArray(), 1)
            if (Manifest.permission.RECORD_AUDIO in want) return
        }
        if (VoiceService.instance == null) startForegroundService(Intent(this, VoiceService::class.java))
    }

    private fun hideBars() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun handle(i: Intent?) {
        if (i == null) return
        i.getStringExtra("gemini_key")?.let { k ->
            Settings.setKey(this, k)
            i.removeExtra("gemini_key")                     // (not kept in the intent)
            if (Bus.state == VoiceState.NO_KEY) Bus.state(VoiceState.IDLE)
            face.show("happy", 2000)
        }
        i.getStringExtra("model")?.let { Settings.setModel(this, it) }
        i.getStringExtra("azure_key")?.let { k -> Settings.setAzure(this, k, i.getStringExtra("azure_region") ?: "centralindia"); i.removeExtra("azure_key") }
        i.getStringExtra("voice")?.let { Settings.setVoice(this, it) }
        i.getStringExtra("brain")?.let { Settings.setBrain(this, it) }
        i.getStringExtra("gemini_voice")?.let { Settings.setGeminiVoice(this, it) }
        i.getStringExtra("say")?.let { VoiceService.instance?.say(it) }
        i.getStringExtra("play")?.let { Music.play(this, "com.google.android.apps.youtube.music", it) }   // tests: adb --es play "<song>"
        if (i.hasExtra("mic_source") || i.hasExtra("mic_gain")) {     // a new microphone setting: her ears start again
            Settings.setMic(this, i.getStringExtra("mic_source"), if (i.hasExtra("mic_gain")) i.getFloatExtra("mic_gain", 8f) else null)
            stopService(Intent(this, VoiceService::class.java))
            window.decorView.postDelayed({ startEars() }, 1500)
        }
        if (i.getBooleanExtra("listen", false)) VoiceService.instance?.listen()
        i.getStringExtra("ask_wav")?.let { VoiceService.instance?.askFile(it) }
        i.getStringExtra("live_wav")?.let { VoiceService.instance?.liveFile(it) }
        if (i.getBooleanExtra("mic_test", false)) VoiceService.instance?.micTest()
        if (i.getBooleanExtra("aec_test", false)) AecTest.run(this)
        if (i.getBooleanExtra("cap_test", false)) AecTest.capture(this)
        i.getStringExtra("noise")?.let { if (it == "stop") Noise.stop() else Noise.play(it, 1) }   // tests: adb --es noise white|rain|stop
        if (i.getBooleanExtra("train", false)) VoiceService.instance?.startTraining()
        if (i.hasExtra("sensitivity")) Settings.setSensitivity(this, i.getFloatExtra("sensitivity", 1f))
        if (i.getBooleanExtra("demo", false)) face.startDemo()
        i.getStringExtra("activity")?.let { face.startActivity(it) }          // tests: adb --es activity football
        i.getStringExtra("game")?.let { face.openGame(it) }                  // tests: adb --es game tic_tac_toe
        i.getStringExtra("outfit")?.let { Settings.setOutfit(this, it); face.outfit = it }
        i.getStringExtra("set_sip")?.let { spec ->
            val parts = spec.split(":", limit = 2)
            if (parts.size == 2 && CallBook.setSipAccount(this, parts[0], parts[1])) CallManager.refreshAccount(this)
            i.removeExtra("set_sip")
        }
        i.getStringExtra("add_contact")?.let { spec ->
            val parts = spec.split(":", limit = 2)
            if (parts.size == 2) CallBook.addOrUpdate(this, parts[0], parts[1])
            i.removeExtra("add_contact")
        }
        i.getStringExtra("ha_url")?.let { u ->
            Settings.setHaUrl(this, u)
            i.removeExtra("ha_url")
        }
        i.getStringExtra("ha_token")?.let { tok ->
            Settings.setHaToken(this, tok)
            i.removeExtra("ha_token")
        }
        i.getStringExtra("call")?.let { query ->
            i.removeExtra("call")
            val c = CallBook.find(this, query)
            if (c != null) CallManager.startOutgoing(this, c)
        }
        if (i.getBooleanExtra("hangup", false)) {
            i.removeExtra("hangup")
            CallManager.endCall()
        }
        val g = i.getStringExtra("gesture")?.let { n -> Gesture.values().firstOrNull { it.name.equals(n, ignoreCase = true) } }
        val e = i.getStringExtra("expr")
        if (e != null) face.show(e, i.getLongExtra("hold", 0L), g)
        else if (g != null) face.gesture(g)
    }

    // ---------------------------------------------------------------- Bus → face
    override fun onVoiceState(s: VoiceState) = face.onVoice(s)
    override fun onLevel(level: Float) = face.onLevel(level)
    override fun onReply(r: Reply) = face.onReply(r)
    override fun onTalking(on: Boolean) = face.onTalking(on)
    override fun onTimers(items: List<Clockwork.Item>) = face.onTimers(items)
    override fun onRing(label: String?) = face.onRing(label)
    override fun onProblem(text: String, emotion: String) = face.onProblem(text, emotion)
    override fun onTrain(t: TrainView) = face.onTrain(t)
    override fun onWords(heard: String?, say: String?) = face.onWords(heard, say)
    override fun onFace(emotion: String, gesture: String) = face.onFace(emotion, gesture)
    override fun onCard(c: Card?) = face.onCard(c)
    override fun onActivity(name: String) { face.startActivity(name) }
    override fun onIncomingCall(caller: String?, video: Boolean) = face.onIncomingCall(caller, video)
    override fun onCamera(on: Boolean) { camView.visibility = if (on) View.VISIBLE else View.GONE }
    override fun onGame(name: String) = face.openGame(name)
    override fun onGameMove(move: String) = face.makeGameMove(move)
}
