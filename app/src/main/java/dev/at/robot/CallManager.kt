package dev.at.robot

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import org.linphone.core.Account
import org.linphone.core.AudioDevice
import org.linphone.core.Call
import org.linphone.core.Core
import org.linphone.core.CoreListenerStub
import org.linphone.core.Factory
import org.linphone.core.LogLevel
import org.linphone.core.MediaDirection
import org.linphone.core.MediaEncryption
import org.linphone.core.Reason
import org.linphone.core.RegistrationState
import org.linphone.core.StreamType
import org.linphone.core.TransportType
import android.Manifest
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as AndroidCameraManager
import android.view.TextureView
import android.widget.Toast
import kotlin.math.roundToInt

/* Coordinates two-way audio + optional video SIP calling (Echo <-> iPhone Linphone app via Liblinphone).
 * Runs purely in-process over TLS + SRTP; pauses wake-word ears only while a call is active. */
object CallManager {
    private const val TAG = "AT"
    private val main = Handler(Looper.getMainLooper())

    data class Incoming(val caller: String, val call: Call, val isVideo: Boolean = false)

    @Volatile var incoming: Incoming? = null; private set
    @Volatile var inCall = false; private set
    @Volatile var activeCallActivity: CallActivity? = null
    @Volatile var regOk = false; private set
    @Volatile var regState = "Not configured"; private set
    @Volatile var callStatus = ""; private set
    @Volatile var localVideoOn = false; private set
    @Volatile var remoteVideoOn = false; private set

    var onCallUiUpdate: ((status: String, connected: Boolean, finishSoon: Boolean) -> Unit)? = null
    var onVideoStateChanged: ((localOn: Boolean, remoteOn: Boolean) -> Unit)? = null
    private var remoteWin: TextureView? = null
    private var previewWin: TextureView? = null
    private var boundRemoteWin: TextureView? = null
    private var boundPreviewWin: TextureView? = null

