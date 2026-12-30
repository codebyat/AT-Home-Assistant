package dev.at.robot

import android.content.Context

/* AT's settings, in her private storage only. Keys are set once from a PC and never shown on screen or logged:
 *   adb shell am start -n dev.at.robot/.MainActivity --es gemini_key <key>
 *   adb shell am start -n dev.at.robot/.MainActivity --es azure_key <key> --es azure_region centralindia
 *   adb shell am start -n dev.at.robot/.MainActivity --es voice azure|gemini|google */
object Settings {
    private const val FILE = "at"
    private fun p(c: Context) = c.getSharedPreferences(FILE, 0)
    private fun get(c: Context, k: String, d: String) = p(c).getString(k, d) ?: d
    private fun put(c: Context, k: String, v: String) = p(c).edit().putString(k, v.trim()).apply()

    fun key(c: Context) = get(c, "gemini_key", "")
    fun setKey(c: Context, k: String) = put(c, "gemini_key", k)
    fun model(c: Context) = get(c, "model", DEFAULT_MODEL)
    fun setModel(c: Context, m: String) = put(c, "model", m)

    fun azureKey(c: Context) = get(c, "azure_key", "")
    fun azureRegion(c: Context) = get(c, "azure_region", "")
    fun setAzure(c: Context, k: String, region: String) { put(c, "azure_key", k); put(c, "azure_region", region) }
    /* the voice: azure once its key is set, else gemini; google if chosen */
    // (gemini: its speech preview's free allowance runs out after a few replies a day, so it is no default)
    fun voice(c: Context): String = get(c, "voice", "").ifBlank { if (azureKey(c).isNotBlank()) "azure" else "google" }
    fun setVoice(c: Context, v: String) = put(c, "voice", v)
    fun geminiVoice(c: Context) = get(c, "gemini_voice", "Buddy")
    /* the voice Gemini speaks with (Buddy is Laomedeia, upbeat, made cuter: a style and a higher pitch) */
    fun liveVoice(c: Context) = geminiVoice(c).let { if (it == "Buddy") "Laomedeia" else it }
    fun voicePitch(c: Context): Float = if (geminiVoice(c) == "Buddy") Math.pow(2.0, p(c).getFloat("buddy_semitones", 2.5f) / 12.0).toFloat() else 1f
    fun buddySemitones(c: Context) = p(c).getFloat("buddy_semitones", 2.5f)
    fun setBuddySemitones(c: Context, s: Float) = p(c).edit().putFloat("buddy_semitones", s.coerceIn(0f, 5f)).apply()
    fun voiceStyle(c: Context) = if (geminiVoice(c) == "Buddy")
        "\nYour voice: you are a squishy, cute little cartoon character. Speak bright, bubbly and playful, a little childlike, with a smile and little giggles now and then, but always natural, never squeaky or silly." else ""
    fun setGeminiVoice(c: Context, v: String) = put(c, "gemini_voice", v)
    fun ttsModel(c: Context) = get(c, "tts_model", "gemini-3.8-flash-lite-tts")
    /* Gemini Live (speech in, speech out): on unless turned off (adb --es brain classic) */
    fun useLive(c: Context) = get(c, "brain", "live") == "live"
    fun setBrain(c: Context, b: String) = put(c, "brain", b)
    // the fastest Live model for this key: first sound 0.7 s (tools/live-test.py, 2026-12-19)
    fun liveModel(c: Context) = get(c, "live_model", "gemini-3.1-flash-live-preview")
    /* the microphone: which input, and how much louder (adb --es mic_source mic --ef mic_gain 8; AT restarts her ears) */
    /* the trained wake word's sensitivity: the threshold times this (more: wakes more easily, and by mistake more) */
    fun sensitivity(c: Context) = p(c).getFloat("sensitivity", 1f)
    fun setSensitivity(c: Context, v: Float) = p(c).edit().putFloat("sensitivity", v.coerceIn(0.5f, 2f)).apply()
    // "unprocessed": on the Echo the others come clipped and smeared once made louder (tools/mic-compare.ps1, 2026-12-19)
    fun micSource(c: Context) = get(c, "mic_source", "unprocessed")
    fun micGain(c: Context) = p(c).getFloat("mic_gain", 8f)
    fun setMic(c: Context, source: String?, gain: Float?) {
        val e = p(c).edit()
        if (source != null) e.putString("mic_source", source)
        if (gain != null && gain > 0) e.putFloat("mic_gain", gain)
        e.apply()
    }

