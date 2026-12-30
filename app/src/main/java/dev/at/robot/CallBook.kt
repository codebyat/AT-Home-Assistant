package dev.at.robot

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/* Private SIP account & contacts for two-way audio calling (Echo <-> iPhone via Linphone SIP).
 * Credentials and contacts live ONLY in SharedPreferences("at") and are never committed. */
object CallBook {
    const val DEFAULT_DOMAIN = "sip.linphone.org"
    private const val FILE = "at"

    data class Contact(val name: String, val sip: String)

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, 0)

    fun sipUser(c: Context): String = prefs(c).getString("sip_user", "")?.trim().orEmpty()
    fun sipPassword(c: Context): String = prefs(c).getString("sip_pass", "")?.trim().orEmpty()
    fun sipDomain(c: Context): String = prefs(c).getString("sip_domain", DEFAULT_DOMAIN)?.trim()?.ifEmpty { DEFAULT_DOMAIN } ?: DEFAULT_DOMAIN
    fun hasSipAccount(c: Context): Boolean = sipUser(c).isNotBlank() && sipPassword(c).isNotBlank()

    fun setSipAccount(c: Context, rawUser: String, password: String, rawDomain: String = DEFAULT_DOMAIN): Boolean {
        val (user, domain) = splitUserAndDomain(rawUser, rawDomain)
        val pass = password.trim()
        if (user.isEmpty() || pass.isEmpty()) return false
        prefs(c).edit()
            .putString("sip_user", user)
            .putString("sip_pass", pass)
            .putString("sip_domain", domain)
            .apply()
        return true
    }

    fun clearSipAccount(c: Context) {
        prefs(c).edit().remove("sip_user").remove("sip_pass").remove("sip_domain").apply()
    }

    fun echoSipAddress(c: Context): String {
        val u = sipUser(c)
        return if (u.isEmpty()) "" else "$u@${sipDomain(c)}"
    }

    fun autoAnswer(c: Context) = prefs(c).getBoolean("call_auto_answer", false)
    fun setAutoAnswer(c: Context, on: Boolean) = prefs(c).edit().putBoolean("call_auto_answer", on).apply()

    fun callVolumePct(c: Context): Int = prefs(c).getInt("call_vol_pct", 80).coerceIn(20, 100)
    fun setCallVolumePct(c: Context, pct: Int) = prefs(c).edit().putInt("call_vol_pct", pct.coerceIn(20, 100)).apply()
    // Keep software PCM gain conservative (<= +4 dB) to avoid 16-bit clipping; boost loudness via LoudnessEnhancer compressor
    fun playbackGainDbForPct(pct: Int): Float = ((pct.coerceIn(20, 100) - 20) / 80f * 4.0f).coerceIn(0f, 4.0f)
    fun callEnhancerMbForPct(pct: Int): Int = ((pct.coerceIn(20, 100) - 20) / 80f * 1100f).toInt().coerceIn(0, 1100)

    fun callMicGainDb(c: Context): Int = prefs(c).getInt("call_mic_gain_db", 8).coerceIn(0, 18)
    fun setCallMicGainDb(c: Context, db: Int) = prefs(c).edit().putInt("call_mic_gain_db", db.coerceIn(0, 18)).apply()

    fun contacts(c: Context): List<Contact> = parseContacts(prefs(c).getString("call_contacts", "[]") ?: "[]")

    fun saveContacts(c: Context, list: List<Contact>) {
        prefs(c).edit().putString("call_contacts", serializeContacts(list)).apply()
    }

    fun addOrUpdate(c: Context, name: String, rawSip: String): Boolean {
        val cleanName = name.trim()
        val sip = normalizeSip(rawSip, sipDomain(c))
        if (cleanName.isEmpty() || sip.isEmpty()) return false
        val list = contacts(c).filterNot { it.name.equals(cleanName, ignoreCase = true) } + Contact(cleanName, sip)
        saveContacts(c, list)
        return true
    }

    fun remove(c: Context, name: String) {
        saveContacts(c, contacts(c).filterNot { it.name.equals(name.trim(), ignoreCase = true) })
    }

    fun find(c: Context, query: String): Contact? {
        val list = contacts(c)
        val q = query.trim().lowercase()
        if ((q.isEmpty() || q == "me" || q == "my phone" || q == "phone") && list.size > 1) {
            val owner = Settings.ownerName(c).trim()
            if (owner.isNotEmpty()) list.firstOrNull { it.name.equals(owner, true) }?.let { return it }
        }
        return findContact(list, query)
    }

    fun findContact(list: List<Contact>, query: String): Contact? {
        if (list.isEmpty()) return null
        val q = query.trim().lowercase()
        if (q.isEmpty() || q == "me" || q == "my phone" || q == "phone") {
            return list.first()
        }
        return list.firstOrNull { it.name.equals(q, ignoreCase = true) }
            ?: list.firstOrNull { it.name.lowercase().contains(q) || q.contains(it.name.lowercase()) }
    }

    fun findBySip(list: List<Contact>, remoteUriOrUser: String): Contact? {
        val clean = normalizeSip(remoteUriOrUser, DEFAULT_DOMAIN)
        val user = clean.substringBefore('@')
        if (user.isEmpty()) return null
        return list.firstOrNull { it.sip.equals(clean, ignoreCase = true) }
            ?: list.firstOrNull { it.sip.substringBefore('@').equals(user, ignoreCase = true) }
    }

    fun parseContacts(raw: String): List<Contact> = try {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { idx ->
            val o = a.optJSONObject(idx) ?: return@mapNotNull null
            val n = o.optString("name").trim()
            val s = normalizeSip(o.optString("sip"), DEFAULT_DOMAIN)
            if (n.isNotEmpty() && s.isNotEmpty()) Contact(n, s) else null
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun serializeContacts(list: List<Contact>): String {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("name", it.name).put("sip", it.sip)) }
        return a.toString()
    }

    fun splitUserAndDomain(rawUser: String, fallbackDomain: String = DEFAULT_DOMAIN): Pair<String, String> {
        val cleaned = rawUser.trim()
            .removePrefix("sip:")
            .removePrefix("SIP:")
            .substringBefore(';')
            .replace(Regex("\\s+"), "")
        val domDefault = fallbackDomain.trim().lowercase().ifEmpty { DEFAULT_DOMAIN }
        if (!cleaned.contains('@')) return cleaned to domDefault
        val user = cleaned.substringBefore('@')
        val dom = cleaned.substringAfter('@').lowercase().ifEmpty { domDefault }
        return user to dom
    }

    /* Normalizes "alex", "sip:alex@sip.linphone.org", or "<sip:alex@sip.linphone.org>;tag=..." -> "alex@sip.linphone.org". */
    fun normalizeSip(raw: String, defaultDomain: String = DEFAULT_DOMAIN): String {
        var s = raw.trim().removePrefix("<").substringBefore('>').substringBefore(';').trim()
        if (s.startsWith("sip:", ignoreCase = true)) s = s.substring(4)
        s = s.replace(Regex("\\s+"), "")
        if (s.isEmpty()) return ""
        val domFallback = defaultDomain.trim().lowercase().ifEmpty { DEFAULT_DOMAIN }
        return if (s.contains('@')) {
            val u = s.substringBefore('@')
            val d = s.substringAfter('@').lowercase().ifEmpty { domFallback }
            if (u.isEmpty()) "" else "$u@$d"
        } else {
            "$s@$domFallback"
        }
    }

    fun sipUri(address: String, defaultDomain: String = DEFAULT_DOMAIN): String {
        val norm = normalizeSip(address, defaultDomain)
        return if (norm.isEmpty()) "" else "sip:$norm"
    }
}
