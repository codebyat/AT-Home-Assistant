package dev.at.robot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/* What the right side of the screen shows beside her face: a picture, a list, the weather. */
data class Card(val title: String, val body: String = "", val image: Bitmap? = null, val holdMs: Long = 30_000, val smart: SmartKind? = null)

/* "Show me the Taj Mahal": accurate free picture lookup without API keys.
 * Queries top 5 Wikipedia candidates in one Action API call (rejecting disambiguation pages, logos, SVGs, maps),
 * falling back to scored photo-only Wikimedia Commons results if Wikipedia has no photo. */
object Pictures {
    private const val TAG = "AT"
    private const val UA = "AT-robot/0.7 (personal Echo assistant)"
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    data class Candidate(val title: String, val body: String, val thumbUrl: String, val score: Int)

    private val BAD_EXT = listOf(".svg", ".pdf", ".tif", ".tiff", ".djvu", ".ogg", ".webm", ".ogv", ".mid")
    private val BAD_IMAGE_HINTS = listOf("icon", "pictogram", "symbol", "map_of", "locator_map", "blank_map", "diagram", "chart", "disambig")
    private val NOISY_TERMS = listOf("surname", "given name", "disambiguation", "company", "corporation", "album)", "song)", "film)")

    /* (not on the main thread) */
    fun find(topic: String, kind: String = "", lang: String = "en"): Card? {
        val search = listOf(topic.trim(), kind.trim()).filter { it.isNotEmpty() }.joinToString(" ")
        if (search.isEmpty()) return null
        val q = URLEncoder.encode(search, "UTF-8")
        try {
            val wikiJson = get("https://$lang.wikipedia.org/w/api.php?action=query&format=json&generator=search" +
                "&gsrsearch=$q&gsrlimit=5&prop=pageimages|pageterms|pageprops|extracts" +
                "&piprop=thumbnail&pithumbsize=500&exintro=1&explaintext=1&exsentences=2&wbptterms=description")
            val bestWiki = pickWikiCandidate(wikiJson?.optJSONObject("query")?.optJSONObject("pages"), topic, kind)
            if (bestWiki != null) {
                val bmp = picture(bestWiki.thumbUrl)
                if (bmp != null) return Card(bestWiki.title, bestWiki.body, bmp)
            }
            val commonsJson = get("https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search" +
                "&gsrnamespace=6&gsrlimit=6&prop=imageinfo&iiprop=url&iiurlwidth=500&gsrsearch=$q")
            val url = pickCommonsUrl(commonsJson?.optJSONObject("query")?.optJSONObject("pages"), topic, kind) ?: return null
            val bmp = picture(url) ?: return null
            return Card(topic.trim().replaceFirstChar { it.uppercase() }, "", bmp)
        } catch (e: Exception) {
            Log.w(TAG, "pictures: ${e.message}")
            return null
        }
    }

