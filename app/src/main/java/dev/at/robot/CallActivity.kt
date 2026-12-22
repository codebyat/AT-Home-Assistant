package dev.at.robot

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.linphone.mediastream.video.capture.CaptureTextureView

/* Lightweight native SIP audio & video call screen on the Echo Show 5. */
class CallActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var audio: AudioManager
    private lateinit var statusView: TextView
    private lateinit var timerView: TextView
    private lateinit var hudTitle: TextView
    private lateinit var hudTimer: TextView
    private lateinit var hudStatus: TextView
    private lateinit var hudBox: LinearLayout
    private lateinit var audioBox: LinearLayout
    private lateinit var remoteVideo: TextureView
    private lateinit var localVideo: CaptureTextureView
    private lateinit var volView: TextView
    private lateinit var muteBtn: Button
    private lateinit var videoBtn: Button
    private var muted = false
    private var volPct = 40
    private var connectedAt = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (connectedAt > 0L) {
                val sec = ((SystemClock.uptimeMillis() - connectedAt) / 1000L).coerceAtLeast(0L)
                val t = "%02d:%02d".format(sec / 60L, sec % 60L)
                timerView.text = t
                hudTimer.text = t
            }
            main.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CallManager.activeCallActivity = this
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        val caller = intent.getStringExtra("caller")?.takeIf { it.isNotBlank() } ?: "Phone"
        val outgoing = intent.getBooleanExtra("outgoing", true)
        val initialVideo = intent.getBooleanExtra("video", false)

        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        volumeControlStream = AudioManager.STREAM_VOICE_CALL
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audio.isSpeakerphoneOn = true
        audio.isMicrophoneMute = false
        volPct = CallBook.callVolumePct(this)
        CallManager.applyCallVolume(this, volPct)

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF0B0E14.toInt()) }

        // Keep both video TextureViews VISIBLE behind/translucent on frame 1 so Android always creates their SurfaceTextures
        remoteVideo = TextureView(this).apply { visibility = View.VISIBLE }
        root.addView(remoteVideo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Centered audio card (opaque #0B0E14 covers remoteVideo while video is inactive)
        audioBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xFF0B0E14.toInt())
            setPadding(dp(28), dp(18), dp(28), dp(96))
        }
        val badge = TextView(this).apply {
            text = if (initialVideo) "\uD83D\uDCF9 VIDEO CALL" else if (outgoing) "\uD83D\uDCDE CALLING" else "\uD83D\uDCDE AUDIO CALL"
            setTextColor(0xFF2BE4FF.toInt())
            textSize = 14f
            letterSpacing = 0.14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        val title = TextView(this).apply {
            text = caller
            setTextColor(Color.WHITE)
            textSize = 34f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(4))
        }
        timerView = TextView(this).apply {
            text = "00:00"
            setTextColor(0xFFC9CED6.toInt())
            textSize = 20f
            gravity = Gravity.CENTER
        }
        val initStatus = CallManager.callStatus.ifBlank { if (outgoing) "Dialing $caller\u2026" else "Connecting\u2026" }
        statusView = TextView(this).apply {
            text = initStatus
            setTextColor(0xFF8A9199.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(10))
        }
        audioBox.addView(badge); audioBox.addView(title); audioBox.addView(timerView); audioBox.addView(statusView)
        root.addView(audioBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        localVideo = CaptureTextureView(this).apply {
            visibility = View.VISIBLE
            alpha = if (initialVideo) 1f else 0.004f
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, out: Outline) { out.setRoundRect(0, 0, v.width, v.height, dp(12).toFloat()) }
            }
        }
        root.addView(localVideo, FrameLayout.LayoutParams(dp(156), dp(108)).apply {
            gravity = Gravity.TOP or Gravity.END
            topMargin = dp(14); rightMargin = dp(16)
        })

        // Compact top-left overlay HUD when remote video is visible
        hudBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(0xAA0B0E14.toInt(), 14)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            visibility = View.GONE
        }
        hudTitle = TextView(this).apply { text = caller; setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
        hudTimer = TextView(this).apply { text = "00:00"; setTextColor(0xFF2BE4FF.toInt()); textSize = 13f }
        hudStatus = TextView(this).apply { text = initStatus; setTextColor(0xFFC9CED6.toInt()); textSize = 11f }
        hudBox.addView(hudTitle); hudBox.addView(hudTimer); hudBox.addView(hudStatus)
        root.addView(hudBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.START; topMargin = dp(14); leftMargin = dp(16)
        })

        // Bottom control bar (floating cleanly above video or centered below audio card)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(0xCC111722.toInt(), 28)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val volDown = pillButton("\u2212", 0xFF1A2230.toInt(), 0xFF2BE4FF.toInt()) { stepVolume(-20) }
        volView = TextView(this).apply {
            text = "$volPct%"
            setTextColor(0xFFC9CED6.toInt())
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), 0)
        }
        val volUp = pillButton("+", 0xFF1A2230.toInt(), 0xFF2BE4FF.toInt()) { stepVolume(+20) }
        videoBtn = pillButton(if (CallManager.localVideoOn) "Video Off" else "Video On",
            if (CallManager.localVideoOn) 0xFF154759.toInt() else 0xFF22262D.toInt(),
            if (CallManager.localVideoOn) 0xFF2BE4FF.toInt() else Color.WHITE) {
            CallManager.toggleVideo(this)
        }
        muteBtn = pillButton("Mute", 0xFF22262D.toInt(), Color.WHITE) {
            muted = !muted
            CallManager.setMicMuted(muted)
            audio.isMicrophoneMute = muted
            muteBtn.text = if (muted) "Unmute" else "Mute"
            muteBtn.background = round(if (muted) 0xFFFFB020.toInt() else 0xFF22262D.toInt(), 24)
            muteBtn.setTextColor(if (muted) Color.BLACK else Color.WHITE)
        }
        val endBtn = pillButton("End", 0xFFE53935.toInt(), Color.WHITE) {
            CallManager.endCall()
            finish()
        }
        bar.addView(volDown, LinearLayout.LayoutParams(dp(44), dp(42)).apply { rightMargin = dp(4) })
        bar.addView(volView)
        bar.addView(volUp, LinearLayout.LayoutParams(dp(44), dp(42)).apply { leftMargin = dp(4); rightMargin = dp(12) })
        bar.addView(videoBtn, LinearLayout.LayoutParams(dp(116), dp(44)).apply { rightMargin = dp(10) })
        bar.addView(muteBtn, LinearLayout.LayoutParams(dp(102), dp(44)).apply { rightMargin = dp(10) })
        bar.addView(endBtn, LinearLayout.LayoutParams(dp(96), dp(44)))
        root.addView(bar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; bottomMargin = dp(16)
        })

        setContentView(root)
        CallManager.attachVideoWindows(remoteVideo, localVideo)
        applyVideoUi(CallManager.localVideoOn, CallManager.remoteVideoOn)

        CallManager.onCallUiUpdate = { status, connected, _ ->
            main.post {
                statusView.text = status
                hudStatus.text = status
                if (connected && connectedAt == 0L) connectedAt = SystemClock.uptimeMillis()
            }
        }
        CallManager.onVideoStateChanged = { localOn, remoteOn ->
            main.post { applyVideoUi(localOn, remoteOn) }
        }
        main.postDelayed(tick, 1000L)
    }

    private fun applyVideoUi(localOn: Boolean, remoteOn: Boolean) {
        remoteVideo.visibility = View.VISIBLE
        localVideo.visibility = View.VISIBLE
        localVideo.alpha = if (localOn) 1f else 0.004f
        audioBox.visibility = if (remoteOn) View.GONE else View.VISIBLE
        hudBox.visibility = if (remoteOn) View.VISIBLE else View.GONE
        videoBtn.text = if (localOn) "Video Off" else "Video On"
        videoBtn.background = round(if (localOn) 0xFF154759.toInt() else 0xFF22262D.toInt(), 24)
        videoBtn.setTextColor(if (localOn) 0xFF2BE4FF.toInt() else Color.WHITE)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() { super.onResume(); Bus.atFront = true }
    override fun onPause() { Bus.atFront = false; super.onPause() }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        try {
            audio.isMicrophoneMute = false
            audio.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {}
        CallManager.onCallActivityClosed()
        super.onDestroy()
    }

    private fun stepVolume(delta: Int) {
        volPct = (volPct + delta).coerceIn(20, 100)
        CallBook.setCallVolumePct(this, volPct)
        CallManager.applyCallVolume(this, volPct)
        volView.text = "$volPct%"
    }

    private fun pillButton(label: String, bg: Int, fg: Int, click: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(fg)
        background = round(bg, 26)
        stateListAnimator = null
        setOnClickListener { click() }
    }

    private fun round(color: Int, rDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(rDp).toFloat()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
