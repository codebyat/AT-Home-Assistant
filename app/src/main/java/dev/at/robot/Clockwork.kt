package dev.at.robot

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/* Timers, alarms and reminders. Each is an exact alarm in Android's AlarmManager (it rings on time even if AT was
 * closed or the Echo slept); the list is kept in AT's storage and put back after a restart (BootReceiver).
 *   alarm:    at a time, once or on days (repeat: a bit per day, Sunday bit 0 .. Saturday bit 6). Rings with the
 *             volume rising over 30 s, for up to 10 minutes, then snoozes itself (three times at most).
 *             Snooze (9 min) or Stop: the buttons on the face, or by voice.
 *   timer:    a countdown; can be paused, resumed, or given more time.
 *   reminder: at a time, once or on days: she says it (a chime first), and once more 5 minutes later unless the
 *             screen is touched or someone talks to her.
 * Missed while the Echo was off: alarms and reminders are told later (missed()). */
object Clockwork {
    data class Item(
        val id: Int, val label: String, val at: Long, val kind: String,        // kind: timer alarm reminder
        val repeat: Int = 0, val hh: Int = -1, val mm: Int = -1,                 // repeating: the days and the time
        val pausedLeft: Long = 0,                                               // a paused timer: what was left (ms)
        val snoozes: Int = 0,
        val enabled: Boolean = true,
    ) {
        val alarm get() = kind == "alarm"
        val timer get() = kind == "timer"
        val reminder get() = kind == "reminder"
        val paused get() = pausedLeft > 0
    }

    const val DAILY = 127; const val WEEKDAYS = 62; const val WEEKENDS = 65
    private const val FILE = "clockwork"
    private const val RING_MS = 10 * 60_000L
    private const val SNOOZE_MIN = 9
    private val items = mutableListOf<Item>()
    private var loaded = false
    private var ringtone: Ringtone? = null
    private val main = Handler(Looper.getMainLooper())
    var ringing: String? = null; private set
    @Volatile var ringingItem: Item? = null; private set
    /* the last one that rang, for 5 minutes ("snooze" after the wake word silenced it) */
    @Volatile var lastRung: Item? = null; private set
    private var lastRungAt = 0L
    fun recentlyRung(): Item? = lastRung?.takeIf { System.currentTimeMillis() - lastRungAt < 5 * 60_000L }
    private val missedList = mutableListOf<String>()

    /* told when a ring is stopped by the user (the morning briefing), and when a reminder is due */
    var onStopped: ((Item) -> Unit)? = null
    var onReminder: ((Item, Boolean) -> Unit)? = null          // (the reminder, is it the second time)
    @Volatile private var reminderAgain: Item? = null

    fun list(c: Context): List<Item> { load(c); return items.filter { it.enabled }.sortedBy { if (it.paused) Long.MAX_VALUE else it.at } }
    fun all(c: Context): List<Item> { load(c); return items.sortedBy { if (!it.enabled || it.paused) Long.MAX_VALUE else it.at } }

    // ---------------------------------------------------------------- adding

    fun addTimer(c: Context, seconds: Int, label: String): Item =
        add(c, Item(nextId(c), label.ifBlank { pretty(seconds) + " timer" }, System.currentTimeMillis() + seconds * 1000L, "timer"))

    /* "HH:MM", once (the next time it comes) or on days */
    fun addAlarm(c: Context, hhmm: String, label: String, repeat: Int = 0): Item? {
        val (h, m) = parseTime(hhmm) ?: return null
        return add(c, Item(nextId(c), label.ifBlank { "Alarm" }, next(h, m, repeat), "alarm", repeat, h, m))
    }