    internal fun pickWikiCandidate(pages: JSONObject?, topic: String, kind: String = ""): Candidate? {
        if (pages == null) return null
        val wantTopic = topic.trim().lowercase()
        val wantKind = kind.trim().lowercase()
        val kindWords = wantKind.split(' ', ',').map { it.trim() }.filter { it.length >= 2 }
        val topicWords = wantTopic.split(' ').map { it.trim() }.filter { it.length >= 2 }
        val allowSymbol = wantKind in setOf("logo", "flag", "map", "icon", "diagram") ||
            wantTopic.contains("logo") || wantTopic.contains("flag") || wantTopic.contains("map")

        var best: Candidate? = null
        val keys = pages.keys()
        while (keys.hasNext()) {
            val o = pages.optJSONObject(keys.next()) ?: continue
            val pp = o.optJSONObject("pageprops")
            if (pp != null && pp.has("disambiguation")) continue
            val thumb = o.optJSONObject("thumbnail")?.optString("source").orEmpty()
            if (thumb.isBlank() || !isGoodPhotoUrl(thumb, allowSymbol)) continue

            val title = o.optString("title").trim()
            if (title.isBlank()) continue
            val desc = o.optJSONObject("terms")?.optJSONArray("description")?.optString(0).orEmpty()
            val extract = firstSentences(o.optString("extract").trim())
            val hay = "$title $desc $extract".lowercase()

            var score = 100 - o.optInt("index", 5) * 8
            if (title.equals(topic.trim(), ignoreCase = true)) score += 35
            else if (title.lowercase().contains(wantTopic)) score += 20
            score += topicWords.count { hay.contains(it) } * 10
            if (kindWords.isNotEmpty()) {
                val hits = kindWords.count { hay.contains(it) }
                score += if (hits > 0) hits * 30 else -15
            }
            if (!allowSymbol && NOISY_TERMS.any { hay.contains(it) && !wantTopic.contains(it.trimEnd(')')) && !wantKind.contains(it.trimEnd(')')) }) {
                score -= 40
            }
            val body = extract.ifBlank { desc }
            if (best == null || score > best.score) best = Candidate(title, body, bigger(thumb), score)
        }
        return best
    }

    internal fun pickCommonsUrl(pages: JSONObject?, topic: String, kind: String = ""): String? {
        if (pages == null) return null
        val words = ("$topic $kind").lowercase().split(' ').map { it.trim() }.filter { it.length >= 2 }
        val allowSymbol = kind.lowercase() in setOf("logo", "flag", "map", "icon", "diagram") ||
            topic.lowercase().let { it.contains("logo") || it.contains("flag") || it.contains("map") }
        var bestUrl: String? = null
        var bestScore = Int.MIN_VALUE
        val keys = pages.keys()
        while (keys.hasNext()) {
            val o = pages.optJSONObject(keys.next()) ?: continue
            val title = o.optString("title").lowercase()
            val url = o.optJSONArray("imageinfo")?.optJSONObject(0)?.optString("thumburl").orEmpty()
            if (url.isBlank() || !isGoodPhotoUrl(url, allowSymbol)) continue
            var score = 100 - o.optInt("index", 5) * 5
            score += words.count { title.contains(it) } * 15
            if (!allowSymbol && (title.contains("logo") || title.contains("flag") || title.contains("coat_of_arms"))) score -= 35
            if (score > bestScore) { bestScore = score; bestUrl = url }
        }
        return bestUrl
    }

    internal fun isGoodPhotoUrl(url: String, allowSymbol: Boolean): Boolean {
        val low = url.lowercase().substringBefore('?')
        if (BAD_EXT.any { low.endsWith(it) || low.contains("$it/") }) return false
        if (!allowSymbol && BAD_IMAGE_HINTS.any { low.contains(it) }) return false
        return low.startsWith("http")
    }

    private fun get(url: String): JSONObject? =
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
            if (!r.isSuccessful) null else JSONObject(r.body?.string() ?: "{}")
        }

    /* Wikipedia's thumbnails are sometimes 330 px; bump standard Wikimedia thumb URLs to 500 px */
    private fun bigger(u: String) = u.replace(Regex("/(\\d{2,4})px-"), "/500px-")

    private fun firstSentences(s: String): String {
        val parts = s.split(Regex("(?<=[.!?।])\\s+"))
        return parts.take(2).joinToString(" ").take(260)
    }

    fun picture(url: String): Bitmap? = try {
        val bytes = http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use {
            if (!it.isSuccessful) { Log.w(TAG, "pictures: ${it.code} for $url"); null } else it.body?.bytes()
        }
        bytes?.let { b ->
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(b, 0, b.size, o)
            var s = 1; while (o.outWidth / (s * 2) >= 640 || o.outHeight / (s * 2) >= 480) s *= 2
            BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = s })
        }
    } catch (e: Exception) { Log.w(TAG, "pictures: ${e.message}"); null }
}