    private var appCtx: Context? = null
    private var core: Core? = null
    private var callFocus: AudioFocusRequest? = null
    private var ringtone: Ringtone? = null
    private val stopRingTask = Runnable { declineIncoming() }
    private val statsTask = object : Runnable {
        override fun run() {
            val c = core
            val call = c?.currentCall
            if (call != null && inCall) {
                val st = call.getStats(StreamType.Audio)
                if (st != null) {
                    Log.i(TAG, "sip stats: ice=${st.iceState} up=%.1f down=%.1f loss=%.1f/%.1f jbuf=%.0fms payload=%s".format(
                        st.uploadBandwidth, st.downloadBandwidth, st.senderLossRate, st.receiverLossRate, st.jitterBufferSizeMs,
                        call.currentParams.usedAudioPayloadType?.mimeType ?: "?"))
                }
                main.postDelayed(this, 2500L)
            }
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    fun startInbox(ctx: Context) {
        appCtx = ctx.applicationContext
        runOnMain { initCore(appCtx!!) }
    }

    fun stopInbox() {
        runOnMain {
            stopRing()
            incoming = null
            inCall = false
            regOk = false
            try { core?.stop() } catch (_: Exception) {}
            core = null
        }
    }

    fun refreshAccount(ctx: Context) {
        appCtx = ctx.applicationContext
        runOnMain {
            if (core == null) initCore(appCtx!!) else applyAccount(appCtx!!)
        }
    }

    private fun initCore(app: Context) {
        if (core != null) {
            applyAccount(app)
            return
        }
        try {
            val factory = Factory.instance()
            val logSvc = factory.loggingService
            logSvc.setLogLevel(LogLevel.Message)
            logSvc.addListener { _, domain, lev, msg ->
                val dom = domain.lowercase()
                if (lev.toInt() >= LogLevel.Warning.toInt() || dom.contains("mediastreamer") || dom.contains("ortp") || dom.contains("ice")
                    || dom.contains("camera") || dom.contains("bctbx") || msg.contains("Camera", true) || msg.contains("Platform Helper", true)) {
                    if (!msg.contains("Authorization", true) && !msg.contains("password", true)) {
                        Log.i("AT-SIP", "[$domain] $msg")
                    }
                }
            }
            val c = factory.createCore(null, null, app)
            c.setUserAgent("AT-Echo", "1.0")
            c.isAutoIterateEnabled = true
            c.isIpv6Enabled = false
            c.isEchoCancellationEnabled = false
            c.isEchoLimiterEnabled = false
            c.isAdaptiveRateControlEnabled = true
            c.isAgcEnabled = true
            c.config.setInt("sound", "noisegate", 1)
            c.config.setFloat("sound", "ng_thres", 0.015f)
            c.config.setFloat("sound", "ng_floorgain", 0.06f)
            c.micGainDb = CallBook.callMicGainDb(app).toFloat()
            c.playbackGainDb = CallBook.playbackGainDbForPct(CallBook.callVolumePct(app))
            c.mediaEncryption = MediaEncryption.SRTP
            c.isMediaEncryptionMandatory = false
            c.ring = null
            // Video support: capped cleanly for the Echo Show 5 (VGA 15fps, low bandwidth) so CPU stays low.
            c.isVideoCaptureEnabled = true
            c.isVideoDisplayEnabled = true
            c.preferredFramerate = 15f
            c.uploadBandwidth = 384
            c.downloadBandwidth = 512
            Factory.instance().createVideoDefinitionFromName("vga").let { c.setPreferredVideoDefinition(it) }
            c.videoActivationPolicy = c.videoActivationPolicy.apply {
                automaticallyAccept = true
                automaticallyInitiate = false
            }
            c.videoPayloadTypes.forEach { pt ->
                val m = pt.mimeType.lowercase()
                pt.enable(m == "vp8" || m == "h264")
            }
            ensureFrontCamera(c)
            // Disable 48 kHz Opus (pegged MT8163 to 86% CPU & dropped mic frames); prefer low-CPU G722 HD / PCMU / PCMA.
            val codecs = c.audioPayloadTypes.onEach { pt ->
                when (pt.mimeType.lowercase()) {
                    "opus" -> pt.enable(false)
                    "g722", "speex", "pcmu", "pcma" -> pt.enable(true)
                }
            }.sortedBy { pt ->
                when (pt.mimeType.lowercase()) {
                    "g722" -> 0
                    "speex" -> 1
                    "pcmu" -> 2
                    "pcma" -> 3
                    else -> 4
                }
            }.toTypedArray()
            c.setAudioPayloadTypes(codecs)
            c.transports = c.transports.apply {
                udpPort = -1
                tcpPort = -1
                tlsPort = -1
            }
            // Route RTP through sip.linphone.org's Flexisip media relay instead of ICE peer-to-peer LAN IPs
            // (Echo <-> iPhone LAN UDP is blocked on some Wi-Fi setups while server relay works reliably).
            c.natPolicy = c.createNatPolicy().apply {
                isIceEnabled = false
                isStunEnabled = false
                isTurnEnabled = false
            }
            c.addListener(listener)
            c.start()
            core = c
            val spk = c.extendedAudioDevices.firstOrNull {
                it.type == AudioDevice.Type.Speaker && it.driverName.equals("openSLES", true)
            }
            val mic = c.extendedAudioDevices.firstOrNull {
                it.type == AudioDevice.Type.Microphone && it.driverName.equals("openSLES", true)
            }
            if (spk != null) {
                c.defaultOutputAudioDevice = spk
                c.outputAudioDevice = spk
                c.playbackDevice = spk.id
                c.ringerDevice = spk.id
            }
            if (mic != null) {
                c.defaultInputAudioDevice = mic
                c.inputAudioDevice = mic
                c.captureDevice = mic.id
            }
            Log.i(TAG, "sip: core started (autoIterate=${c.isAutoIterateEnabled}) play=${c.playbackDevice} cap=${c.captureDevice}")
            applyAccount(app)
        } catch (e: Exception) {
            regOk = false
            regState = "Init failed: ${e.message}"
            Log.e(TAG, "sip init failed", e)
        }
    }

    private fun applyAccount(app: Context) {
        val c = core ?: return
        c.clearAccounts()
        c.clearAllAuthInfo()
        val user = CallBook.sipUser(app)
        val pass = CallBook.sipPassword(app)
        val domain = CallBook.sipDomain(app)
        if (user.isBlank() || pass.isBlank()) {
            regOk = false
            regState = "Not configured"
            return
        }
        try {
            val factory = Factory.instance()
            val auth = factory.createAuthInfo(user, null, pass, null, null, domain)
            val serverAddr = factory.createAddress("sip:$domain;transport=tls")
            val params = c.createAccountParams().apply {
                identityAddress = factory.createAddress("sip:$user@$domain")
                serverAddress = serverAddr
                if (serverAddr != null) setRoutesAddresses(arrayOf(serverAddr))
                isOutboundProxyEnabled = true
                transport = TransportType.Tls
                isRegisterEnabled = true
                expires = 600
                natPolicy = c.natPolicy
            }
            val account = c.createAccount(params)
            c.addAuthInfo(auth)
            c.addAccount(account)
            c.defaultAccount = account
            regOk = false
            regState = "Connecting..."
            Log.i(TAG, "sip: registering $user@$domain over TLS")
        } catch (e: Exception) {
            regOk = false
            regState = "Config error: ${e.message}"
            Log.w(TAG, "sip config failed", e)
        }
    }

    private val listener = object : CoreListenerStub() {
        override fun onAccountRegistrationStateChanged(core: Core, account: Account, state: RegistrationState, message: String) {
            val addr = account.params.identityAddress?.asStringUriOnly().orEmpty()
            when (state) {
                RegistrationState.Ok -> {
                    regOk = true
                    regState = "Connected ($addr)"
                    Log.i(TAG, "sip: registered $addr")
                }
                RegistrationState.Progress, RegistrationState.Refreshing -> {
                    regOk = false
                    regState = "Connecting..."
                }
                RegistrationState.Cleared, RegistrationState.None -> {
                    regOk = false
                    val app = appCtx
                    regState = if (app != null && !CallBook.hasSipAccount(app)) "Not configured" else "Disconnected"
                }
                RegistrationState.Failed -> {
                    regOk = false
                    regState = "Failed: ${message.ifBlank { "check username/password" }}"
                    Log.w(TAG, "sip reg failed: $message")
                }
            }
        }

        override fun onCallStateChanged(core: Core, call: Call, state: Call.State, message: String) {
            val app = appCtx ?: return
            Log.i(TAG, "sip call state=$state msg=$message remote=${call.remoteAddress.asStringUriOnly()}")
            when (state) {
                Call.State.IncomingReceived -> {
                    if (inCall || incoming != null) {
                        call.decline(Reason.Busy)
                        return
                    }
                    val remote = call.remoteAddress.asStringUriOnly()
                    val known = CallBook.findBySip(CallBook.contacts(app), remote)
                    val caller = known?.name
                        ?: call.remoteAddress.displayName?.takeIf { it.isNotBlank() }
                        ?: call.remoteAddress.username?.takeIf { it.isNotBlank() }
                        ?: "Phone"
                    val isVid = call.remoteParams?.isVideoEnabled == true
                    incoming = Incoming(caller, call, isVid)
                    if (CallBook.autoAnswer(app)) {
                        answerIncoming(app, video = isVid)
                    } else {
                        wakeScreen(app)
                        startRing(app)
                        Bus.post { it.onIncomingCall(caller, isVid) }
                        if (!Bus.atFront) {
                            app.startActivity(Intent(app, MainActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                        }
                        main.removeCallbacks(stopRingTask)
                        main.postDelayed(stopRingTask, 35_000L)
                    }
                }
                Call.State.OutgoingInit, Call.State.OutgoingProgress -> {
                    callStatus = "Calling..."
                    onCallUiUpdate?.invoke(callStatus, false, false)
                }
                Call.State.OutgoingRinging, Call.State.OutgoingEarlyMedia -> {
                    callStatus = "Ringing iPhone..."
                    onCallUiUpdate?.invoke(callStatus, false, false)
                }
                Call.State.UpdatedByRemote -> {
                    val wantVid = call.remoteParams?.isVideoEnabled == true
                    val p = core.createCallParams(call)
                    if (p != null) {
                        val canCam = wantVid && canSendVideo(app)
                        if (wantVid) {
                            if (canCam) {
                                VoiceService.instance?.stopCamera(900L)
                                ensureFrontCamera(core)
                            }
                            bindVideoWindows(core)
                        }
                        p.isAudioEnabled = true
                        p.isVideoEnabled = wantVid
                        if (wantVid) {
                            p.videoDirection = if (canCam) MediaDirection.SendRecv else MediaDirection.RecvOnly
                            localVideoOn = canCam
                        }
                        call.acceptUpdate(p)
                    }
                }
                Call.State.Connected -> {
                    stopRing()
                    requestCallFocus(app)
                    routeSpeaker(app, core, call)
                    applyCallVolume(app)
                    syncVideoFlags(core, call)
                    callStatus = if (localVideoOn || remoteVideoOn) "Video connected" else "Audio connected"
                    onCallUiUpdate?.invoke(callStatus, true, false)
                    main.removeCallbacks(statsTask)
                    main.postDelayed(statsTask, 2000L)
                }
                Call.State.StreamsRunning -> {
                    routeSpeaker(app, core, call)
                    applyCallVolume(app)
                    syncVideoFlags(core, call)
                    callStatus = if (localVideoOn || remoteVideoOn) "Video connected" else "Audio connected · Native SIP"
                    onCallUiUpdate?.invoke(callStatus, true, false)
                }
                Call.State.End, Call.State.Error, Call.State.Released -> {
                    main.removeCallbacks(statsTask)
                    if (incoming?.call == call) {
                        stopRing()
                        incoming = null
                        Bus.post { it.onIncomingCall(null, false) }
                    }
                    if (core.callsNb == 0) {
                        val note = when {
                            state == Call.State.Error -> message.ifBlank { "Call failed" }
                            message.contains("decline", true) || message.contains("busy", true) || message.contains("not found", true) -> message
                            else -> "Call ended"
                        }
                        callStatus = note
                        val linger = state == Call.State.Error || note != "Call ended"
                        onCallUiUpdate?.invoke(note, false, true)
                        inCall = false
                        localVideoOn = false
                        remoteVideoOn = false
                        onVideoStateChanged?.invoke(false, false)
                        abandonCallFocus(app)
                        Sound.setCallBoost(app, 0)
                        VoiceService.instance?.pauseForCall(false)
                        if (!linger) activeCallActivity?.finish()
                        else main.postDelayed({ if (!inCall) activeCallActivity?.finish() }, 1200L)
                    }
                }
                else -> {}
            }
        }
    }

    private fun requestCallFocus(ctx: Context) {
        try {
            if (callFocus != null) return
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                ).build()
            callFocus = req
            am.requestAudioFocus(req)
        } catch (_: Exception) {}
    }

    private fun abandonCallFocus(ctx: Context?) {
        val req = callFocus ?: return
        callFocus = null
        try {
            val am = (ctx ?: appCtx)?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.abandonAudioFocusRequest(req)
        } catch (_: Exception) {}
    }

    private fun routeSpeaker(ctx: Context, c: Core, call: Call) {
        try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = true
            val spk = c.extendedAudioDevices.firstOrNull {
                it.type == AudioDevice.Type.Speaker && it.driverName.equals("openSLES", true)
            } ?: c.extendedAudioDevices.firstOrNull {
                it.type == AudioDevice.Type.Speaker && !it.driverName.equals("AAudio", true)
            } ?: c.audioDevices.firstOrNull { it.type == AudioDevice.Type.Speaker }
            val mic = c.extendedAudioDevices.firstOrNull {
                it.type == AudioDevice.Type.Microphone && it.driverName.equals("openSLES", true)
            } ?: c.extendedAudioDevices.firstOrNull {
                it.type == AudioDevice.Type.Microphone && !it.driverName.equals("AAudio", true)
            } ?: c.audioDevices.firstOrNull { it.type == AudioDevice.Type.Microphone }
            if (spk != null) {
                call.outputAudioDevice = spk
                c.outputAudioDevice = spk
            }
            if (mic != null) {
                call.inputAudioDevice = mic
                c.inputAudioDevice = mic
            }
            Log.i(TAG, "sip: routed out=${spk?.driverName}:${spk?.deviceName} in=${mic?.driverName}:${mic?.deviceName}")
        } catch (e: Exception) {
            Log.w(TAG, "sip speaker route failed: ${e.message}")
        }
    }

    fun applyCallVolume(ctx: Context, pct: Int = CallBook.callVolumePct(ctx)): Int {
        return try {
            val clamped = pct.coerceIn(20, 100)
            core?.playbackGainDb = CallBook.playbackGainDbForPct(clamped)
            Sound.setCallBoost(ctx, CallBook.callEnhancerMbForPct(clamped))
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL).coerceAtLeast(1)
            val min = if (Build.VERSION.SDK_INT >= 28) am.getStreamMinVolume(AudioManager.STREAM_VOICE_CALL) else 1
            val idx = (max * clamped / 100f).roundToInt().coerceIn(min, max)
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, idx, 0)
            (idx * 100f / max).roundToInt()
        } catch (_: Exception) {
            pct
        }
    }