    fun setAlarmEnabled(c: Context, id: Int, on: Boolean): Item? {
        load(c)
        val it = items.firstOrNull { it.id == id } ?: return null
        if (it.enabled == on) return it
        if (!on) {
            am(c).cancel(pending(c, it.id))
            val n = it.copy(enabled = false)
            replace(c, it, n, schedule = false)
            return n
        } else {
            val at = if (it.hh in 0..23 && it.mm in 0..59) next(it.hh, it.mm, it.repeat) else maxOf(it.at, System.currentTimeMillis() + 60_000L)
            val n = it.copy(enabled = true, at = at)
            replace(c, it, n, schedule = true)
            return n
        }
    }

    fun remove(c: Context, id: Int): Boolean {
        load(c)
        val it = items.firstOrNull { it.id == id } ?: return false
        am(c).cancel(pending(c, it.id))
        items.remove(it); save(c)
        return true
    }

    /* at "HH:MM" (once or on days), optional "YYYY-MM-DD" date, or in so many minutes */
    fun addReminder(c: Context, text: String, hhmm: String?, inMinutes: Int, repeat: Int = 0, date: String? = null): Item? {
        if (inMinutes > 0) return add(c, Item(nextId(c), text, System.currentTimeMillis() + inMinutes * 60_000L, "reminder"))
        val (h, m) = parseTime(hhmm ?: return null) ?: return null
        val d = date?.trim()?.takeIf { it.isNotEmpty() }?.let { parseDate(it) }
        val at = if (d != null) {
            Calendar.getInstance().apply { set(d.first, d.second, d.third, h, m, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                .let { if (it <= System.currentTimeMillis()) next(h, m, repeat) else it }
        } else next(h, m, repeat)
        return add(c, Item(nextId(c), text, at, "reminder", repeat, h, m))
    }

    fun addReminderOnDate(c: Context, text: String, year: Int, month0: Int, day: Int, hh: Int, mm: Int, repeat: Int = 0): Item? {
        val cal = Calendar.getInstance().apply { set(year, month0, day, hh, mm, 0); set(Calendar.MILLISECOND, 0) }
        if (cal.timeInMillis <= System.currentTimeMillis()) return null
        return add(c, Item(nextId(c), text.ifBlank { "Reminder" }, cal.timeInMillis, "reminder", repeat, hh, mm))
    }

    // ---------------------------------------------------------------- changing

    /* what: timers alarms reminders all; which: part of its name or its time ("07:30"), or every one. Returns how many */
    fun cancel(c: Context, what: String, which: String = ""): Int {
        load(c)
        val gone = items.filter { kindMatches(it, what) && matches(it, which) }
        gone.forEach { am(c).cancel(pending(c, it.id)) }
        items.removeAll(gone.toSet()); save(c)
        return gone.size
    }
    fun cancel(c: Context, alarms: Boolean) { cancel(c, if (alarms) "alarms" else "timers") }

    /* more time on a timer (the one named, else the one ending first) */
    fun addTime(c: Context, seconds: Int, which: String = ""): Item? {
        val t = timerFor(c, which) ?: return null
        val n = if (t.paused) t.copy(pausedLeft = t.pausedLeft + seconds * 1000L) else t.copy(at = t.at + seconds * 1000L)
        replace(c, t, n); return n
    }

    fun pause(c: Context, which: String = ""): Item? {
        val t = timerFor(c, which)?.takeIf { !it.paused } ?: return null
        am(c).cancel(pending(c, t.id))
        val n = t.copy(pausedLeft = (t.at - System.currentTimeMillis()).coerceAtLeast(1000))
        replace(c, n, n, schedule = false); return n
    }

    fun resume(c: Context, which: String = ""): Item? {
        load(c)
        val t = items.filter { it.timer && it.paused && matches(it, which) }.firstOrNull() ?: return null
        val n = t.copy(at = System.currentTimeMillis() + t.pausedLeft, pausedLeft = 0)
        replace(c, t, n); return n
    }

    /* the one ringing (or that just rang) again in 9 minutes */
    fun snooze(c: Context, minutes: Int = SNOOZE_MIN): Item? {
        val it = ringingItem ?: lastRung?.takeIf { System.currentTimeMillis() - lastRungAt < 5 * 60_000L } ?: return null
        stop(byUser = false)
        lastRung = null
        return add(c, Item(nextId(c), it.label, System.currentTimeMillis() + minutes * 60_000L, if (it.timer) "alarm" else it.kind, snoozes = it.snoozes + 1))
    }

    /* the user is there (a touch, a conversation): a reminder is not said again */
    fun acknowledge() { reminderAgain = null }

    // ---------------------------------------------------------------- telling

    /* for her to say: what is set, in order */
    fun describe(c: Context): JSONArray {
        val a = JSONArray(); val now = System.currentTimeMillis()
        for (it in list(c)) {
            val o = JSONObject().put("kind", it.kind).put("label", it.label)
            when {
                it.timer && it.paused -> o.put("paused", true).put("left", pretty((it.pausedLeft / 1000).toInt()))
                it.timer -> o.put("left", pretty(((it.at - now) / 1000).toInt().coerceAtLeast(0)))
                else -> { o.put("time", hhmm(it.at)).put("day", dayName(it.at)); if (it.repeat != 0) o.put("repeats", repeatName(it.repeat)) }
            }
            a.put(o)
        }
        return a
    }

    /* the list as lines, for the card */
    fun lines(c: Context, ctx24: Boolean): String {
        val now = System.currentTimeMillis()
        return list(c).joinToString("\n") {
            when {
                it.timer -> "\u23F1 " + clock(if (it.paused) it.pausedLeft else it.at - now) + (if (it.paused) " (paused)" else "") + "  " + it.label
                else -> (if (it.alarm) "\u23F0 " else "\uD83D\uDD14 ") + DateFormat.format(if (ctx24) "HH:mm" else "h:mm a", it.at) + "  " +
                    it.label + (if (it.repeat != 0) "  \u00B7 " + repeatName(it.repeat) else if (dayName(it.at) != "today") "  \u00B7 " + dayName(it.at) else "")
            }
        }.ifBlank { "Nothing set" }
    }

    /* what rang or was due while the Echo was off (told once) */
    fun missed(): List<String> { val m = missedList.toList(); missedList.clear(); return m }

    // ---------------------------------------------------------------- ringing

    fun rescheduleAll(c: Context) {
        load(c)
        val now = System.currentTimeMillis()
        val late = items.filter { it.enabled && !it.paused && it.at < now - 60_000 }
        for (it in late) {
            if (!it.timer) missedList.add((if (it.alarm) "alarm" else "reminder") + " at " + hhmm(it.at) + (if (it.label != "Alarm") " (${it.label})" else ""))
            items.remove(it)
            if (it.repeat != 0) items.add(it.copy(at = next(it.hh, it.mm, it.repeat)))
        }
        items.filter { it.enabled && !it.paused }.forEach { schedule(c, it) }
        save(c)
    }

    fun fired(c: Context, id: Int) {
        load(c)
        val it = items.firstOrNull { x -> x.id == id } ?: return
        items.remove(it)
        if (it.repeat != 0) { val n = it.copy(at = next(it.hh, it.mm, it.repeat, after = System.currentTimeMillis() + 60_000)); items.add(n); schedule(c, n) }
        save(c)
        if (it.reminder) remind(c, it) else startRinging(c, it)
    }

    private fun remind(c: Context, it: Item) {
        reminderAgain = it
        onReminder?.invoke(it, false)
        main.postDelayed({ if (reminderAgain === it) { reminderAgain = null; onReminder?.invoke(it, true) } }, 5 * 60_000L)
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    fun startRinging(c: Context, label: String) = startRinging(c, Item(0, label, System.currentTimeMillis(), "alarm"))

    private fun startRinging(c: Context, it: Item) {
        stop(byUser = false)
        ringing = it.label; ringingItem = it
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        ringtone = RingtoneManager.getRingtone(c.applicationContext, uri)?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            isLooping = true
            volume = 0.15f
            play()
        }
        val start = System.currentTimeMillis()
        val ramp = object : Runnable {            // softly up to full over 30 s
            override fun run() {
                val r = ringtone ?: return
                val t = ((System.currentTimeMillis() - start) / 30_000f).coerceIn(0f, 1f)
                r.volume = 0.15f + 0.85f * t
                if (t < 1f) main.postDelayed(this, 1000)
            }
        }
        main.postDelayed(ramp, 1000)
        main.removeCallbacks(tooLong); main.postDelayed(tooLong, RING_MS)
        appContext = c.applicationContext
        Bus.post { b -> b.onRing(it.label) }
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private var appContext: Context? = null
    /* ringing 10 minutes and nobody came: snoozed (three times), then off */
    private val tooLong = Runnable {
        val it = ringingItem; val c = appContext
        if (it != null && c != null && it.alarm && it.snoozes < 3) snooze(c) else stop(byUser = false)
    }

    /* the user stopped it (a touch, Stop, the wake word, "stop") */
    fun stopRinging() = stop(byUser = true)
    /* quiet for a conversation about it (the wake word): it can still be snoozed */
    fun silence() = stop(byUser = false)

    private fun stop(byUser: Boolean) {
        main.removeCallbacks(tooLong)
        ringtone?.stop(); ringtone = null
        val it = ringingItem
        if (it != null) { lastRung = it; lastRungAt = System.currentTimeMillis() }
        ringingItem = null
        if (ringing != null) { ringing = null; Bus.post { b -> b.onRing(null) } }
        if (byUser && it != null) onStopped?.invoke(it)
    }

    // ---------------------------------------------------------------- times and words

    fun pretty(seconds: Int): String = when {
        seconds >= 3600 && seconds % 3600 == 0 -> "${seconds / 3600} hour"
        seconds >= 3600 -> "${seconds / 3600} hour ${seconds / 60 % 60} min"
        seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} minute"
        seconds >= 60 -> "${seconds / 60} min ${seconds % 60} sec"
        else -> "$seconds second"
    }

    fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

    /* "once" "daily" "weekdays" "weekends" or days "mon,wed,fri" */
    fun parseRepeat(s: String?): Int {
        val t = s?.lowercase()?.trim() ?: return 0
        return when (t) {
            "", "once", "none", "no" -> 0
            "daily", "every day", "everyday" -> DAILY
            "weekdays" -> WEEKDAYS
            "weekends" -> WEEKENDS
            else -> {
                val days = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
                var m = 0
                for (p in t.split(Regex("[,\\s]+"))) { val i = days.indexOfFirst { p.startsWith(it) }; if (i >= 0) m = m or (1 shl i) }
                m
            }
        }
    }

    fun repeatName(m: Int): String = when (m) {
        DAILY -> "every day"; WEEKDAYS -> "weekdays"; WEEKENDS -> "weekends"
        else -> listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").filterIndexed { i, _ -> m and (1 shl i) != 0 }.joinToString(", ")
    }

    private fun parseDate(s: String): Triple<Int, Int, Int>? {
        val m = Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").matchEntire(s.trim()) ?: return null
        val y = m.groupValues[1].toIntOrNull() ?: return null
        val mo = (m.groupValues[2].toIntOrNull() ?: return null) - 1
        val d = m.groupValues[3].toIntOrNull() ?: return null
        return if (mo in 0..11 && d in 1..31) Triple(y, mo, d) else null
    }

    private fun parseTime(s: String): Pair<Int, Int>? {
        val p = s.trim().split(":")
        val h = p.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val m = p.getOrNull(1)?.trim()?.take(2)?.toIntOrNull() ?: 0
        return if (h in 0..23 && m in 0..59) h to m else null
    }

    /* the next time h:m comes (on one of the days, if any) */
    private fun next(h: Int, m: Int, repeat: Int, after: Long = System.currentTimeMillis()): Long {
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        for (i in 0..8) {
            if (cal.timeInMillis > after && (repeat == 0 || repeat and (1 shl (cal.get(Calendar.DAY_OF_WEEK) - 1)) != 0)) return cal.timeInMillis
            cal.add(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.timeInMillis
    }

    private fun hhmm(at: Long) = DateFormat.format("HH:mm", at).toString()
    private fun dayName(at: Long): String {
        val a = Calendar.getInstance().apply { timeInMillis = at }; val n = Calendar.getInstance()
        val days = (a.get(Calendar.YEAR) * 400 + a.get(Calendar.DAY_OF_YEAR)) - (n.get(Calendar.YEAR) * 400 + n.get(Calendar.DAY_OF_YEAR))
        return when {
            days == 0 -> "today"
            days == 1 -> "tomorrow"
            days in 2..6 -> DateFormat.format("EEEE", at).toString()
            else -> DateFormat.format("MMM d", at).toString()
        }
    }

    private fun kindMatches(it: Item, what: String) = when (what.lowercase()) {
        "timers", "timer" -> it.timer; "alarms", "alarm" -> it.alarm; "reminders", "reminder" -> it.reminder; else -> true
    }
    private fun matches(it: Item, which: String): Boolean {
        val w = which.trim().lowercase()
        if (w.isEmpty()) return true
        if (Regex("\\d{1,2}:\\d{2}").matches(w)) return !it.timer && hhmm(it.at) == w.padStart(5, '0')
        return it.label.lowercase().contains(w)
    }
    private fun timerFor(c: Context, which: String): Item? { load(c); return items.filter { it.timer && matches(it, which) }.minByOrNull { it.at } }

    // ---------------------------------------------------------------- storage

    private fun add(c: Context, it: Item): Item { load(c); items.add(it); save(c); schedule(c, it); return it }

    private fun replace(c: Context, old: Item, new: Item, schedule: Boolean = true) {
        load(c); items.remove(old); items.add(new); save(c)
        if (schedule && !new.paused) schedule(c, new)
    }

    private fun am(c: Context) = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pending(c: Context, id: Int): PendingIntent =
        PendingIntent.getBroadcast(c, id, Intent(c, AlarmReceiver::class.java).putExtra("id", id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun schedule(c: Context, it: Item) {
        val show = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        am(c).setAlarmClock(AlarmManager.AlarmClockInfo(it.at, show), pending(c, it.id))
    }

    private fun nextId(c: Context): Int {
        val p = c.getSharedPreferences(FILE, 0)
        val id = p.getInt("next", 1)
        p.edit().putInt("next", if (id > 100000) 1 else id + 1).apply()
        return id
    }

    private fun load(c: Context) {
        if (loaded) return
        loaded = true
        val a = JSONArray(c.getSharedPreferences(FILE, 0).getString("items", "[]"))
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            // (older lists: "alarm": true/false, no kind)
            val kind = o.optString("kind", if (o.optBoolean("alarm")) "alarm" else "timer")
            items.add(Item(o.getInt("id"), o.getString("label"), o.getLong("at"), kind, o.optInt("repeat"), o.optInt("hh", -1), o.optInt("mm", -1),
                o.optLong("paused"), o.optInt("snoozes"), o.optBoolean("enabled", true)))
        }
    }

    private fun save(c: Context) {
        val a = JSONArray()
        items.forEach {
            a.put(JSONObject().put("id", it.id).put("label", it.label).put("at", it.at).put("kind", it.kind).put("repeat", it.repeat)
                .put("hh", it.hh).put("mm", it.mm).put("paused", it.pausedLeft).put("snoozes", it.snoozes).put("enabled", it.enabled))
        }
        c.getSharedPreferences(FILE, 0).edit().putString("items", a.toString()).apply()
        val list = items.filter { it.enabled }.sortedBy { if (it.paused) Long.MAX_VALUE else it.at }
        Bus.post { it.onTimers(list) }
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Clockwork.fired(c, i.getIntExtra("id", -1)) }
}

/* after a restart: the alarms back in AlarmManager, and AT's voice listening again */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Clockwork.rescheduleAll(c)
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
