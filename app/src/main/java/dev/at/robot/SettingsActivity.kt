package dev.at.robot

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.net.NetworkInterface

/* AT's settings: three taps in the top right corner, then "Settings". Tabs on the left (Sound, Voice, Chat, Screen,
 * Device), their options on the right; every change is kept at once. Back, or Done, goes back to her face. Built in
 * code, black and cyan like her face. */
class SettingsActivity : Activity() {
    private lateinit var content: LinearLayout
    private val tabs = mutableListOf<TextView>()
    private var earsChanged = false            // the microphone or wake settings: her ears start again on leaving
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }

    private val names = listOf("Sound", "Voice", "Chat", "Calls", "Screen", "Device")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Sound.start(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.BLACK) }
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(12), dp(6), dp(10)) }
        side.addView(TextView(this).apply {
            text = "Settings"; setTextColor(CYAN); textSize = 20f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(10), 0, 0, dp(10))
        })
        names.forEachIndexed { i, n ->
            val t = TextView(this).apply {
                text = n; textSize = 16f; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { show(i) }
            }
            tabs += t
            side.addView(t, LinearLayout.LayoutParams(dp(130), dp(35)).apply { bottomMargin = dp(3) })
        }
        side.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        side.addView(button("Done", primary = true) { finish() }, LinearLayout.LayoutParams(dp(130), dp(40)))
        root.addView(side, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(View(this).apply { setBackgroundColor(0xFF1C2026.toInt()) }, LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT))
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(24)) }
        root.addView(ScrollView(this).apply { addView(content); isVerticalScrollBarEnabled = false },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)
        show(intent.getIntExtra("tab", 0).coerceIn(0, names.lastIndex))
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onResume() { super.onResume(); Bus.atFront = true }

    override fun onPause() {
        super.onPause()
        Bus.atFront = false
        if (earsChanged && isFinishing) {                    // her ears again, with the new microphone or sensitivity
            earsChanged = false
            val app = applicationContext
            app.stopService(Intent(app, VoiceService::class.java))
            android.os.Handler(mainLooper).postDelayed({ app.startForegroundService(Intent(app, VoiceService::class.java)) }, 1500)
        }
    }

    private fun show(i: Int) {
        tabs.forEachIndexed { k, t ->
            t.setTextColor(if (k == i) Color.BLACK else 0xFFC9CED6.toInt())
            t.background = if (k == i) round(CYAN, 20) else null
        }
        content.removeAllViews()
        when (i) { 0 -> sound(); 1 -> voice(); 2 -> chat(); 3 -> calls(); 4 -> screen(); else -> device() }
    }

    // ---------------------------------------------------------------- the tabs

    private fun sound() {
        header("Volume")
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        slider("Media", 0, max, audio.getStreamVolume(AudioManager.STREAM_MUSIC), { "${it * 100 / max}%" }) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, it, 0)
        }
        toggle("Sound effects (soft, 25%)", Settings.sfx(this)) { Settings.setSfx(this, it) }
        toggle("Hear me over music (echo cancelling)", Settings.echoCancel(this)) { Settings.setEchoCancel(this, it) }
        note("While music plays she takes the music out of what she hears, so \"Hey A T\" works without turning it down.")
        header("Equaliser")
        if (!Sound.available()) { note("This Android has no equaliser for all sound."); return }
        toggle("Equaliser on", Sound.enabled(this)) { Sound.setEnabled(this, it) }
        val (lo, hi) = Sound.range()
        val bands = mutableListOf<Pair<SeekBar, TextView>>()
        val presets = Sound.presets()
        if (presets.isNotEmpty()) choices(presets, -1) { p ->
            Sound.usePreset(this, p)
            bands.forEachIndexed { b, (s, v) -> s.progress = (Sound.band(this, b) - lo) / 100; v.text = db(Sound.band(this, b)) }
        }
        for (b in 0 until Sound.bands()) {
            val hz = Sound.centreHz(b)
            bands += slider(if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz", 0, (hi - lo) / 100, (Sound.band(this, b) - lo) / 100,
                { db(lo + it * 100) }) { Sound.setBand(this, b, lo + it * 100) }
        }
        header("Boost")
        slider("Bass", 0, 20, Sound.bassLevel(this) / 50, { if (it == 0) "off" else "${it * 5}%" }) { Sound.setBass(this, it * 50) }
        slider("Loudness", 0, 10, Sound.loudness(this) / 100, { if (it == 0) "off" else "+$it dB" }) { Sound.setLoudness(this, it * 100) }
        row(button("Reset sound") { Sound.reset(this); show(0) })
    }

    private fun voice() {
        header("Her voice")
        val voices = listOf("Buddy" to "Buddy (cute)", "Leda" to "Leda", "Charon" to "Charon (male)")
        choices(voices.map { it.second }, voices.indexOfFirst { it.first == Settings.geminiVoice(this) }) {
            Settings.setGeminiVoice(this, voices[it].first)
        }
        if (Settings.geminiVoice(this) == "Buddy")
            slider("Cuteness", 0, 10, (Settings.buddySemitones(this) * 2).toInt(), { if (it == 0) "natural" else "+%.1f".format(it / 2f) }) { Settings.setBuddySemitones(this, it / 2f) }
        row(button("Hear it") { VoiceService.instance?.say("Hi! I'm A T. This is how I sound.") })
        header("Wake word")
        val owner = Settings.ownerName(this)
        info("Your name (owner)", owner.ifEmpty { "Not set" })
        row(button(if (owner.isEmpty()) "Set my name" else "Edit my name") { ownerNameDialog() })
        val tr = getSharedPreferences("voiceprint", 0).getFloat("threshold", 0f) > 0f
        note(if (tr) "Trained on your voice. Say \"Hey A T\"." else "Not trained on your voice yet: she only wakes on the general model.")
        slider("Sensitivity", 0, 30, ((Settings.sensitivity(this) - 0.5f) / 0.05f).toInt(), {
            val v = 0.5f + it * 0.05f
            "%.2f".format(v) + when { v < 0.85f -> "  strict"; v > 1.25f -> "  easy"; else -> "" }
        }) { Settings.setSensitivity(this, 0.5f + it * 0.05f); earsChanged = true }
        val presets = listOf(8f to "Desk (8\u00D7)", 12f to "Room (12\u00D7)", 16f to "Far-field (16\u00D7)")
        val curGain = Settings.micGain(this)
        choices(presets.map { it.second }, presets.indices.minByOrNull { kotlin.math.abs(presets[it].first - curGain) } ?: 0) {
            Settings.setMic(this, null, presets[it].first); earsChanged = true; show(1)
        }
        slider("Mic boost", 1, 16, Settings.micGain(this).toInt(), { "×$it" }) { Settings.setMic(this, null, it.toFloat()); earsChanged = true }
        toggle("Beep when she listens", Settings.chirp(this)) { Settings.setChirp(this, it) }
        row(button("Train my voice", primary = true) { finish(); VoiceService.instance?.startTraining() })
        note("Higher sensitivity or boost: she wakes more easily, and by mistake more often.")
    }

    private fun chat() {
        header("Conversation")
        header("Follow-up listening")
        val fModes = listOf("smart" to "Smart (after questions)", "always" to "Always", "off" to "Off")
        val curF = Settings.followUpMode(this)
        choices(fModes.map { it.second }, fModes.indexOfFirst { it.first == curF }.coerceAtLeast(0)) {
            Settings.setFollowUpMode(this, fModes[it].first)
        }
        note("Smart keeps the mic open (~14 s) only when she asks you a question, so casual room chatter isn't answered.")
        val waits = listOf(1000 to "Quick (1s)", 1600 to "Normal (1.6s)", 2400 to "Patient (2.4s)")
        val curW = Settings.speechWaitMs(this)
        choices(waits.map { it.second }, waits.indices.minByOrNull { kotlin.math.abs(waits[it].first - curW) } ?: 1) {
            Settings.setSpeechWaitMs(this, waits[it].first)
        }
        note("Pause before she starts thinking (Patient gives more time to breathe or think mid-sentence).")
        header("Language she replies in")
        val langs = listOf("auto" to "Same as mine", "en" to "English", "hi" to "Hindi", "hinglish" to "Hinglish")
        choices(langs.map { it.second }, langs.indexOfFirst { it.first == Settings.language(this) }) { Settings.setLanguage(this, langs[it].first) }
        header("Calendar")
        val calU = Settings.calendarUrl(this)
        info("Calendar JSON URL", if (calU.isEmpty()) "Not set (using Echo + HA)" else "Set")
        row(button(if (calU.isEmpty()) "Set calendar URL" else "Edit calendar URL") { calendarUrlDialog() })
        header("Memory")
        val factCount = Notes.facts(this).size
        val epCount = Notes.episodes(this).size
        info("Saved memories", "$factCount facts \u00B7 $epCount recent sessions")
        row(
            button("Manage memories", primary = true) { memoryDialog() },
            button("Forget session") { VoiceService.instance?.forget(); toast("Forgotten") }
        )
    }

    private fun calls() {
        header("Echo SIP Account (Linphone)")
        val addr = CallBook.echoSipAddress(this)
        info("Echo SIP address", addr.ifEmpty { "Not set" })
        info("Registration status", CallManager.regState)
        note("Install the free Linphone app on your iPhone (App Store) and create two free @sip.linphone.org accounts: one for Echo, one for your iPhone.")
        row(
            button(if (addr.isEmpty()) "Set SIP account" else "Edit SIP account", primary = true) { sipAccountDialog() },
            button("Reconnect") {
                CallManager.refreshAccount(this)
                toast("Connecting SIP...")
                content.postDelayed({ if (!isFinishing && !isDestroyed) show(3) }, 1200)
            }
        )
        if (addr.isNotEmpty()) {
            row(
                button("Copy SIP address") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("AT Echo SIP Address", addr))
                    toast("Copied $addr")
                },
                button("Sign out") {
                    CallBook.clearSipAccount(this)
                    CallManager.refreshAccount(this)
                    toast("Cleared SIP account")
                    show(3)
                }
            )
        }
        toggle("Auto-answer (Drop-In)", CallBook.autoAnswer(this)) { CallBook.setAutoAnswer(this, it) }
        note("Off: Echo rings with Answer / Decline buttons. On: answers incoming SIP calls automatically.")
        slider("Default call volume", 0, 4, (CallBook.callVolumePct(this) / 20 - 1).coerceIn(0, 4), { "${(it + 1) * 20}%" }) {
            val pct = (it + 1) * 20
            CallBook.setCallVolumePct(this, pct)
            if (CallManager.inCall) CallManager.applyCallVolume(this, pct)
        }
        slider("Call mic boost", 0, 18, CallBook.callMicGainDb(this), { "+${it} dB" }) {
            CallBook.setCallMicGainDb(this, it)
            CallManager.updateMicGain(this)
        }

        header("Contacts (Echo <-> iPhone)")
        row(button("+ Add contact", primary = true) { addContactDialog() })
        val list = CallBook.contacts(this)
        if (list.isEmpty()) {
            note("No contacts yet. Add your name and your iPhone Linphone username (e.g. alex or alex@sip.linphone.org).")
        } else {
            for (c in list) {
                info(c.name, c.sip)
                row(
                    button("Call") { finish(); CallManager.startOutgoing(this, c) },
                    button("Remove") { CallBook.remove(this, c.name); show(3) }
                )
            }
        }
    }

    private fun sipAccountDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val userIn = EditText(this).apply {
            hint = "Linphone username (e.g. at_echo_01)"
            setText(CallBook.sipUser(this@SettingsActivity))
            setSingleLine()
        }
        val passIn = EditText(this).apply {
            hint = "SIP password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(CallBook.sipPassword(this@SettingsActivity))
            setSingleLine()
        }
        box.addView(userIn)
        box.addView(passIn)
        AlertDialog.Builder(this)
            .setTitle("Echo Linphone SIP Account")
            .setView(box)
            .setPositiveButton("Save & Connect") { _, _ ->
                if (CallBook.setSipAccount(this, userIn.text.toString(), passIn.text.toString())) {
                    CallManager.refreshAccount(this)
                    toast("Saved · Connecting SIP...")
                    content.postDelayed({ if (!isFinishing && !isDestroyed) show(3) }, 1200)
                } else toast("Enter both username and password")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun memoryDialog() {
        val facts = Notes.facts(this)
        val eps = Notes.episodes(this)
        if (facts.isEmpty() && eps.isEmpty()) { toast("No saved memories yet"); return }
        val fmt = java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH)
        val entries = mutableListOf<Pair<String, () -> Unit>>()
        facts.forEachIndexed { idx, f -> entries += "Fact: $f" to { Notes.deleteFactAt(this, idx) } }
        eps.forEachIndexed { idx, e ->
            val d = if (e.ts > 0L) fmt.format(java.util.Date(e.ts)) else "Recent"
            entries += "Session ($d): ${e.summary}" to { Notes.deleteEpisodeAt(this, idx) }
        }
        val labels = entries.map { "${it.first}  (tap to delete)" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Saved Memories")
            .setItems(labels) { _, which ->
                entries[which].second()
                toast("Deleted")
                show(2)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun ownerNameDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val nameIn = EditText(this).apply { hint = "Your first name (e.g. Alex)"; setText(Settings.ownerName(this@SettingsActivity)); setSingleLine() }
        box.addView(nameIn)
        AlertDialog.Builder(this)
            .setTitle("Owner Name")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                Settings.setOwnerName(this, nameIn.text.toString())
                toast("Saved"); show(1)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun addContactDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val nameIn = EditText(this).apply { hint = "Name (e.g. Alex)"; setSingleLine() }
        val sipIn = EditText(this).apply { hint = "iPhone Linphone username (e.g. alex)"; setSingleLine() }
        box.addView(nameIn)
        box.addView(sipIn)
        AlertDialog.Builder(this)
            .setTitle("Add SIP Contact")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                if (CallBook.addOrUpdate(this, nameIn.text.toString(), sipIn.text.toString())) {
                    toast("Saved ${nameIn.text.toString().trim()}"); show(3)
                } else toast("Enter both name and SIP username")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun calendarUrlDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val urlIn = EditText(this).apply { hint = "https://script.google.com/macros/s/.../exec"; setText(Settings.calendarUrl(this@SettingsActivity)); setSingleLine() }
        box.addView(urlIn)
        AlertDialog.Builder(this)
            .setTitle("Calendar Feed URL")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> Settings.setCalendarUrl(this, urlIn.text.toString()); toast("Saved"); show(2) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun haDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(12), dp(20), dp(4)) }
        val urlIn = EditText(this).apply { hint = "http://192.168.1.10:8123"; setText(Settings.haUrl(this@SettingsActivity)); setSingleLine() }
        val tokIn = EditText(this).apply { hint = "Home Assistant Long-Lived Access Token"; setText(Settings.haToken(this@SettingsActivity)); setSingleLine() }
        box.addView(urlIn); box.addView(tokIn)
        AlertDialog.Builder(this)
            .setTitle("Home Assistant")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                Settings.setHaUrl(this, urlIn.text.toString())
                Settings.setHaToken(this, tokIn.text.toString())
                toast("Saved"); show(5)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun screen() {
        header("Brightness")
        toggle("Auto brightness (light sensor)", Settings.autoBrightness(this)) { Settings.setAutoBrightness(this, it); show(4) }
        if (Settings.autoBrightness(this)) note("She dims in a dark room and brightens in daylight.")
        else if (android.provider.Settings.System.canWrite(this)) {
            val cr = contentResolver
            val now = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128)
            slider("Brightness", 5, 255, now, { "${it * 100 / 255}%" }) {
                android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
                android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, it)
            }
        } else {
            note("AT needs permission to change the brightness.")
            row(button("Allow") {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            })
        }
        header("Theme")
        val themes = listOf("modern" to "Modern studio", "kids" to "Kids storybook")
        choices(themes.map { it.second }, themes.indexOfFirst { it.first == Settings.theme(this) }) { Settings.setTheme(this, themes[it].first) }
        note("Modern keeps a calm minimalist studio & StandBy clock; Kids keeps the playful cottage & hills.")
        header("Look")
        val looks = listOf("buddy" to "Buddy (character)", "eyes" to "Classic eyes")
        choices(looks.map { it.second }, looks.indexOfFirst { it.first == Settings.look(this) }) { Settings.setLook(this, looks[it].first) }
        note("Buddy lives in her little world and plays by herself when you are away.")
        header("Outfit")
        val outfits = listOf("auto" to "Auto", "none" to "None", "hat" to "Party hat", "santa" to "Santa hat", "scarf" to "Scarf", "bow" to "Bow", "glasses" to "Sunglasses")
        choices(outfits.map { it.second }, outfits.indexOfFirst { it.first == Settings.outfit(this) }) { Settings.setOutfit(this, outfits[it].first) }
        note("Auto matches weather and seasons (rain, cold, Christmas, birthdays).")
        header("Clock")
        val delays = listOf(60 to "After 1 min", 300 to "After 5 min", 900 to "After 15 min", 0 to "Never")
        choices(delays.map { it.second }, delays.indexOfFirst { it.first == Settings.clockDelay(this) }) { Settings.setClockDelay(this, delays[it].first) }
        note("When nobody has touched her for this long, her face makes room for the big clock.")
    }

    private fun device() {
        header("About")
        val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        info("Project", "AT Home Assistant (v$v)")
        info("Author", "Aaryan Tyagi")
        info("Voice", "Gemini Live, ${Settings.geminiVoice(this)}")
        info("Gemini key", if (Settings.key(this).isNotBlank()) "set" else "not set")
        info("Wi-Fi address", ip() ?: "not connected")
        Place.known(this)?.let { info("Location", listOf(it.city, it.region).filter { s -> s.isNotBlank() }.joinToString(", ")) }
        Keeper.lastCrash(this)?.let { header("Last problem"); note(it.lines().take(4).joinToString("\n")) }
        header("Smart Home (Home Assistant)")
        val haU = Settings.haUrl(this)
        info("HA URL", haU.ifEmpty { "Not set" })
        info("HA Token", if (Settings.haToken(this).isNotBlank()) "set" else "not set")
        row(
            button(if (haU.isEmpty()) "Setup Home Assistant" else "Edit HA", primary = true) { haDialog() },
            button("Test HA") {
                toast("Testing HA...")
                Thread {
                    val (ok, msg) = SmartHome.testConnection(this)
                    runOnUiThread { if (!isFinishing && !isDestroyed) toast(if (ok) msg else "HA error: $msg") }
                }.start()
            }
        )
        header("Echo")
        row(button("Wi-Fi") { open(android.provider.Settings.ACTION_WIFI_SETTINGS) },
            button("Bluetooth") { open(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS) },
            button("Android settings") { open(android.provider.Settings.ACTION_SETTINGS) })
        row(button("Restart her ears") { earsChanged = true; finish() })
    }

    // ---------------------------------------------------------------- building blocks

    private fun header(s: String) = content.addView(TextView(this).apply {
        text = s.uppercase(); setTextColor(CYAN); textSize = 12f; letterSpacing = 0.12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, dp(14), 0, dp(6))
    })

    private fun note(s: String) = content.addView(TextView(this).apply {
        text = s; setTextColor(0xFF8A9199.toInt()); textSize = 13f; setPadding(0, dp(2), 0, dp(6))
    })

    private fun info(k: String, v: String) = content.addView(LinearLayout(this).apply {
        addView(TextView(context).apply { text = k; setTextColor(0xFFC9CED6.toInt()); textSize = 15f }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply { text = v; setTextColor(Color.WHITE); textSize = 15f })
        setPadding(0, dp(5), 0, dp(5))
    })

    private fun slider(name: String, min: Int, max: Int, value: Int, fmt: (Int) -> String, set: (Int) -> Unit): Pair<SeekBar, TextView> {
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        line.addView(TextView(this).apply { text = name; setTextColor(0xFFE6E9EE.toInt()); textSize = 15f }, LinearLayout.LayoutParams(dp(110), -2))
        val shown = TextView(this).apply { text = fmt(value); setTextColor(CYAN); textSize = 14f; gravity = Gravity.END }
        val bar = SeekBar(this).apply {
            this.max = max - min; progress = value - min
            progressTintList = ColorStateList.valueOf(CYAN); thumbTintList = ColorStateList.valueOf(CYAN)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF3A4048.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { shown.text = fmt(p + min); if (user) set(p + min) }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        line.addView(bar, LinearLayout.LayoutParams(0, dp(40), 1f))
        line.addView(shown, LinearLayout.LayoutParams(dp(84), -2))
        content.addView(line)
        return bar to shown
    }

    private fun toggle(name: String, on: Boolean, set: (Boolean) -> Unit) = content.addView(Switch(this).apply {
        text = name; textSize = 15f; setTextColor(0xFFE6E9EE.toInt()); isChecked = on
        thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(CYAN, 0xFF9AA0A8.toInt()))
        trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0xFF1E6F80.toInt(), 0xFF3A4048.toInt()))
        setPadding(0, dp(6), 0, dp(6))
        setOnCheckedChangeListener { _, c -> set(c) }
    })

    /* one of a few, as pills in a row (scrolls sideways when there are many) */
    private fun choices(items: List<String>, selected: Int, pick: (Int) -> Unit) {
        val line = LinearLayout(this)
        val pills = items.mapIndexed { i, s ->
            TextView(this).apply {
                text = s; textSize = 14f; gravity = Gravity.CENTER; setPadding(dp(14), 0, dp(14), 0)
                line.addView(this, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(8) })
            }
        }
        fun mark(sel: Int) = pills.forEachIndexed { k, p ->
            p.setTextColor(if (k == sel) Color.BLACK else 0xFFE6E9EE.toInt())
            p.background = if (k == sel) round(CYAN, 18) else round(0xFF22262D.toInt(), 18)
        }
        mark(selected)
        pills.forEachIndexed { i, p -> p.setOnClickListener { mark(i); pick(i) } }
        content.addView(HorizontalScrollView(this).apply { addView(line); isHorizontalScrollBarEnabled = false; setPadding(0, dp(4), 0, dp(6)) })
    }

    private fun button(s: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 14f; stateListAnimator = null
        setTextColor(if (primary) Color.BLACK else 0xFFE6E9EE.toInt())
        background = round(if (primary) CYAN else 0xFF22262D.toInt(), 20)
        setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { click() }
    }

    private fun row(vararg views: View) = content.addView(LinearLayout(this).apply {
        setPadding(0, dp(8), 0, dp(4))
        views.forEach { addView(it, LinearLayout.LayoutParams(-2, dp(40)).apply { rightMargin = dp(10) }) }
    })

    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun db(mB: Int) = (if (mB > 0) "+" else "") + "%.0f dB".format(mB / 100f)
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    private fun open(action: String) { try { startActivity(Intent(action)) } catch (e: Exception) { toast("Not on this Echo") } }

    private fun ip(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address }?.hostAddress
    } catch (e: Exception) { null }

    companion object { private const val CYAN = 0xFF2BE4FF.toInt() }
}
