package dev.at.robot

/* Fast, zero-latency deterministic local intent parser fed by an offline closed-grammar Vosk recognizer.
 * Never guesses on partial matches or speech containing "[unk]": uncertain phrases pass straight through to Gemini Live. */
object LocalIntent {
    sealed class Action {
        data class Volume(val level: Int) : Action()         // 0..100, -1 quieter, -2 louder
        data class Brightness(val level: Int) : Action()     // 0..100, -1 dimmer, -2 brighter, -3 auto
        data class Media(val action: String) : Action()      // pause, resume, next, previous
        object StopRinging : Action()
        object TellTime : Action()
        data class DoActivity(val key: String) : Action()
    }

    private val NUM_MAP = mapOf(
        "zero" to 0, "ten" to 10, "twenty" to 20, "thirty" to 30, "forty" to 40,
        "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90,
        "hundred" to 100, "one hundred" to 100, "max" to 100, "full" to 100, "minimum" to 5
    )

    private val PHRASES = listOf(
        // Strict multi-word commands only (single-word tokens cause Vosk false triggers on natural speech)
        // Media controls
        "pause music", "pause the music", "pause song", "stop music", "stop the music",
        "resume music", "continue playing", "unpause music",
        "next song", "next track", "skip song", "skip this song",
        "previous song", "previous track", "last song",
        // Volume controls
        "volume up", "increase volume", "turn volume up",
        "volume down", "decrease volume", "turn volume down",
        "mute volume",
        // Brightness controls
        "brightness up", "increase brightness", "screen brighter",
        "brightness down", "decrease brightness", "dim screen", "screen dimmer",
        "auto brightness", "automatic brightness",
        // Ringing / sleep sounds
        "stop alarm", "stop the alarm", "stop timer", "stop the timer", "stop ringing", "dismiss alarm",
        "stop rain", "stop rain sounds", "stop sleep sounds", "stop white noise",
        // Time
        "what time is it", "whats the time", "what is the time", "tell me the time",
        // Kids-only activities (strict multi-word phrases, ignored in Modern adult mode)
        "go to sleep", "take a nap",
        "watch tv", "watch television",
        "show spiderman costume", "show batman costume", "show superman costume",
        "play football", "go fishing", "blow bubbles", "build blocks", "fly a kite",
        // Parameterized volume / brightness percentages
        "set volume to", "set brightness to", "percent",
        "zero", "ten", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety", "hundred", "one hundred", "max", "full", "minimum"
    )

    val CMD_GRAMMAR: String = run {
        val entries = PHRASES.distinct() + "[unk]"
        "[" + entries.joinToString(", ") { "\"${it.replace("\"", "")}\"" } + "]"
    }

    val BARGE_GRAMMAR: String =
        "[\"stop\", \"quiet\", \"shut up\", \"cancel\", \"never mind\", \"hey a t\", \"hey eighty\", \"hey at\", \"okay a t\", \"okay eighty\", \"[unk]\"]"

    fun parseResultJson(rawJson: String, allowActivities: Boolean = true, minWordConf: Double = 0.72): Action? {
        val j = try { org.json.JSONObject(rawJson) } catch (_: Exception) { return null }
        val txt = j.optString("text", "")
        val res = j.optJSONArray("result")
        if (res != null && res.length() > 0) {
            for (i in 0 until res.length()) {
                val conf = res.optJSONObject(i)?.optDouble("conf", 1.0) ?: 1.0
                if (conf < minWordConf) return null
            }
        }
        return match(txt, allowActivities)
    }

    fun match(raw: String, allowActivities: Boolean = true): Action? {
        val t = raw.lowercase().trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty() || "[unk]" in t) return null

        return when (t) {
            // Media
            "pause music", "pause the music", "pause song", "stop music", "stop the music" -> Action.Media("pause")
            "resume music", "continue playing", "unpause music" -> Action.Media("resume")
            "next song", "next track", "skip song", "skip this song" -> Action.Media("next")
            "previous song", "previous track", "last song" -> Action.Media("previous")

            // Volume
            "volume up", "increase volume", "turn volume up" -> Action.Volume(-2)
            "volume down", "decrease volume", "turn volume down" -> Action.Volume(-1)
            "mute volume" -> Action.Volume(0)

            // Brightness
            "brightness up", "increase brightness", "screen brighter" -> Action.Brightness(-2)
            "brightness down", "decrease brightness", "dim screen", "screen dimmer" -> Action.Brightness(-1)
            "auto brightness", "automatic brightness" -> Action.Brightness(-3)

            // Alarm / timer / rain stop
            "stop alarm", "stop the alarm", "stop timer", "stop the timer", "stop ringing", "dismiss alarm",
            "stop rain", "stop rain sounds", "stop sleep sounds", "stop white noise" -> Action.StopRinging

            // Clock
            "what time is it", "whats the time", "what is the time", "tell me the time" -> Action.TellTime

            else -> matchParameterizedOrActivity(t, allowActivities)
        }
    }

    private fun matchParameterizedOrActivity(t: String, allowActivities: Boolean): Action? {
        if (t.startsWith("set volume to ")) {
            val rest = t.removePrefix("set volume to ").removeSuffix(" percent").trim()
            NUM_MAP[rest]?.let { return Action.Volume(it) }
        }
        if (t.startsWith("set brightness to ")) {
            val rest = t.removePrefix("set brightness to ").removeSuffix(" percent").trim()
            NUM_MAP[rest]?.let { return Action.Brightness(it) }
        }
        if (!allowActivities) return null
        return when (t) {
            "go to sleep", "take a nap" -> Action.DoActivity("sleep")
            "watch tv", "watch television" -> Action.DoActivity("tv")
            "show spiderman costume" -> Action.DoActivity("spiderman")
            "show batman costume" -> Action.DoActivity("batman")
            "show superman costume" -> Action.DoActivity("superman")
            "play football" -> Action.DoActivity("football")
            "go fishing" -> Action.DoActivity("fishing")
            "blow bubbles" -> Action.DoActivity("bubbles")
            "build blocks" -> Action.DoActivity("blocks")
            "fly a kite" -> Action.DoActivity("kite")
            else -> null
        }
    }

    fun isBargeStop(raw: String): Boolean {
        val t = raw.lowercase().trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty() || "[unk]" in t) return false
        return t in setOf("stop", "quiet", "shut up", "cancel", "never mind")
    }

    fun isBargeWake(raw: String): Boolean {
        val t = raw.lowercase().trim().replace(Regex("\\s+"), " ")
        if (t.isEmpty() || "[unk]" in t) return false
        return t in setOf("hey a t", "hey eighty", "hey at", "okay a t", "okay eighty")
    }
}
