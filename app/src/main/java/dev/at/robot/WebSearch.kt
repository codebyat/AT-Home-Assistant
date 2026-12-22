package dev.at.robot

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/* Free on-demand internet lookup (Google News RSS + DuckDuckGo Instant/Lite + Wikipedia summary fallback).
 * Zero API keys or paid grounding needed; keeps Gemini Live free-tier sessions stable. */
object WebSearch {
    private const val TAG = "AT"
    private const val UA = "Mozilla/5.0 (Linux; Android 11; AT) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36"
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).followRedirects(true).build()

    data class Result(val title: String, val summary: String, val items: List<String>)

    fun search(query: String, kind: String = "general"): Result {
        val q = query.trim()
        if (q.isEmpty()) return Result("", "", emptyList())
        val enc = URLEncoder.encode(q, "UTF-8")
        val wantNews = kind.equals("news", true) || looksLikeNews(q)

        if (wantNews) {
            fetchNewsRss(enc)?.let { if (it.items.isNotEmpty()) return it }
        }

        val items = mutableListOf<String>()
        fetchDdgInstant(enc)?.let { if (it.isNotBlank()) items += it }
        items += fetchDdgLite(enc)
        if (items.isEmpty() && !wantNews) {
            fetchNewsRss(enc)?.let { if (it.items.isNotEmpty()) return it }
        }
        if (items.isEmpty()) {
            fetchWikiSummary(enc)?.let { if (it.isNotBlank()) items += it }
        }

        val distinct = items.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(5)
        val title = if (wantNews) "Latest News" else q.replaceFirstChar { it.uppercase() }
        val summary = distinct.joinToString("\n").take(1400)
        return Result(title, summary, distinct)
    }

    internal fun looksLikeNews(q: String): Boolean {
        val l = q.lowercase()
        return listOf("news", "headline", "today", "latest", "election", "minister", "parliament", "government",
            "score", "match", "cricket", "ipl", "stock", "price", "market", "weather", "pm ", "president")
            .any { l.contains(it) }
    }

    private fun fetchNewsRss(encodedQ: String): Result? {
        val xml = getText("https://news.google.com/rss/search?q=$encodedQ&hl=en-IN&gl=IN&ceid=IN:en") ?: return null
        val items = parseGoogleNewsRss(xml, 5)
        if (items.isEmpty()) return null
        return Result("Latest News", items.joinToString("\n").take(1400), items)
    }

    private fun fetchDdgInstant(encodedQ: String): String? {
        val body = getText("https://api.duckduckgo.com/?q=$encodedQ&format=json&no_html=1&skip_disambig=1") ?: return null
        return parseDuckDuckGoInstant(body)
    }

    private fun fetchDdgLite(encodedQ: String): List<String> {
        val html = getText("https://lite.duckduckgo.com/lite/?q=$encodedQ") ?: return emptyList()
        return parseDuckDuckGoLite(html, 4)
    }

    private fun fetchWikiSummary(encodedQ: String): String? {
        val searchBody = getText("https://en.wikipedia.org/w/rest.php/v1/search/page?q=$encodedQ&limit=1") ?: return null
        val key = try {
            JSONObject(searchBody).optJSONArray("pages")?.optJSONObject(0)?.optString("key").orEmpty()
        } catch (_: Exception) { "" }
        if (key.isEmpty()) return null
        val sumBody = getText("https://en.wikipedia.org/api/rest_v1/page/summary/" + URLEncoder.encode(key, "UTF-8")) ?: return null
        return try { JSONObject(sumBody).optString("extract").trim().take(400) } catch (_: Exception) { null }
    }

    internal fun parseDuckDuckGoInstant(jsonText: String): String? = try {
        val j = JSONObject(jsonText)
        val ans = j.optString("Answer").trim()
        val abs = j.optString("AbstractText").trim()
        val heading = j.optString("Heading").trim()
        when {
            ans.isNotEmpty() -> ans
            abs.isNotEmpty() -> if (heading.isNotEmpty()) "$heading: $abs" else abs
            else -> null
        }?.take(420)
    } catch (_: Exception) {
        null
    }

    internal fun parseGoogleNewsRss(xml: String, maxItems: Int = 5): List<String> {
        val itemRegex = Regex("<item>(.*?)</item>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titleRegex = Regex("<title>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val dateRegex = Regex("<pubDate>(.*?)</pubDate>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val out = mutableListOf<String>()
        for (m in itemRegex.findAll(xml)) {
            val block = m.groupValues[1]
            val title = cleanText(titleRegex.find(block)?.groupValues?.get(1).orEmpty())
            if (title.isBlank()) continue
            val pub = cleanText(dateRegex.find(block)?.groupValues?.get(1).orEmpty())
                .replace(Regex(" \\d{2}:\\d{2}:\\d{2}.*$"), "").trim()
            out += if (pub.isNotEmpty()) "$title ($pub)" else title
            if (out.size >= maxItems) break
        }
        return out
    }

    internal fun parseDuckDuckGoLite(html: String, maxItems: Int = 4): List<String> {
        val linkRegex = Regex("<a[^>]*class=[\"'][^\"']*result-link[^\"']*[\"'][^>]*>(.*?)</a>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val snipRegex = Regex("<td[^>]*class=[\"'][^\"']*result-snippet[^\"']*[\"'][^>]*>(.*?)</td>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        val titles = linkRegex.findAll(html).map { cleanText(it.groupValues[1]) }.toList()
        val snips = snipRegex.findAll(html).map { cleanText(it.groupValues[1]) }.toList()
        val out = mutableListOf<String>()
        for (i in 0 until minOf(maxItems, maxOf(titles.size, snips.size))) {
            val t = titles.getOrNull(i).orEmpty()
            val s = snips.getOrNull(i).orEmpty()
            val line = listOf(t, s).filter { it.isNotEmpty() }.joinToString(": ")
            if (line.isNotEmpty()) out += line.take(260)
        }
        return out
    }

    internal fun cleanText(raw: String): String {
        var s = raw.replace("<![CDATA[", "").replace("]]>", "")
        s = s.replace(Regex("<[^>]+>"), " ")
        s = s.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
        s = Regex("&#(\\d+);").replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.let { Char(it).toString() } ?: ""
        }
        return s.replace(Regex("\\s+"), " ").trim()
    }

    private fun getText(url: String): String? = try {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) {
                Log.w(TAG, "websearch: HTTP ${r.code} for ${url.substringBefore('?')}")
                null
            } else {
                r.body?.string()
            }
        }
    } catch (e: Exception) {
        Log.w(TAG, "websearch: ${e.message}")
        null
    }
}