    private fun syncVideoFlags(c: Core, call: Call) {
        val cp = call.currentParams
        val vid = cp.isVideoEnabled
        val dir = cp.videoDirection
        val send = vid && (dir == MediaDirection.SendRecv || dir == MediaDirection.SendOnly)
        val recv = vid && (dir == MediaDirection.SendRecv || dir == MediaDirection.RecvOnly)
        localVideoOn = send
        remoteVideoOn = recv || vid
        if (vid) bindVideoWindows(c)
        onVideoStateChanged?.invoke(localVideoOn, remoteVideoOn)
    }

    fun attachVideoWindows(remote: TextureView?, local: TextureView?) {
        remoteWin = remote
        previewWin = local
        runOnMain { core?.let { bindVideoWindows(it) } }
    }

    private fun bindVideoWindows(c: Core) {
        try {
            val r = remoteWin
            val p = previewWin
            if (r != null && r !== boundRemoteWin) {
                c.nativeVideoWindowId = r
                boundRemoteWin = r
            }
            if (p != null && p !== boundPreviewWin) {
                c.nativePreviewWindowId = p
                boundPreviewWin = p
            }
        } catch (e: Exception) {
            Log.w(TAG, "bindVideoWindows: ${e.message}")
        }
    }

    /* Refreshes Linphone's camera device list if needed and picks Echo Show 5's front camera (never StaticImage). */
    private fun ensureFrontCamera(c: Core) {
        try {
            var devs = c.videoDevicesList
            if (devs.none { !it.contains("StaticImage", true) }) {
                c.reloadVideoDevices()
                devs = c.videoDevicesList
            }
            val pick = devs.firstOrNull { !it.contains("StaticImage", true) && (it.contains("front", true) || it.contains("0")) }
                ?: devs.firstOrNull { !it.contains("StaticImage", true) }
            if (pick != null && c.videoDevice != pick) c.videoDevice = pick
            Log.i(TAG, "sip video dev=${c.videoDevice} all=[${devs.joinToString()}]")
        } catch (e: Exception) {
            Log.w(TAG, "ensureFrontCamera: ${e.message}")
        }
    }

