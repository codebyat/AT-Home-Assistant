package dev.at.robot

import android.content.Context
import android.text.format.DateFormat
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/* Calendar & trusted-contact notification bridge without Google Play Services:
 * merges local Clockwork reminders/alarms + optional Home Assistant calendars + optional Apps Script JSON webhook. */
object PersonalBridge {
    data class AgendaItem(val title: String, val whenText: String, val source: String)

    private val client = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    fun parseAgendaJson(raw: String, source: String = "Calendar"): List<AgendaItem> {
        val trim = raw.trim()
        if (trim.isEmpty()) return emptyList()
        val arr = try {
            when {
                trim.startsWith("[") -> JSONArray(trim)
                trim.startsWith("{") -> JSONObject(trim).optJSONArray("events") ?: JSONArray()
                else -> return emptyList()
            }
        } catch (_: Exception) {
            return emptyList()
        }
        val out = mutableListOf<AgendaItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").ifBlank { o.optString("summary") }.trim()
            if (title.isEmpty()) continue
            val startObj = o.optJSONObject("start")
            val whenStr = when {
                o.optString("time").isNotBlank() -> o.optString("time").trim()
                startObj != null -> startObj.optString("dateTime").ifBlank { startObj.optString("date") }.trim()
                else -> o.optString("start").trim()
            }
            out += AgendaItem(title, formatShortIso(whenStr), source)
        }
        return out
    }

    internal fun formatShortIso(raw: String): String {
        if (raw.isBlank()) return "All day"
        if (!Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}.*").matches(raw)) return raw.take(24)
        // ISO-8601 e.g. 2026-12-22T09:30:00+05:30 -> "2026-12-22 09:30"
        val datePart = raw.substringBefore('T').take(10)
        val timePart = raw.substringAfter('T').take(5)
        return "$datePart $timePart"
    }

    fun getSchedule(c: Context, daysAhead: Int = 2): JSONObject {
        val days = daysAhead.coerceIn(1, 7)
        val now = System.currentTimeMillis()
        val until = now + days * 24 * 3600_000L
        val h24 = DateFormat.is24HourFormat(c)
        val items = mutableListOf<AgendaItem>()

        // 1. Local alarms & reminders
        for (it in Clockwork.list(c)) {
            if (!it.timer && it.enabled && it.at in (now - 10 * 60_000L)..until) {
                val whenTxt = DateFormat.format(if (h24) "EEE d MMM, HH:mm" else "EEE d MMM, h:mm a", it.at).toString()
                items += AgendaItem(it.label.ifBlank { it.kind.replaceFirstChar { ch -> ch.uppercase() } }, whenTxt, "Echo")
            }
        }

        // 2. Optional Google Apps Script / custom JSON webhook
        val calUrl = Settings.calendarUrl(c)
        if (calUrl.isNotBlank()) {
            try {
                val req = Request.Builder().url(calUrl).build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) items += parseAgendaJson(resp.body?.string().orEmpty(), "Google Calendar")
                }
            } catch (_: Exception) {}
        }

        // 3. Optional Home Assistant Calendars
        if (SmartHome.configured(c)) {
            items += fetchHaCalendars(Settings.haUrl(c), Settings.haToken(c), now, until)
        }

        val lines = items.take(10).map { "${it.whenText} — ${it.title} (${it.source})" }
        return JSONObject()
            .put("days_ahead", days)
            .put("count", items.size)
            .put("events", JSONArray(lines))
    }

    private fun fetchHaCalendars(url0: String, token: String, startMs: Long, endMs: Long): List<AgendaItem> {
        val url = url0.trim().trimEnd('/')
        if (url.isBlank() || token.isBlank()) return emptyList()
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val sStr = iso.format(Date(startMs)); val eStr = iso.format(Date(endMs))
        val out = mutableListOf<AgendaItem>()
        return try {
            val req = Request.Builder().url("$url/api/calendars").header("Authorization", "Bearer $token").build()
            val cals = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                JSONArray(resp.body?.string() ?: "[]")
            }
            for (i in 0 until minOf(cals.length(), 3)) {
                val id = cals.optJSONObject(i)?.optString("entity_id") ?: continue
                val evReq = Request.Builder().url("$url/api/calendars/$id?start=$sStr&end=$eStr")
                    .header("Authorization", "Bearer $token").build()
                client.newCall(evReq).execute().use { r ->
                    if (r.isSuccessful) out += parseAgendaJson(r.body?.string().orEmpty(), "HA Calendar")
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /* Send an alert/notification message strictly to a saved CallBook contact (via HA notify service or configured webhook). */
    fun sendAlert(c: Context, personQuery: String, message: String): JSONObject {
        val contact = CallBook.find(c, personQuery)
            ?: return JSONObject().put("error", "No matching saved contact \"$personQuery\" in Settings -> Calls")
        if (message.isBlank()) return JSONObject().put("error", "Message cannot be empty")
        if (!SmartHome.configured(c)) {
            return JSONObject().put("error", "Set up Home Assistant in Settings -> Device so AT can push alerts to ${contact.name}")
        }
        val url = Settings.haUrl(c).trim().trimEnd('/')
        val tok = Settings.haToken(c).trim()
        return try {
            val body = JSONObject().put("title", "From AT for ${contact.name}").put("message", message.trim())
            val req = Request.Builder()
                .url("$url/api/services/notify/notify")
                .header("Authorization", "Bearer $tok")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) JSONObject().put("error", "Alert failed (HTTP ${resp.code})")
                else JSONObject().put("result", "ok").put("to", contact.name)
            }
        } catch (e: Exception) {
            JSONObject().put("error", "Alert failed: ${e.message ?: "network error"}")
        }
    }
}
