package dev.at.robot

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/* Home Assistant LAN REST bridge. Pure OkHttp + org.json, supporting English and Hinglish device aliases. */
object SmartHome {
    data class DeviceState(
        val entityId: String,
        val domain: String,
        val name: String,
        val state: String,
        val rawAttrs: String = "{}",
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    private val JSON_MT = "application/json; charset=utf-8".toMediaType()
    private val SUPPORTED = setOf("light", "switch", "fan", "climate", "cover", "media_player", "scene", "script", "automation")

    private val SYNONYMS = mapOf(
        "pankha" to "fan", "pankhe" to "fan", "ceiling" to "fan",
        "batti" to "light", "bulb" to "light", "lamp" to "light", "lights" to "light", "tubelight" to "light",
        "switch" to "switch", "plug" to "switch", "socket" to "switch", "geyser" to "switch", "charger" to "switch",
        "ac" to "climate", "aircon" to "climate", "cooler" to "climate", "thermostat" to "climate",
        "parda" to "cover", "curtain" to "cover", "curtains" to "cover", "blinds" to "cover",
        "kamra" to "room", "kamre" to "room", "living" to "hall"
    )
    private val STOP_WORDS = setOf("the", "my", "on", "off", "turn", "switch", "ka", "ki", "ke", "chala", "band", "kar", "karo", "do", "please")

    @Volatile private var cachedAt = 0L
    @Volatile private var cachedList: List<DeviceState> = emptyList()

    fun configured(c: Context) = Settings.haUrl(c).isNotBlank() && Settings.haToken(c).isNotBlank()

    fun fetchStates(url0: String, token: String, force: Boolean = false): Pair<List<DeviceState>, String?> {
        val url = url0.trim().trimEnd('/')
        if (url.isBlank() || token.isBlank()) return emptyList<DeviceState>() to "Smart home URL or token not set"
        val now = System.currentTimeMillis()
        if (!force && cachedList.isNotEmpty() && now - cachedAt < 20_000L) return cachedList to null

        return try {
            val req = Request.Builder()
                .url("$url/api/states")
                .header("Authorization", "Bearer $token")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList<DeviceState>() to "Home Assistant HTTP ${resp.code}"
                val arr = JSONArray(resp.body?.string() ?: "[]")
                val out = ArrayList<DeviceState>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("entity_id")
                    val domain = id.substringBefore('.', "")
                    if (domain !in SUPPORTED) continue
                    val attrs = o.optJSONObject("attributes") ?: JSONObject()
                    val fn = attrs.optString("friendly_name").ifBlank { id.substringAfter('.') }
                    out += DeviceState(id, domain, fn, o.optString("state", "unknown"), attrs.toString())
                }
                cachedList = out; cachedAt = now
                out to null
            }
        } catch (e: Exception) {
            emptyList<DeviceState>() to "Cannot reach Home Assistant (${e.message ?: "network error"})"
        }
    }

    /* Resolve a user phrase ("bedroom light", "hall pankha", "geyser") cleanly against HA entity list. */
    fun resolveEntity(query: String, states: List<DeviceState>): DeviceState? {
        if (query.isBlank() || states.isEmpty()) return null
        val qNorm = query.lowercase().trim()
        // Exact friendly_name or entity_id match first
        states.firstOrNull { it.entityId.lowercase() == qNorm || it.name.lowercase() == qNorm }?.let { return it }

        val rawTokens = qNorm.split(Regex("[^a-z0-9_]+")).filter { it.isNotBlank() && it !in STOP_WORDS }
        if (rawTokens.isEmpty()) return null
        val tokens = rawTokens.map { SYNONYMS[it] ?: it }

        var best: DeviceState? = null
        var bestScore = 0
        for (d in states) {
            val haystack = (d.name + " " + d.entityId.replace('.', ' ').replace('_', ' ')).lowercase()
            val dWords = haystack.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }.toSet()
            var score = 0
            var domainBoost = false
            for (tok in tokens) {
                if (tok == d.domain) { score += 3; domainBoost = true }
                if (tok in dWords) score += 5
                else if (haystack.contains(tok)) score += 3
            }
            if (tokens.size > 1 && tokens.all { it in dWords || it == d.domain }) score += 6
            if (tokens.size == 1 && domainBoost && score >= 3) score += 2
            if (score > bestScore) { bestScore = score; best = d }
        }
        return if (bestScore >= 5) best else null
    }

    fun getStateSummary(c: Context, query: String): JSONObject {
        val (states, err) = fetchStates(Settings.haUrl(c), Settings.haToken(c))
        if (err != null) return JSONObject().put("error", err)
        if (query.isBlank()) {
            val summary = states.take(25).map { "${it.name}: ${it.state}" }
            return JSONObject().put("devices", JSONArray(summary))
        }
        val d = resolveEntity(query, states) ?: return JSONObject().put("error", "No matching smart home device found for \"$query\"")
        return JSONObject().put("entity_id", d.entityId).put("name", d.name).put("state", d.state)
    }

    fun control(c: Context, deviceQuery: String, action: String, value: Int = -1): JSONObject {
        val url = Settings.haUrl(c).trim().trimEnd('/')
        val tok = Settings.haToken(c).trim()
        if (url.isBlank() || tok.isBlank()) return JSONObject().put("error", "Smart home is not configured in Settings -> Device yet")

        val (states, err) = fetchStates(url, tok)
        if (err != null) return JSONObject().put("error", err)
        val dev = resolveEntity(deviceQuery, states)
            ?: return JSONObject().put("error", "No device matching \"$deviceQuery\" in Home Assistant")

        val service: String
        val body = JSONObject().put("entity_id", dev.entityId)
        var targetDomain = dev.domain

        when (action) {
            "turn_on" -> service = "turn_on"
            "turn_off" -> service = "turn_off"
            "toggle" -> service = "toggle"
            "set_brightness" -> {
                targetDomain = "light"; service = "turn_on"
                body.put("brightness_pct", value.coerceIn(1, 100))
            }
            "set_temperature" -> {
                targetDomain = "climate"; service = "set_temperature"
                body.put("temperature", value.coerceIn(16, 32))
            }
            "set_fan_speed" -> {
                targetDomain = "fan"; service = "set_percentage"
                body.put("percentage", value.coerceIn(0, 100))
            }
            else -> return JSONObject().put("error", "Unsupported smart home action: $action")
        }

        return try {
            val req = Request.Builder()
                .url("$url/api/services/$targetDomain/$service")
                .header("Authorization", "Bearer $tok")
                .post(body.toString().toRequestBody(JSON_MT))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) JSONObject().put("error", "Home Assistant HTTP ${resp.code}")
                else {
                    cachedAt = 0L
                    JSONObject().put("result", "ok").put("device", dev.name).put("action", service)
                }
            }
        } catch (e: Exception) {
            JSONObject().put("error", "Smart home request failed: ${e.message ?: "error"}")
        }
    }

    fun testConnection(c: Context): Pair<Boolean, String> {
        val (list, err) = fetchStates(Settings.haUrl(c), Settings.haToken(c), force = true)
        return if (err != null) false to err else true to "Connected: ${list.size} supported devices found"
    }
}
