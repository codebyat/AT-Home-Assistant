package dev.at.robot

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/* AT's Clock Hub: Alarms, Timers, Stopwatch, and Calendar/Date Reminders.
 * Opened by tapping any clock or top-left alarm/timer pill on the home screen. */
class ClockActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var content: LinearLayout
    private val tabs = mutableListOf<TextView>()
    private var tab = 0

    private var calMonth = Calendar.getInstance()
    private var selYear = calMonth.get(Calendar.YEAR)
    private var selMonth = calMonth.get(Calendar.MONTH)
    private var selDay = calMonth.get(Calendar.DAY_OF_MONTH)

    private var customTimerSec = 5 * 60
    private val timerLabels = mutableListOf<Pair<Int, TextView>>()
    private var swDisplay: TextView? = null

    private val names = listOf("Alarms", "Timers", "Stopwatch", "Calendar")

    private val ticker = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            when (tab) {
                1 -> updateTimerRows()
                2 -> updateStopwatchView()
            }
            main.postDelayed(this, if (tab == 2 && Stopwatch.running) 50L else 500L)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.BLACK) }
        val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(12), dp(6), dp(10)) }
        side.addView(TextView(this).apply {
            text = "Clock"; setTextColor(CYAN); textSize = 20f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(10), 0, 0, dp(10))
        })
        names.forEachIndexed { i, n ->
            val t = TextView(this).apply {
                text = n; textSize = 16f; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(14), 0)
                setOnClickListener { showTab(i) }
            }
            tabs += t
            side.addView(t, LinearLayout.LayoutParams(dp(130), dp(38)).apply { bottomMargin = dp(4) })
        }
        side.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        side.addView(button("Done", primary = true) { finish() }, LinearLayout.LayoutParams(dp(130), dp(40)))
        root.addView(side, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(View(this).apply { setBackgroundColor(0xFF1C2026.toInt()) }, LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT))
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(14)) }
        root.addView(ScrollView(this).apply { addView(content); isVerticalScrollBarEnabled = false },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        setContentView(root)
        showTab(intent.getIntExtra("tab", 0).coerceIn(0, names.lastIndex))
        main.post(ticker)
    }

    override fun onResume() { super.onResume(); Bus.atFront = true }
    override fun onPause() { Bus.atFront = false; super.onPause() }
    override fun onDestroy() { main.removeCallbacks(ticker); super.onDestroy() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars()); it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun showTab(i: Int) {
        tab = i
        tabs.forEachIndexed { k, t ->
            t.setTextColor(if (k == i) Color.BLACK else 0xFFC9CED6.toInt())
            t.background = if (k == i) round(CYAN, 20) else null
        }
        timerLabels.clear(); swDisplay = null
        content.removeAllViews()
        when (i) { 0 -> alarmsTab(); 1 -> timersTab(); 2 -> stopwatchTab(); else -> calendarTab() }
    }

    // ---------------------------------------------------------------- Tab 0: Alarms

    private fun alarmsTab() {
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(headerView("Alarms"), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("+ Add Alarm", primary = true) { addAlarmDialog() }, LinearLayout.LayoutParams(-2, dp(36)))
        content.addView(top)

        val h24 = DateFormat.is24HourFormat(this)
        val alarms = Clockwork.all(this).filter { it.alarm }
        if (alarms.isEmpty()) {
            content.addView(note("No alarms set yet. Tap + Add Alarm to create one."))
            return
        }
        for (it in alarms) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = round(CARD_BG, 14); setPadding(dp(14), dp(10), dp(12), dp(10))
            }
            val infoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val timeStr = DateFormat.format(if (h24) "HH:mm" else "h:mm a", it.at).toString()
            infoCol.addView(TextView(this).apply {
                text = timeStr; textSize = 24f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(if (it.enabled) Color.WHITE else 0xFF6B7280.toInt())
            })
            val sub = buildString {
                append(it.label)
                if (it.repeat != 0) append("  \u00B7  " + Clockwork.repeatName(it.repeat))
                else append("  \u00B7  Once")
            }
            infoCol.addView(TextView(this).apply { text = sub; textSize = 13f; setTextColor(0xFF94A3B8.toInt()) })
            card.addView(infoCol, LinearLayout.LayoutParams(0, -2, 1f))

            val sw = Switch(this).apply {
                isChecked = it.enabled
                thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(CYAN, 0xFF9AA0A8.toInt()))
                trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(0xFF1E6F80.toInt(), 0xFF3A4048.toInt()))
                setOnCheckedChangeListener { _, on -> Clockwork.setAlarmEnabled(this@ClockActivity, it.id, on); showTab(0) }
            }
            card.addView(sw, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
            card.addView(button("Delete") { Clockwork.remove(this, it.id); showTab(0) }, LinearLayout.LayoutParams(-2, dp(34)))
            content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }

    private fun addAlarmDialog() {
        val cal = Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1); set(Calendar.MINUTE, 0) }
        var hour = cal.get(Calendar.HOUR_OF_DAY)
        var minute = 0
        var repeat = 0
        val h24 = DateFormat.is24HourFormat(this)

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(12), dp(18), dp(4)) }
        val timeTxt = TextView(this).apply { textSize = 28f; gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
        fun refreshTime() {
            timeTxt.text = if (h24) "%02d:%02d".format(hour, minute)
            else { val h12 = (hour % 12).let { if (it == 0) 12 else it }; "%d:%02d %s".format(h12, minute, if (hour < 12) "AM" else "PM") }
        }
        refreshTime()
        box.addView(timeTxt)

        val stepRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }
        stepRow.addView(button("-1h") { hour = (hour + 23) % 24; refreshTime() }, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(6) })
        stepRow.addView(button("+1h") { hour = (hour + 1) % 24; refreshTime() }, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(10) })
        stepRow.addView(button("-5m") { minute = (minute + 55) % 60; refreshTime() }, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(6) })
        stepRow.addView(button("+5m") { minute = (minute + 5) % 60; refreshTime() }, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(6) })
        stepRow.addView(button("+1m") { minute = (minute + 1) % 60; refreshTime() }, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(10) })
        if (!h24) stepRow.addView(button("AM/PM") { hour = (hour + 12) % 24; refreshTime() }, LinearLayout.LayoutParams(-2, dp(36)))
        box.addView(stepRow)

        val lbl = EditText(this).apply { hint = "Label (optional, e.g. Wake up)"; setSingleLine() }
        box.addView(lbl)

        val repRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, 0) }
        val repTxt = TextView(this).apply { text = "Repeat: Once"; textSize = 13f }
        val dayBtns = listOf("S", "M", "T", "W", "T", "F", "S")
        val dayViews = mutableListOf<TextView>()
        fun refreshRep() {
            repTxt.text = "Repeat: " + if (repeat == 0) "Once" else Clockwork.repeatName(repeat)
            dayViews.forEachIndexed { i, tv ->
                val on = repeat and (1 shl i) != 0
                tv.setTextColor(if (on) Color.BLACK else Color.WHITE)
                tv.background = round(if (on) CYAN else 0xFF2B3240.toInt(), 14)
            }
        }
        dayBtns.forEachIndexed { i, d ->
            val tv = TextView(this).apply {
                text = d; textSize = 13f; gravity = Gravity.CENTER
                setOnClickListener { repeat = repeat xor (1 shl i); refreshRep() }
            }
            dayViews += tv
            repRow.addView(tv, LinearLayout.LayoutParams(dp(34), dp(30)).apply { rightMargin = dp(5) })
        }
        repRow.addView(button("Daily") { repeat = if (repeat == Clockwork.DAILY) 0 else Clockwork.DAILY; refreshRep() }, LinearLayout.LayoutParams(-2, dp(30)).apply { leftMargin = dp(6) })
        box.addView(repTxt); box.addView(repRow)
        refreshRep()

        AlertDialog.Builder(this)
            .setTitle("New Alarm")
            .setView(box)
            .setPositiveButton("Set Alarm") { _, _ ->
                Clockwork.addAlarm(this, "%02d:%02d".format(hour, minute), lbl.text.toString().trim(), repeat)
                toast("Alarm set")
                showTab(0)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------------------------------------------------------- Tab 1: Timers

    private fun timersTab() {
        content.addView(headerView("Active Timers"))
        val active = Clockwork.list(this).filter { it.timer }
        if (active.isEmpty()) {
            content.addView(note("No timers running right now."))
        } else {
            val now = System.currentTimeMillis()
            for (it in active) {
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = round(CARD_BG, 14); setPadding(dp(14), dp(10), dp(12), dp(10))
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val rem = if (it.paused) it.pausedLeft else (it.at - now).coerceAtLeast(0)
                val tv = TextView(this).apply {
                    text = Clockwork.clock(rem) + if (it.paused) " (paused)" else ""
                    textSize = 24f; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(if (it.paused) 0xFFFFB020.toInt() else CYAN)
                }
                timerLabels += it.id to tv
                col.addView(tv)
                col.addView(TextView(this).apply { text = it.label; textSize = 13f; setTextColor(0xFF94A3B8.toInt()) })
                card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(button(if (it.paused) "Resume" else "Pause") {
                    if (it.paused) Clockwork.resume(this, it.label) else Clockwork.pause(this, it.label)
                    showTab(1)
                }, LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(6) })
                card.addView(button("+1m") { Clockwork.addTime(this, 60, it.label); showTab(1) },
                    LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(6) })
                card.addView(button("Cancel") { Clockwork.remove(this, it.id); showTab(1) }, LinearLayout.LayoutParams(-2, dp(36)))
                content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
        }

        content.addView(headerView("Quick Start"))
        val presets = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((sec, title) in listOf(60 to "1 min", 180 to "3 min", 300 to "5 min", 600 to "10 min", 900 to "15 min", 1800 to "30 min")) {
            presets.addView(button(title) { Clockwork.addTimer(this, sec, title); showTab(1) },
                LinearLayout.LayoutParams(-2, dp(38)).apply { rightMargin = dp(8) })
        }
        content.addView(presets)

        content.addView(headerView("Custom Timer"))
        val customBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = round(CARD_BG, 14); setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val valTxt = TextView(this).apply {
            textSize = 22f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        fun refreshCustom() {
            val h = customTimerSec / 3600; val m = (customTimerSec / 60) % 60; val s = customTimerSec % 60
            valTxt.text = if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
        }
        refreshCustom()
        customBox.addView(valTxt, LinearLayout.LayoutParams(dp(120), -2))
        for ((d, l) in listOf(-60 to "-1m", +60 to "+1m", -15 to "-15s", +15 to "+15s", +300 to "+5m")) {
            customBox.addView(button(l) { customTimerSec = (customTimerSec + d).coerceIn(10, 12 * 3600); refreshCustom() },
                LinearLayout.LayoutParams(-2, dp(36)).apply { rightMargin = dp(6) })
        }
        customBox.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        customBox.addView(button("Start", primary = true) { Clockwork.addTimer(this, customTimerSec, ""); showTab(1) }, LinearLayout.LayoutParams(-2, dp(38)))
        content.addView(customBox)
    }

    private fun updateTimerRows() {
        val now = System.currentTimeMillis()
        val list = Clockwork.list(this).associateBy { it.id }
        var changed = false
        for ((id, tv) in timerLabels) {
            val it = list[id]
            if (it == null) { changed = true; continue }
            val rem = if (it.paused) it.pausedLeft else (it.at - now).coerceAtLeast(0)
            tv.text = Clockwork.clock(rem) + if (it.paused) " (paused)" else ""
        }
        if (changed) showTab(1)
    }

    // ---------------------------------------------------------------- Tab 2: Stopwatch

    private fun stopwatchTab() {
        content.addView(headerView("Stopwatch"))
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = round(CARD_BG, 16); setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val disp = TextView(this).apply {
            textSize = 44f; setTextColor(CYAN); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        swDisplay = disp
        updateStopwatchView()
        left.addView(disp)

        val btnRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, 0) }
        lateinit var startBtn: Button
        startBtn = button(if (Stopwatch.running) "Pause" else "Start", primary = true) {
            Stopwatch.toggle()
            showTab(2)
        }
        val lapBtn = button("Lap") { if (Stopwatch.running || Stopwatch.elapsed() > 0L) { Stopwatch.lap(); showTab(2) } }
        val rstBtn = button("Reset") { Stopwatch.reset(); showTab(2) }
        btnRow.addView(startBtn, LinearLayout.LayoutParams(dp(102), dp(40)).apply { rightMargin = dp(8) })
        btnRow.addView(lapBtn, LinearLayout.LayoutParams(dp(84), dp(40)).apply { rightMargin = dp(8) })
        btnRow.addView(rstBtn, LinearLayout.LayoutParams(dp(84), dp(40)))
        left.addView(btnRow)
        box.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        val lapCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, 0, 0) }
        lapCol.addView(TextView(this).apply { text = "LAPS"; textSize = 12f; letterSpacing = 0.12f; setTextColor(0xFF94A3B8.toInt()) })
        val laps = Stopwatch.laps
        if (laps.isEmpty()) {
            lapCol.addView(note("No laps recorded."))
        } else {
            laps.take(8).forEachIndexed { idx, ms ->
                lapCol.addView(TextView(this).apply {
                    text = "Lap ${laps.size - idx}   \u00B7   ${Stopwatch.format(ms)}"
                    textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(4), 0, dp(2))
                })
            }
        }
        box.addView(lapCol, LinearLayout.LayoutParams(dp(220), -2))
        content.addView(box)
    }

    private fun updateStopwatchView() {
        swDisplay?.text = Stopwatch.format(Stopwatch.elapsed())
    }

    // ---------------------------------------------------------------- Tab 3: Calendar & Reminders

    private fun calendarTab() {
        val split = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // Left: Monthly calendar
        val calBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = round(CARD_BG, 14); setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val monthHead = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val ymLabel = TextView(this).apply {
            text = SimpleDateFormat("MMMM yyyy", Locale.ENGLISH).format(calMonth.time)
            textSize = 16f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); gravity = Gravity.CENTER
        }
        monthHead.addView(button("\u2039") { calMonth.add(Calendar.MONTH, -1); showTab(3) }, LinearLayout.LayoutParams(dp(42), dp(32)))
        monthHead.addView(ymLabel, LinearLayout.LayoutParams(0, -2, 1f))
        monthHead.addView(button("\u203A") { calMonth.add(Calendar.MONTH, 1); showTab(3) }, LinearLayout.LayoutParams(dp(42), dp(32)))
        calBox.addView(monthHead)

        val dowRow = LinearLayout(this).apply { setPadding(0, dp(6), 0, dp(2)) }
        for (d in listOf("S", "M", "T", "W", "T", "F", "S")) {
            dowRow.addView(TextView(this).apply { text = d; textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFF8A9199.toInt()) },
                LinearLayout.LayoutParams(0, dp(22), 1f))
        }
        calBox.addView(dowRow)

        val allItems = Clockwork.all(this)
        val dotDays = HashSet<String>()
        val keyCal = Calendar.getInstance()
        for (it in allItems) if (!it.timer && it.enabled) {
            keyCal.timeInMillis = it.at
            dotDays.add("${keyCal.get(Calendar.YEAR)}-${keyCal.get(Calendar.MONTH)}-${keyCal.get(Calendar.DAY_OF_MONTH)}")
        }

        val today = Calendar.getInstance()
        val mCal = (calMonth.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
        val y = mCal.get(Calendar.YEAR); val m = mCal.get(Calendar.MONTH)
        val firstDow = mCal.get(Calendar.DAY_OF_WEEK) - 1
        val maxDay = mCal.getActualMaximum(Calendar.DAY_OF_MONTH)
        var dayNum = 1
        for (week in 0..5) {
            if (dayNum > maxDay) break
            val row = LinearLayout(this)
            for (dow in 0..6) {
                val cellIndex = week * 7 + dow
                if (cellIndex < firstDow || dayNum > maxDay) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(36), 1f))
                } else {
                    val d = dayNum++
                    val isSel = (y == selYear && m == selMonth && d == selDay)
                    val isToday = (y == today.get(Calendar.YEAR) && m == today.get(Calendar.MONTH) && d == today.get(Calendar.DAY_OF_MONTH))
                    val hasDot = dotDays.contains("$y-$m-$d")
                    val tv = TextView(this).apply {
                        text = if (hasDot) "$d\u2022" else "$d"
                        textSize = 13f; gravity = Gravity.CENTER
                        setTextColor(when { isSel -> Color.BLACK; isToday -> CYAN; else -> Color.WHITE })
                        background = when {
                            isSel -> round(CYAN, 16)
                            isToday -> GradientDrawable().apply { setColor(0x222BE4FF); setStroke(dp(1), CYAN); cornerRadius = dp(16).toFloat() }
                            else -> null
                        }
                        setOnClickListener { selYear = y; selMonth = m; selDay = d; showTab(3) }
                    }
                    row.addView(tv, LinearLayout.LayoutParams(0, dp(36), 1f))
                }
            }
            calBox.addView(row)
        }
        split.addView(calBox, LinearLayout.LayoutParams(0, -2, 0.92f).apply { rightMargin = dp(12) })

        // Right: Reminders for selected date & upcoming
        val remCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val selCal = Calendar.getInstance().apply { set(selYear, selMonth, selDay) }
        val dateTitle = SimpleDateFormat("EEE, d MMM yyyy", Locale.ENGLISH).format(selCal.time)
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = dateTitle; textSize = 16f; setTextColor(CYAN); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(button("+ Add Reminder", primary = true) { addReminderDialog() }, LinearLayout.LayoutParams(-2, dp(34)))
        remCol.addView(top)

        val h24 = DateFormat.is24HourFormat(this)
        val selReqs = allItems.filter { it.reminder }.filter {
            keyCal.timeInMillis = it.at
            keyCal.get(Calendar.YEAR) == selYear && keyCal.get(Calendar.MONTH) == selMonth && keyCal.get(Calendar.DAY_OF_MONTH) == selDay
        }
        if (selReqs.isEmpty()) {
            remCol.addView(note("No reminders for this date."))
        } else {
            for (it in selReqs) remCol.addView(reminderCard(it, h24))
        }
        val upcoming = allItems.filter { it.reminder && it !in selReqs }.take(5)
        if (upcoming.isNotEmpty()) {
            remCol.addView(headerView("Upcoming"))
            for (it in upcoming) remCol.addView(reminderCard(it, h24))
        }
        split.addView(remCol, LinearLayout.LayoutParams(0, -2, 1.08f))
        content.addView(split)
    }

    private fun reminderCard(it: Clockwork.Item, h24: Boolean): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = round(CARD_BG, 12); setPadding(dp(12), dp(8), dp(10), dp(8))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val whenTxt = DateFormat.format(if (h24) "EEE d MMM  HH:mm" else "EEE d MMM  h:mm a", it.at).toString()
        col.addView(TextView(this).apply { text = it.label; textSize = 15f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) })
        col.addView(TextView(this).apply {
            text = whenTxt + if (it.repeat != 0) "  \u00B7  " + Clockwork.repeatName(it.repeat) else ""
            textSize = 12f; setTextColor(0xFF94A3B8.toInt())
        })
        card.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(button("Del") { Clockwork.remove(this, it.id); showTab(3) }, LinearLayout.LayoutParams(-2, dp(30)))
        return card.apply { layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) } }
    }

    private fun addReminderDialog() {
        val now = Calendar.getInstance()
        var hour = (now.get(Calendar.HOUR_OF_DAY) + 1) % 24
        var minute = 0
        val h24 = DateFormat.is24HourFormat(this)

        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(4)) }
        val selCal = Calendar.getInstance().apply { set(selYear, selMonth, selDay) }
        box.addView(TextView(this).apply {
            text = SimpleDateFormat("EEEE, d MMM yyyy", Locale.ENGLISH).format(selCal.time)
            textSize = 14f; setTextColor(CYAN); gravity = Gravity.CENTER
        })
        val timeTxt = TextView(this).apply { textSize = 24f; gravity = Gravity.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
        fun refreshTime() {
            timeTxt.text = if (h24) "%02d:%02d".format(hour, minute)
            else { val h12 = (hour % 12).let { if (it == 0) 12 else it }; "%d:%02d %s".format(h12, minute, if (hour < 12) "AM" else "PM") }
        }
        refreshTime(); box.addView(timeTxt)

        val stepRow = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(8)) }
        stepRow.addView(button("-1h") { hour = (hour + 23) % 24; refreshTime() }, LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(6) })
        stepRow.addView(button("+1h") { hour = (hour + 1) % 24; refreshTime() }, LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(10) })
        stepRow.addView(button("-5m") { minute = (minute + 55) % 60; refreshTime() }, LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(6) })
        stepRow.addView(button("+5m") { minute = (minute + 5) % 60; refreshTime() }, LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(10) })
        if (!h24) stepRow.addView(button("AM/PM") { hour = (hour + 12) % 24; refreshTime() }, LinearLayout.LayoutParams(-2, dp(34)))
        box.addView(stepRow)

        val noteIn = EditText(this).apply { hint = "What to remind you (e.g. Doctor visit)"; setSingleLine() }
        box.addView(noteIn)

        AlertDialog.Builder(this)
            .setTitle("New Reminder")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val text = noteIn.text.toString().trim().ifBlank { "Reminder" }
                val res = Clockwork.addReminderOnDate(this, text, selYear, selMonth, selDay, hour, minute)
                if (res != null) { toast("Reminder saved"); showTab(3) }
                else toast("Pick a future time")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ---------------------------------------------------------------- helpers

    private fun headerView(s: String) = TextView(this).apply {
        text = s.uppercase(); setTextColor(CYAN); textSize = 12f; letterSpacing = 0.12f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, dp(10), 0, dp(4))
    }

    private fun note(s: String) = TextView(this).apply {
        text = s; setTextColor(0xFF8A9199.toInt()); textSize = 13f; setPadding(0, dp(4), 0, dp(6))
    }

    private fun button(s: String, primary: Boolean = false, click: () -> Unit) = Button(this).apply {
        text = s; isAllCaps = false; textSize = 13f; stateListAnimator = null
        setTextColor(if (primary) Color.BLACK else 0xFFE6E9EE.toInt())
        background = round(if (primary) CYAN else 0xFF22262D.toInt(), 18)
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { click() }
    }

    private fun round(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    object Stopwatch {
        var running = false; private set
        private var startElapsed = 0L
        private var accum = 0L
        val laps = mutableListOf<Long>()

        fun elapsed(): Long = if (running) accum + (SystemClock.elapsedRealtime() - startElapsed) else accum
        fun toggle() {
            if (running) { accum += SystemClock.elapsedRealtime() - startElapsed; running = false }
            else { startElapsed = SystemClock.elapsedRealtime(); running = true }
        }
        fun lap() { laps.add(0, elapsed()) }
        fun reset() { running = false; accum = 0L; laps.clear() }
        fun format(ms: Long): String {
            val cs = (ms / 10L) % 100L; val s = (ms / 1000L) % 60L; val m = (ms / 60_000L) % 60L; val h = ms / 3_600_000L
            return if (h > 0) "%d:%02d:%02d.%02d".format(h, m, s, cs) else "%02d:%02d.%02d".format(m, s, cs)
        }
    }

    companion object {
        private const val CYAN = 0xFF2BE4FF.toInt()
        private const val CARD_BG = 0xFF141923.toInt()
    }
}
