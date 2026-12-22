package dev.at.robot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/* What AT keeps for the user, on the Echo only:
 *   facts: what she was asked to remember ("my favourite song is Kesariya"), given to her in every conversation;
 *   lists: shopping, to-do, any name, item by item. */
object Notes {
    private const val FILE = "notes"
    private fun p(c: Context) = c.getSharedPreferences(FILE, 0)

    fun facts(c: Context): List<String> = JSONArray(p(c).getString("facts", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } }

    fun remember(c: Context, fact: String) {
        val f = facts(c).toMutableList()
        if (f.none { it.equals(fact, true) }) f.add(fact.trim())
        while (f.size > 40) f.removeAt(0)                     // the newest forty
        p(c).edit().putString("facts", JSONArray(f).toString()).apply()
    }

    /* those with these words; returns how many went */
    fun forget(c: Context, about: String): Int {
        val w = Live.wordsOf(about).toSet()
        val f = facts(c)
        val keep = f.filter { fact -> Live.wordsOf(fact).count { it in w } < maxOf(1, w.size / 2 + 1) }
        p(c).edit().putString("facts", JSONArray(keep).toString()).apply()
        return f.size - keep.size
    }

    private fun lists(c: Context) = JSONObject(p(c).getString("lists", "{}"))
    private fun key(name: String) = name.trim().lowercase().removeSuffix(" list").ifBlank { "shopping" }

    fun items(c: Context, list: String): List<String> =
        lists(c).optJSONArray(key(list))?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    fun names(c: Context): List<String> = lists(c).keys().asSequence().toList()

    fun add(c: Context, list: String, items: List<String>) {
        val all = lists(c); val k = key(list)
        val cur = items(c, k).toMutableList()
        for (i in items) if (i.isNotBlank() && cur.none { it.equals(i.trim(), true) }) cur.add(i.trim())
        all.put(k, JSONArray(cur)); p(c).edit().putString("lists", all.toString()).apply()
    }

    fun remove(c: Context, list: String, item: String): Boolean {
        val all = lists(c); val k = key(list)
        val cur = items(c, k).toMutableList()
        val ok = cur.removeAll { it.equals(item.trim(), true) || it.lowercase().contains(item.trim().lowercase()) }
        all.put(k, JSONArray(cur)); p(c).edit().putString("lists", all.toString()).apply()
        return ok
    }

    fun clear(c: Context, list: String) { val all = lists(c); all.remove(key(list)); p(c).edit().putString("lists", all.toString()).apply() }

    fun title(list: String) = key(list).replaceFirstChar { it.uppercase() } + " list"

    data class Episode(val ts: Long, val summary: String)

    fun episodes(c: Context): List<Episode> {
        val raw = p(c).getString("episodes", "[]")
        val a = try { JSONArray(raw) } catch (_: Exception) { return emptyList() }
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val s = o.optString("s").trim()
            if (s.isEmpty()) null else Episode(o.optLong("t", 0L), s)
        }
    }

    fun addEpisode(c: Context, summary: String, at: Long = System.currentTimeMillis()) {
        val clean = summary.trim().take(160)
        if (clean.isEmpty()) return
        val list = episodes(c).toMutableList()
        if (list.lastOrNull()?.summary.equals(clean, ignoreCase = true)) return
        list.add(Episode(at, clean))
        while (list.size > 12) list.removeAt(0)
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("t", it.ts).put("s", it.summary)) }
        p(c).edit().putString("episodes", arr.toString()).apply()
    }

    fun deleteFactAt(c: Context, index: Int) {
        val f = facts(c).toMutableList()
        if (index in f.indices) {
            f.removeAt(index)
            p(c).edit().putString("facts", JSONArray(f).toString()).apply()
        }
    }

    fun deleteEpisodeAt(c: Context, index: Int) {
        val list = episodes(c).toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            val arr = JSONArray()
            list.forEach { arr.put(JSONObject().put("t", it.ts).put("s", it.summary)) }
            p(c).edit().putString("episodes", arr.toString()).apply()
        }
    }

    fun episodeContextLines(c: Context, maxCount: Int = 4): List<String> {
        val fmt = java.text.SimpleDateFormat("d MMM", java.util.Locale.ENGLISH)
        return episodes(c).takeLast(maxCount).map { ep ->
            val day = if (ep.ts > 0L) fmt.format(java.util.Date(ep.ts)) else "Recent"
            "$day: ${ep.summary}"
        }
    }
}