    /* the Settings screen's own (SettingsActivity) */
    fun chirp(c: Context) = p(c).getBoolean("chirp", true)              // the beep when she starts listening
    fun setChirp(c: Context, on: Boolean) = p(c).edit().putBoolean("chirp", on).apply()
    fun followUpMode(c: Context): String {
        val raw = p(c).getString("follow_up_mode", null)
        if (raw == "smart" || raw == "always" || raw == "off") return raw
        return if (p(c).getBoolean("keep_listening", true)) "smart" else "off"
    }
    fun setFollowUpMode(c: Context, m: String) {
        val v = if (m == "smart" || m == "always" || m == "off") m else "smart"
        p(c).edit().putString("follow_up_mode", v).putBoolean("keep_listening", v != "off").apply()
    }
    fun keepListening(c: Context) = followUpMode(c) != "off"
    fun setKeepListening(c: Context, on: Boolean) = setFollowUpMode(c, if (on) "always" else "off")
    fun speechWaitMs(c: Context) = p(c).getInt("speech_wait_ms", 1600).coerceIn(800, 3500)
    fun setSpeechWaitMs(c: Context, ms: Int) = p(c).edit().putInt("speech_wait_ms", ms.coerceIn(800, 3500)).apply()
    fun language(c: Context) = get(c, "language", "auto")             // auto en hi hinglish
    fun setLanguage(c: Context, l: String) = put(c, "language", l)
    fun sfx(c: Context) = p(c).getBoolean("sfx", true)                   // her little sound effects (soft: 25%)
    fun setSfx(c: Context, on: Boolean) = p(c).edit().putBoolean("sfx", on).apply()
    fun echoCancel(c: Context) = p(c).getBoolean("echo_cancel", true)    // hear "hey AT" over music (MusicEars)
    fun setEchoCancel(c: Context, on: Boolean) = p(c).edit().putBoolean("echo_cancel", on).apply()
    fun look(c: Context) = get(c, "look", "buddy")                     // buddy (the character) or eyes (classic)
    fun setLook(c: Context, l: String) = put(c, "look", l)
    fun theme(c: Context) = get(c, "theme", "modern")                  // modern (minimalist studio) or kids (storybook)
    fun setTheme(c: Context, t: String) = put(c, "theme", t)
    fun outfit(c: Context) = get(c, "outfit", "auto")                 // auto, none, hat, santa, scarf, bow, glasses
    fun setOutfit(c: Context, o: String) = put(c, "outfit", o)
    fun autoBrightness(c: Context) = p(c).getBoolean("auto_bright", true)
    fun setAutoBrightness(c: Context, on: Boolean) = p(c).edit().putBoolean("auto_bright", on).apply()
    fun clockDelay(c: Context) = p(c).getInt("clock_delay", 60)        // seconds untouched before the clock; 0 never
    fun setClockDelay(c: Context, s: Int) = p(c).edit().putInt("clock_delay", s).apply()
    fun ownerName(c: Context) = get(c, "owner_name", "")
    fun setOwnerName(c: Context, n: String) = put(c, "owner_name", n.trim())
    fun haUrl(c: Context) = get(c, "ha_url", "")
    fun setHaUrl(c: Context, u: String) = put(c, "ha_url", u.trim().trimEnd('/'))
    fun haToken(c: Context) = get(c, "ha_token", "")
    fun setHaToken(c: Context, t: String) = put(c, "ha_token", t.trim())
    fun calendarUrl(c: Context) = get(c, "calendar_url", "")
    fun setCalendarUrl(c: Context, u: String) = put(c, "calendar_url", u.trim())

    const val DEFAULT_MODEL = "gemini-3.1-flash-lite"
}