    /* Guards against libmsandroidcamera2.so native crash when HAL metadata lacks AE FPS ranges (or permission missing). */
    private fun canSendVideo(ctx: Context): Boolean {
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "sip video: missing CAMERA permission")
            return false
        }
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as AndroidCameraManager
            val ids = cm.cameraIdList
            val id = ids.firstOrNull()
            if (id == null) {
                Log.w(TAG, "sip video: no Camera2 device exposed by HAL")
                return false
            }
            val fps = cm.getCameraCharacteristics(id).get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            val ok = fps != null && fps.isNotEmpty()
            Log.i(TAG, "sip video: cam=$id fpsRanges=${fps?.size ?: -1} ok=$ok")
            ok
        } catch (e: Exception) {
            Log.w(TAG, "sip video camera check: ${e.message}")
            false
        }
    }

    /* Waits briefly for CallActivity TextureViews to lay out and attach their SurfaceTextures before media setup. */
    private fun whenCallUiReady(needSurfaces: Boolean, attempt: Int = 0, block: () -> Unit) {
        if (!inCall) return
        val act = activeCallActivity
        val surfacesOk = !needSurfaces || (remoteWin?.isAvailable == true && previewWin?.isAvailable == true)
        if (act != null && surfacesOk) {
            block()
        } else if (attempt < 24) {
            main.postDelayed({ whenCallUiReady(needSurfaces, attempt + 1, block) }, 50L)
        } else if (act != null) {
            Log.w(TAG, "sip: proceeding without full TextureView surfaces (remote=${remoteWin?.isAvailable} local=${previewWin?.isAvailable})")
            block()
        }
    }

    fun toggleVideo(ctx: Context): Boolean {
        val c = core ?: return localVideoOn
        val call = c.currentCall ?: return localVideoOn
        val want = !localVideoOn
        if (want) {
            if (!canSendVideo(ctx)) {
                val msg = if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    "Allow Camera permission in Settings to send video"
                else "Camera unavailable right now (restart Echo if camera crashed)"
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                callStatus = msg
                onCallUiUpdate?.invoke(msg, true, false)
                Bus.post { it.onProblem("Camera unavailable right now", "confused") }
                return localVideoOn
            }
            VoiceService.instance?.stopCamera(900L)
            ensureFrontCamera(c)
            bindVideoWindows(c)
        }
        val params = c.createCallParams(call) ?: return localVideoOn
        params.isVideoEnabled = want || (call.remoteParams?.isVideoEnabled == true && call.currentParams.videoDirection == MediaDirection.RecvOnly)
        if (want) {
            params.isVideoEnabled = true
            params.videoDirection = MediaDirection.SendRecv
        } else {
            // Stop sending Echo camera; keep receiving remote video if iPhone is still sending, else disable video completely
            val remoteSending = call.remoteParams?.isVideoEnabled == true &&
                (call.remoteParams?.videoDirection == MediaDirection.SendRecv || call.remoteParams?.videoDirection == MediaDirection.SendOnly)
            if (remoteSending) {
                params.isVideoEnabled = true
                params.videoDirection = MediaDirection.RecvOnly
            } else {
                params.isVideoEnabled = false
                params.videoDirection = MediaDirection.Inactive
            }
        }
        localVideoOn = want
        call.update(params)
        onVideoStateChanged?.invoke(localVideoOn, remoteVideoOn)
        return want
    }

    fun startOutgoing(ctx: Context, contact: CallBook.Contact, video: Boolean = false) {
        appCtx = ctx.applicationContext
        runOnMain {
            if (inCall) return@runOnMain
            if (core == null) initCore(appCtx!!)
            val c = core ?: return@runOnMain
            if (!CallBook.hasSipAccount(ctx)) {
                Bus.post { it.onProblem("Set Echo SIP account in Settings -> Calls", "sad") }
                return@runOnMain
            }
            val recvVideo = video
            val useVideo = video && canSendVideo(ctx)
            if (useVideo) {
                VoiceService.instance?.stopCamera(900L)
                ensureFrontCamera(c)
            } else if (recvVideo) {
                VoiceService.instance?.stopCamera()
                Toast.makeText(ctx, "Echo camera unavailable — starting receive-only video", Toast.LENGTH_LONG).show()
            }
            stopRing()
            incoming = null
            Bus.post { it.onIncomingCall(null, false) }
            inCall = true
            localVideoOn = useVideo
            remoteVideoOn = recvVideo
            VoiceService.instance?.pauseForCall(true)
            callStatus = when {
                useVideo -> "Preparing video..."
                recvVideo -> "Connecting video (recv-only)..."
                else -> "Preparing audio..."
            }
            launchCallUi(ctx, contact.name, outgoing = true, video = recvVideo)
            whenCallUiReady(needSurfaces = recvVideo) {
                try {
                    bindVideoWindows(c)
                    val uri = CallBook.sipUri(contact.sip, CallBook.sipDomain(ctx))
                    val target = Factory.instance().createAddress(uri)
                    if (target == null) {
                        callStatus = "Invalid SIP address"
                        onCallUiUpdate?.invoke(callStatus, false, true)
                        inCall = false; localVideoOn = false; remoteVideoOn = false
                        VoiceService.instance?.pauseForCall(false)
                        main.postDelayed({ activeCallActivity?.finish() }, 1200L)
                        return@whenCallUiReady
                    }
                    val params = c.createCallParams(null)?.apply {
                        isAudioEnabled = true
                        isVideoEnabled = recvVideo
                        if (recvVideo) videoDirection = if (useVideo) MediaDirection.SendRecv else MediaDirection.RecvOnly
                    }
                    val placed = if (params != null) c.inviteAddressWithParams(target, params) else c.inviteAddress(target)
                    if (placed == null) {
                        callStatus = "Could not start SIP call"
                        onCallUiUpdate?.invoke(callStatus, false, true)
                        inCall = false; localVideoOn = false; remoteVideoOn = false
                        VoiceService.instance?.pauseForCall(false)
                        main.postDelayed({ activeCallActivity?.finish() }, 1200L)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "sip invite error", e)
                    callStatus = "Call error: ${e.message}"
                    onCallUiUpdate?.invoke(callStatus, false, true)
                    inCall = false; localVideoOn = false; remoteVideoOn = false
                    VoiceService.instance?.pauseForCall(false)
                    main.postDelayed({ activeCallActivity?.finish() }, 1200L)
                }
            }
        }
    }

    fun answerIncoming(ctx: Context, video: Boolean? = null) {
        appCtx = ctx.applicationContext
        runOnMain {
            val inc = incoming ?: return@runOnMain
            stopRing()
            incoming = null
            Bus.post { it.onIncomingCall(null, false) }
            if (inCall) return@runOnMain
            val recvVideo = (video ?: inc.isVideo)
            val useVideo = recvVideo && canSendVideo(ctx)
            if (useVideo) {
                VoiceService.instance?.stopCamera(900L)
                core?.let { ensureFrontCamera(it) }
            } else if (recvVideo) {
                VoiceService.instance?.stopCamera()
            }
            inCall = true
            localVideoOn = useVideo
            remoteVideoOn = recvVideo
            VoiceService.instance?.pauseForCall(true)
            callStatus = if (recvVideo) "Connecting video..." else "Connecting audio..."
            launchCallUi(ctx, inc.caller, outgoing = false, video = recvVideo)
            whenCallUiReady(needSurfaces = recvVideo) {
                try {
                    val c = core
                    if (c != null) bindVideoWindows(c)
                    val params = c?.createCallParams(inc.call)?.apply {
                        isAudioEnabled = true
                        isVideoEnabled = recvVideo
                        if (recvVideo) videoDirection = if (useVideo) MediaDirection.SendRecv else MediaDirection.RecvOnly
                    }
                    if (params != null) inc.call.acceptWithParams(params) else inc.call.accept()
                } catch (e: Exception) {
                    Log.w(TAG, "sip accept error", e)
                    inCall = false; localVideoOn = false; remoteVideoOn = false
                    VoiceService.instance?.pauseForCall(false)
                    activeCallActivity?.finish()
                }
            }
        }
    }

    fun declineIncoming() {
        runOnMain {
            stopRing()
            val inc = incoming
            incoming = null
            Bus.post { it.onIncomingCall(null, false) }
            try { inc?.call?.decline(Reason.Declined) } catch (_: Exception) {}
        }
    }

    fun setMicMuted(muted: Boolean) {
        runOnMain {
            try { core?.currentCall?.microphoneMuted = muted } catch (_: Exception) {}
        }
    }

    fun updateMicGain(ctx: Context) {
        val db = CallBook.callMicGainDb(ctx).toFloat()
        runOnMain {
            try { core?.micGainDb = db } catch (_: Exception) {}
        }
    }

    fun endCall() {
        runOnMain {
            stopRing()
            try {
                val c = core
                val cur = c?.currentCall
                if (cur != null) cur.terminate()
                else {
                    activeCallActivity?.finish()
                    inCall = false
                    VoiceService.instance?.pauseForCall(false)
                }
            } catch (_: Exception) {
                activeCallActivity?.finish()
                inCall = false
                VoiceService.instance?.pauseForCall(false)
            }
        }
    }

    fun onCallActivityClosed() {
        onCallUiUpdate = null
        onVideoStateChanged = null
        remoteWin = null
        previewWin = null
        boundRemoteWin = null
        boundPreviewWin = null
        activeCallActivity = null
        runOnMain {
            try {
                core?.nativeVideoWindowId = null
                core?.nativePreviewWindowId = null
            } catch (_: Exception) {}
            val hasCalls = (core?.callsNb ?: 0) > 0
            if (hasCalls) {
                try { core?.currentCall?.terminate() } catch (_: Exception) {}
            } else {
                inCall = false
                localVideoOn = false
                remoteVideoOn = false
                abandonCallFocus(appCtx)
                appCtx?.let { Sound.setCallBoost(it, 0) }
                VoiceService.instance?.pauseForCall(false)
            }
        }
    }

    private fun launchCallUi(ctx: Context, caller: String, outgoing: Boolean, video: Boolean = false) {
        val i = Intent(ctx, CallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("caller", caller)
            .putExtra("outgoing", outgoing)
            .putExtra("video", video)
        ctx.startActivity(i)
    }

    @Suppress("DEPRECATION")
    private fun wakeScreen(ctx: Context) {
        try {
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "AT:CallRing")
            wl.acquire(10_000L)
        } catch (_: Exception) {}
    }

    private fun startRing(ctx: Context) {
        stopRing()
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ringtone = RingtoneManager.getRingtone(ctx, uri)?.also { it.play() }
        } catch (e: Exception) {
            Log.w(TAG, "ringtone failed: ${e.message}")
        }
    }

    private fun stopRing() {
        main.removeCallbacks(stopRingTask)
        try { ringtone?.stop() } catch (_: Exception) {}
        ringtone = null
    }
}
