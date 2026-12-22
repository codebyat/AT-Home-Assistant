package dev.at.robot

import android.content.Context
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/* Non-blocking post-session memory extractor: pulls durable user facts and a concise episode summary after >=2 turns. */
object MemoryEngine {
    data class Extraction(val episode: String, val facts: List<String>)

    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build()

    fun shouldExtract(turns: List<Pair<String, String>>): Boolean = turns.size >= 2

    fun parseExtraction(raw: String): Extraction? {
        val clean = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (!clean.startsWith("{")) return null
        return try {
            val j = JSONObject(clean)
            val ep = j.optString("episode", "").trim().take(160)
            val arr = j.optJSONArray("facts") ?: JSONArray()
            val facts = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val f = arr.optString(i, "").trim().take(100)
                if (f.length >= 4 && facts.none { it.equals(f, ignoreCase = true) }) facts += f
                if (facts.size >= 3) break
            }
            if (ep.isEmpty() && facts.isEmpty()) null else Extraction(ep, facts)
        } catch (_: Exception) {
            null
        }
    }

    fun extractAsync(c: Context, turns: List<Pair<String, String>>) {
        if (!shouldExtract(turns)) return
        val key = Settings.key(c)
        if (key.isBlank()) return
        val appCtx = c.applicationContext
        val transcript = turns.takeLast(8).joinToString("\n") { (u, a) -> "User: $u\nAT: $a" }

        Thread({
            try {
                val prompt = "Extract durable long-term facts about the user (preferences, schedule, people, goals; omit trivial small talk or weather queries) and a 1-sentence episode summary (<=18 words). Return strict JSON: {\"episode\":\"...\",\"facts\":[\"...\"]}.\n\nTranscript:\n$transcript"
                val body = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
                    .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("temperature", 0.2))
                val url = "https://generativelanguage.googleapis.com/v1beta/models/${Settings.DEFAULT_MODEL}:generateContent?key=$key"
                val req = Request.Builder().url(url).post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType())).build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string() ?: return@Thread
                    if (!resp.isSuccessful) {
                        Log.w("AT", "memory extract HTTP ${resp.code}")
                        return@Thread
                    }
                    val text = JSONObject(raw).optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text", "") ?: ""
                    val ext = parseExtraction(text) ?: return@Thread
                    ext.facts.forEach { Notes.remember(appCtx, it) }
                    if (ext.episode.isNotBlank()) Notes.addEpisode(appCtx, ext.episode)
                    Log.i("AT", "memory saved: ep=\"${ext.episode}\" facts=${ext.facts.size}")
                }
            } catch (e: Exception) {
                Log.w("AT", "memory extract error: ${e.message}")
            }
        }, "at-memory").start()
    }
}
