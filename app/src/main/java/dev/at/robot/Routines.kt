package dev.at.robot

import android.content.Context
import android.provider.Settings as AndroidSettings
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/* Multi-step compound routines combining device controls, smart home (if configured), Clockwork alarms, weather & news. */
object Routines {
    fun run(c: Context, name: String, scheduleSound: ((String, Int) -> Unit)? = null): JSONObject {
        val key = name.lowercase().trim().replace(' ', '_')
        return when (key) {
            "good_morning", "morning" -> goodMorning(c)
            "good_night", "night", "bedtime" -> goodNight(c, scheduleSound)
            "study_mode", "study", "focus" -> studyMode(c, scheduleSound)
            else -> JSONObject().put("error", "Unknown routine: $name")
        }
    }

    private fun goodMorning(c: Context): JSONObject {
        Noise.stop()
        Settings.setAutoBrightness(c, true)
        try { AndroidSettings.System.putInt(c.contentResolver, AndroidSettings.System.SCREEN_BRIGHTNESS_MODE, 1) } catch (_: Exception) {}

        val steps = mutableListOf<String>()
        if (SmartHome.configured(c)) {
            val r = SmartHome.control(c, "bedroom light", "turn_on")
            if (!r.has("error")) steps += "Turned on ${r.optString("device")}"
        }
        val cal = Calendar.getInstance()
        val time = android.text.format.DateFormat.format(if (android.text.format.DateFormat.is24HourFormat(c)) "HH:mm" else "h:mm a", cal).toString()
        val wx = Weather.report(c)
        val wxText = if (!wx.has("error")) Weather.line(wx) else "Weather unavailable"
        val upcoming = Clockwork.list(c).filter { !it.timer && it.enabled && it.at - System.currentTimeMillis() in 0..16 * 3600_000L }
        val news = WebSearch.search("India top news", "news")
        val headlines = news.items.take(3)

        Bus.post { it.onFace("happy", "thumbs_up") }
        return JSONObject()
            .put("routine", "good_morning")
            .put("time", time)
            .put("weather", wxText)
            .put("today_reminders_or_alarms", upcoming.size)
            .put("headlines", JSONArray(headlines))
            .put("smart_home_steps", JSONArray(steps))
    }

    private fun goodNight(c: Context, scheduleSound: ((String, Int) -> Unit)?): JSONObject {
        Settings.setAutoBrightness(c, false)
        try {
            AndroidSettings.System.putInt(c.contentResolver, AndroidSettings.System.SCREEN_BRIGHTNESS_MODE, 0)
            AndroidSettings.System.putInt(c.contentResolver, AndroidSettings.System.SCREEN_BRIGHTNESS, 14)
        } catch (_: Exception) {}

        val steps = mutableListOf<String>()
        if (SmartHome.configured(c)) {
            for (target in listOf("bedroom light", "hall light", "lamp")) {
                val r = SmartHome.control(c, target, "turn_off")
                if (!r.has("error")) { steps += "Turned off ${r.optString("device")}"; break }
            }
        }
        val nextAlarm = Clockwork.list(c).filter { it.alarm && it.enabled }.minByOrNull { it.at }
        val alarmInfo = if (nextAlarm != null) {
            val h24 = android.text.format.DateFormat.is24HourFormat(c)
            "Next alarm set for " + android.text.format.DateFormat.format(if (h24) "HH:mm" else "h:mm a", nextAlarm.at).toString()
        } else "No morning alarm set"

        if (scheduleSound != null) scheduleSound("rain", 45) else Noise.play("rain", 45)
        Bus.post { it.onFace("content", "none") }
        return JSONObject()
            .put("routine", "good_night")
            .put("brightness", "dimmed")
            .put("sleep_sound", "rain for 45 minutes")
            .put("alarm", alarmInfo)
            .put("smart_home_steps", JSONArray(steps))
    }

    private fun studyMode(c: Context, scheduleSound: ((String, Int) -> Unit)?): JSONObject {
        Clockwork.addTimer(c, 25 * 60, "Focus")
        Clockwork.addReminder(c, "Focus session complete! Take a 5 minute break.", null, 25)
        val steps = mutableListOf<String>()
        if (SmartHome.configured(c)) {
            val r = SmartHome.control(c, "desk light", "turn_on")
            if (!r.has("error")) steps += "Turned on ${r.optString("device")}"
        }
        if (scheduleSound != null) scheduleSound("white", 25) else Noise.play("white", 25)
        Bus.post { it.onFace("focused", "thumbs_up") }
        return JSONObject()
            .put("routine", "study_mode")
            .put("timer", "25 minutes Focus started")
            .put("ambient", "soft white noise")
            .put("smart_home_steps", JSONArray(steps))
    }
}
