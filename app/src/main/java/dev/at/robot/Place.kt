package dev.at.robot

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/* Where the Echo is (for the weather and her sense of place): Android's location (Wi-Fi based, the location
 * permission) if it has one, else the internet address's city (ipwho.is, no key). Kept for a day. */
object Place {
    data class Here(val lat: Double, val lon: Double, val city: String, val region: String, val country: String)

    private const val TAG = "AT"
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    @Volatile private var cached: Here? = null

    fun known(c: Context): Here? = cached ?: load(c)?.also { cached = it }

    /* (not on the main thread) */
    fun find(c: Context): Here? {
        val p = c.getSharedPreferences("place", 0)
        val old = known(c)
        if (old != null && System.currentTimeMillis() - p.getLong("at", 0) < 24 * 3600_000L) return old
        val h = fromAndroid(c) ?: fromInternet() ?: return old
        cached = h
        p.edit().putFloat("lat", h.lat.toFloat()).putFloat("lon", h.lon.toFloat()).putString("city", h.city)
            .putString("region", h.region).putString("country", h.country).putLong("at", System.currentTimeMillis()).apply()
        Log.i(TAG, "place: ${h.city}, ${h.region} (%.2f, %.2f)".format(h.lat, h.lon))
        return h
    }

    private fun load(c: Context): Here? {
        val p = c.getSharedPreferences("place", 0)
        if (!p.contains("lat")) return null
        return Here(p.getFloat("lat", 0f).toDouble(), p.getFloat("lon", 0f).toDouble(), p.getString("city", "") ?: "",
            p.getString("region", "") ?: "", p.getString("country", "") ?: "")
    }

    @SuppressLint("MissingPermission")
    private fun fromAndroid(c: Context): Here? {
        if (c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = try {
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, "fused")
                .mapNotNull { pr -> try { lm.getLastKnownLocation(pr) } catch (e: Exception) { null } }
                .maxByOrNull { it.time }
        } catch (e: Exception) { null } ?: return null
        val a = try { Geocoder(c, Locale.ENGLISH).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull() } catch (e: Exception) { null }
        val city = a?.locality ?: a?.subAdminArea ?: fromInternet()?.city ?: ""
        return Here(loc.latitude, loc.longitude, city, a?.adminArea ?: "", a?.countryName ?: "")
    }

    private fun fromInternet(): Here? = try {
        val j = http.newCall(Request.Builder().url("https://ipwho.is/").build()).execute().use { JSONObject(it.body?.string() ?: "{}") }
        if (!j.optBoolean("success", false)) null
        else Here(j.getDouble("latitude"), j.getDouble("longitude"), j.optString("city"), j.optString("region"), j.optString("country"))
    } catch (e: Exception) { Log.w(TAG, "place: ${e.message}"); null }
}

/* The weather where the Echo is: Open-Meteo (free, no key). Kept 15 minutes. */
object Weather {
    private const val TAG = "AT"
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    private var cache: JSONObject? = null; private var cacheAt = 0L

    /* (not on the main thread) a short report for her to say: now, today and tomorrow */
    fun report(c: Context): JSONObject {
        val here = Place.find(c) ?: return JSONObject().put("error", "I don't know where I am")
        val j = fetch(here) ?: return JSONObject().put("error", "the weather service did not answer")
        val cur = j.getJSONObject("current"); val d = j.getJSONObject("daily")
        fun day(i: Int) = JSONObject()
            .put("sky", sky(d.getJSONArray("weather_code").getInt(i)))
            .put("high_c", d.getJSONArray("temperature_2m_max").getDouble(i).toInt())
            .put("low_c", d.getJSONArray("temperature_2m_min").getDouble(i).toInt())
            .put("rain_chance_percent", d.getJSONArray("precipitation_probability_max").optInt(i, 0))
        return JSONObject().put("place", here.city.ifBlank { here.region })
            .put("now", JSONObject().put("temp_c", cur.getDouble("temperature_2m").toInt())
                .put("feels_like_c", cur.getDouble("apparent_temperature").toInt())
                .put("humidity_percent", cur.getInt("relative_humidity_2m"))
                .put("wind_kmh", cur.optDouble("wind_speed_10m", 0.0).toInt())
                .put("sky", sky(cur.getInt("weather_code"))))
            .put("today", day(0)).put("tomorrow", day(1))
    }

    /* one line, for the screen and the morning briefing */
    fun line(r: JSONObject): String {
        if (r.has("error")) return ""
        val n = r.getJSONObject("now"); val t = r.getJSONObject("today")
        return "${r.optString("place")}: ${n.getInt("temp_c")}°, ${n.getString("sky")}. Today ${t.getInt("low_c")}° to ${t.getInt("high_c")}°" +
            (if (t.getInt("rain_chance_percent") >= 30) ", ${t.getInt("rain_chance_percent")}% rain" else "")
    }

    private fun fetch(h: Place.Here): JSONObject? {
        if (cache != null && System.currentTimeMillis() - cacheAt < 15 * 60_000L) return cache
        val url = "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f".format(Locale.US, h.lat, h.lon) +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max&timezone=auto&forecast_days=2"
        return try {
            http.newCall(Request.Builder().url(url).build()).execute().use { JSONObject(it.body?.string() ?: "") }
                .also { cache = it; cacheAt = System.currentTimeMillis() }
        } catch (e: Exception) { Log.w(TAG, "weather: ${e.message}"); null }
    }

    /* WMO weather codes in words */
    fun sky(code: Int): String = when (code) {
        0 -> "clear"; 1 -> "mostly clear"; 2 -> "partly cloudy"; 3 -> "cloudy"
        45, 48 -> "foggy"; 51, 53, 55, 56, 57 -> "drizzle"
        61, 63, 66 -> "rain"; 65, 67 -> "heavy rain"; 71, 73, 75, 77 -> "snow"
        80, 81 -> "showers"; 82 -> "heavy showers"; 85, 86 -> "snow showers"
        95 -> "thunderstorm"; 96, 99 -> "thunderstorm with hail"
        else -> "mixed"
    }
}
