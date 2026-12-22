package dev.at.robot

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/* AT while another app is on the screen (YouTube Music, the Play Store...): a black pill at the top, like the
 * iPhone's Dynamic Island, with her eyes in it.
 *   resting: her eyes blink and glance about;            listening: they grow, the rim glows cyan;
 *   thinking: they look up and wander, violet;            speaking: they move with her voice, and the pill widens
 *   music: happy ^ ^ arcs bouncing to the beat, bars;        to show a line of what she says;
 *   a timer running: its time left on the right;          muted (the button): eyes shut, a red mic-off dot.
 * Double tap: her face full screen again. Single tap: a boop (she squints). Its own window over other apps, only as
 * wide as the pill needs (touches beside it go to the app); it keeps the screen on, so only the button turns it off. */
class Island(private val c: Context) {
    private val wm = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val power = c.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val main = Handler(Looper.getMainLooper())
    private val d = c.resources.displayMetrics.density
    private var view: Pill? = null
    private var lp: WindowManager.LayoutParams? = null
    private var running = false
    @Volatile private var hiddenUntil = 0L

    fun start() { if (!running) { running = true; main.post(watch) } }
    fun stop() { running = false; main.removeCallbacks(watch); hide() }

    private val watch = object : Runnable {
        override fun run() {
            val want = !Bus.atFront && power.isInteractive && SystemClock.uptimeMillis() > hiddenUntil
            if (want && view == null) show() else if (!want && view != null) hide()
            view?.let { v -> resize(v.wantWidthDp()) }
            if (running) main.postDelayed(this, 300)
        }
    }

    private fun show() {
        val v = Pill(c) { open() }
        val p = WindowManager.LayoutParams(
            (W_SMALL * d).toInt(), (H * d).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (6 * d).toInt() }
        try { wm.addView(v, p); view = v; lp = p } catch (e: Exception) { android.util.Log.w("AT", "island: ${e.message}") }
    }

    /* the window follows the pill's width (grows at once, shrinks once the pill has) */
    private fun resize(dp: Int) {
        val v = view ?: return; val p = lp ?: return
        val px = (dp * d).toInt()
        if (px > p.width || (px < p.width && v.shownWidthPx() <= px + 2)) {
            p.width = px
            try { wm.updateViewLayout(v, p) } catch (e: Exception) {}
        }
    }

    private fun hide() { view?.let { try { wm.removeView(it) } catch (e: Exception) {} }; view = null; lp = null }

    private fun open() {
        hide()
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private inner class Pill(c: Context, val onOpen: () -> Unit) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF2F4F7.toInt(); typeface = Typeface.DEFAULT }
        private val r = RectF()
        private val path = android.graphics.Path()
        private val born = SystemClock.uptimeMillis()
        private var last = 0L
        private var grow = 0f; private var level = 0f; private var happy = 0f; private var bounce = 0f; private var boopUntil = 0L
        private var muted = 0f
        private var widthPx = W_SMALL * d
        private var blinkAt = 0L; private var nextBlink = born + 2500
        private var lookX = 0f; private var lookTo = 0f; private var nextLook = born + 1500
        private val bars = FloatArray(5)

        private val taps = GestureDetector(c, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { onOpen(); return true }
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (SystemClock.uptimeMillis() < openUntil) { controlTap(e.x); return true }
                boopUntil = SystemClock.uptimeMillis() + 700; return true
            }
            override fun onLongPress(e: MotionEvent) { openUntil = SystemClock.uptimeMillis() + 8000 }
            override fun onFling(a: MotionEvent?, b: MotionEvent, vx: Float, vy: Float): Boolean {
                if (vy < -600 && abs(vy) > abs(vx)) { hiddenUntil = SystemClock.uptimeMillis() + 10 * 60_000L; main.post { hide() }; return true }
                return false
            }
        })
        override fun onTouchEvent(e: MotionEvent) = taps.onTouchEvent(e)

        private fun speakingText(): String? = if (Bus.state == VoiceState.SPEAKING) Bus.said.takeIf { it.isNotBlank() } else null
        private fun timerText(): String? {
            val t = Clockwork.list(context).firstOrNull { it.timer } ?: return null
            val s = ((if (t.paused) t.pausedLeft else t.at - System.currentTimeMillis()) / 1000).coerceAtLeast(0)
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
        }

        private var openUntil = 0L
        private val ctl = FloatArray(4)                            // the controls' centres: prev, play, next, listen
        private fun controlTap(x: Float) {
            val i = ctl.indices.minByOrNull { abs(ctl[it] - x) } ?: return
            if (abs(ctl[i] - x) > height * 0.6f) return
            when (i) { 0 -> NowPlaying.prev(); 1 -> NowPlaying.toggle(); 2 -> NowPlaying.next(); 3 -> VoiceService.instance?.listen() }
            openUntil = SystemClock.uptimeMillis() + 5000
        }
        fun wantWidthDp(): Int = when {
            SystemClock.uptimeMillis() < openUntil -> W_WIDE
            speakingText() != null -> W_WIDE
            NowPlaying.title != null && Beat.playing -> W_WIDE
            timerText() != null || Beat.playing -> W_MID
            else -> W_SMALL
        }
        fun shownWidthPx() = widthPx.toInt()

        override fun onDraw(cv: Canvas) {
            val now = SystemClock.uptimeMillis()
            val dt = if (last == 0L) 0.016f else ((now - last) / 1000f).coerceIn(0.001f, 0.1f); last = now
            val s = Bus.state
            val listening = s == VoiceState.LISTENING
            val thinking = s == VoiceState.THINKING
            val speaking = s == VoiceState.SPEAKING
            val isMuted = false
            val music = Beat.playing && !listening && !thinking && !speaking && !isMuted
            val say = speakingText()
            val timer = if (say == null) timerText() else null
            val k = 1 - exp(-dt / 0.15f)
            grow += ((if (listening || thinking || speaking) 1f else 0f) - grow) * k
            happy += ((if (music) 1f else 0f) - happy) * k
            muted += ((if (isMuted) 1f else 0f) - muted) * k
            level += (Bus.lastLevel - level) * 0.35f
            bounce = maxOf(bounce * exp(-dt / 0.12f), if (music) Beat.beat else 0f)
            val appear = ((now - born) / 250f).coerceIn(0f, 1f)

            // the pill: its width eases to what it shows
            val modern = Settings.theme(context) != "kids"
            val h = height.toFloat()
            widthPx += (wantWidthDp() * d - widthPx) * (1 - exp(-dt / 0.12f))
            val pw = minOf(widthPx, width.toFloat()) * (0.3f + 0.7f * appear)
            val left = (width - pw) / 2
            r.set(left, h * 0.06f, left + pw, h * 0.94f)
            p.style = Paint.Style.FILL; p.color = if (modern) 0xEE0B121B.toInt() else 0xFF000000.toInt()
            cv.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.032f
            p.color = when { isMuted -> Colors.RED; thinking -> 0xFF9B7BFF.toInt(); else -> Colors.CYAN }
            p.alpha = (55 + 150 * grow + 60 * happy * bounce + 120 * muted).toInt().coerceIn(0, 255)
            cv.drawRoundRect(r, r.height() / 2, r.height() / 2, p)
            p.style = Paint.Style.FILL; p.alpha = 255
            if (appear < 1f) { postInvalidateOnAnimation(); return }

            // blinks and glances
            if (now >= nextBlink) { blinkAt = now; nextBlink = now + 2500 + (Math.random() * 4000).toLong() }
            if (now >= nextLook) { lookTo = if (Math.random() < 0.4) 0f else ((Math.random() - 0.5) * 2).toFloat(); nextLook = now + 1200 + (Math.random() * 2500).toLong() }
            val target = if (thinking) sin(now / 400f) else lookTo
            lookX += (target - lookX) * (1 - exp(-dt / 0.08f))
            val bt = (now - blinkAt) / 140f
            val blink = if (bt in 0f..2f) 1f - abs(1f - bt) else 0f
            val boop = now < boopUntil

            val side = say != null || timer != null || happy > 0.5f
            val eyesX = if (side) left + h * 0.62f else width / 2f
            val hr = h * 0.36f
            val hx = eyesX; val hy = h * 0.54f - bounce * happy * h * 0.06f
            val orbCol = when { isMuted -> 0xFF8A9199.toInt(); thinking -> 0xFF9B7BFF.toInt(); else -> Colors.CYAN }

            if (modern) {
                // Sleek Modern Studio mini robot head: neutral obsidian-graphite shell, ice-cyan orb, recessed OLED visor
                val headRX = hr * 1.06f; val headRY = hr * 0.84f
                // Tiny cyan antenna orb atop crown
                p.color = orbCol; p.alpha = (85 + 95 * maxOf(grow, happy)).toInt().coerceIn(0, 255)
                cv.drawCircle(hx, hy - headRY - hr * 0.16f, hr * 0.28f, p)
                p.alpha = 255; cv.drawCircle(hx, hy - headRY - hr * 0.16f, hr * 0.14f, p)
                // Graphite outer head + pearl crown sliver
                p.color = 0xFF21272E.toInt(); r.set(hx - headRX, hy - headRY, hx + headRX, hy + headRY)
                cv.drawRoundRect(r, hr * 0.68f, hr * 0.68f, p)
                p.color = 0xFFE1E6EB.toInt(); r.set(hx - hr * 0.40f, hy - headRY, hx + hr * 0.40f, hy - headRY + hr * 0.17f)
                cv.drawOval(r, p)
                // Glossy black recessed OLED visor
                p.color = 0xFF04070C.toInt(); r.set(hx - hr * 0.82f, hy - hr * 0.58f, hx + hr * 0.82f, hy + hr * 0.56f)
                cv.drawRoundRect(r, hr * 0.44f, hr * 0.44f, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.04f; p.color = 0xFF1A222A.toInt()
                cv.drawRoundRect(r, hr * 0.44f, hr * 0.44f, p); p.style = Paint.Style.FILL

                val cx = hx + lookX * hr * 0.14f
                val cy = hy - hr * 0.02f - grow * (if (thinking) hr * 0.07f else 0f)
                val ew = hr * 0.165f; var eh = hr * (0.24f + 0.04f * grow)
                if (speaking) eh *= 0.85f + 0.25f * level
                val sep = hr * 0.34f
                val eyeTint = if (thinking) 0xFF9B7BFF.toInt() else 0xFF64F2FF.toInt()

                for (sd in intArrayOf(-1, 1)) {
                    val ex = cx + sd * sep
                    when {
                        isMuted -> {
                            p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.09f; p.strokeCap = Paint.Cap.ROUND; p.color = 0xFF6D8898.toInt()
                            cv.drawLine(ex - ew, cy, ex + ew, cy, p); p.style = Paint.Style.FILL
                        }
                        happy > 0.5f || boop -> {
                            p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.10f; p.strokeCap = Paint.Cap.ROUND; p.color = eyeTint
                            cv.drawLine(ex - ew, cy + ew * 0.35f, ex, cy - ew * 0.45f, p)
                            cv.drawLine(ex, cy - ew * 0.45f, ex + ew, cy + ew * 0.35f, p)
                            p.style = Paint.Style.FILL
                        }
                        else -> {
                            val hh = maxOf(eh * (1 - blink), hr * 0.05f)
                            p.color = eyeTint; p.alpha = 55; cv.drawCircle(ex, cy, maxOf(ew, hh) * 1.45f, p)
                            p.alpha = 255; r.set(ex - ew, cy - hh, ex + ew, cy + hh); cv.drawRoundRect(r, ew, ew, p)
                        }
                    }
                }
                if (speaking) {
                    p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.06f; p.strokeCap = Paint.Cap.ROUND; p.color = 0xFF64F2FF.toInt()
                    val vw = hr * 0.24f * (0.4f + 0.6f * level)
                    cv.drawLine(hx - vw, hy + hr * 0.35f, hx + vw, hy + hr * 0.35f, p)
                    p.style = Paint.Style.FILL
                }
            } else {
                // Kids fluffy buddy mini head
                p.color = 0xFFC9A673.toInt(); cv.drawCircle(hx - hr * 0.72f, hy - hr * 0.72f, hr * 0.3f, p); cv.drawCircle(hx + hr * 0.72f, hy - hr * 0.72f, hr * 0.3f, p)
                p.color = 0xFFF2A79A.toInt(); cv.drawCircle(hx - hr * 0.72f, hy - hr * 0.72f, hr * 0.16f, p); cv.drawCircle(hx + hr * 0.72f, hy - hr * 0.72f, hr * 0.16f, p)
                p.color = 0xFFF1DDB8.toInt(); cv.drawCircle(hx, hy, hr, p)
                p.color = orbCol; p.alpha = (170 + 85 * maxOf(grow, happy)).toInt(); cv.drawCircle(hx, hy - hr * 1.12f, hr * 0.2f, p); p.alpha = 255
                val cx = hx + lookX * hr * 0.12f
                val cy = hy - hr * 0.1f - grow * (if (thinking) hr * 0.08f else 0f)
                val ew = hr * 0.17f; var eh = hr * (0.23f + 0.04f * grow)
                if (speaking) eh *= 0.8f + 0.35f * level
                val sep = hr * 0.38f
                p.color = 0xFFF49A9A.toInt(); p.alpha = 170
                cv.drawCircle(hx - hr * 0.55f, hy + hr * 0.25f, hr * 0.13f, p); cv.drawCircle(hx + hr * 0.55f, hy + hr * 0.25f, hr * 0.13f, p); p.alpha = 255
                p.color = 0xFF1A1414.toInt()
                for (sd in intArrayOf(-1, 1)) {
                    val ex = cx + sd * sep
                    when {
                        isMuted -> { p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.09f; p.strokeCap = Paint.Cap.ROUND
                            cv.drawLine(ex - ew, cy, ex + ew, cy, p); p.style = Paint.Style.FILL }
                        happy > 0.5f || boop -> {                            // ^ ^
                            p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.09f; p.strokeCap = Paint.Cap.ROUND
                            cv.drawLine(ex - ew, cy + ew * 0.4f, ex, cy - ew * 0.5f, p); cv.drawLine(ex, cy - ew * 0.5f, ex + ew, cy + ew * 0.4f, p)
                            p.style = Paint.Style.FILL
                        }
                        else -> {
                            val hh = maxOf(eh * (1 - blink), hr * 0.04f)
                            r.set(ex - ew, cy - hh, ex + ew, cy + hh); cv.drawOval(r, p)
                            if (blink < 0.5f) { p.color = 0xFFFFFFFF.toInt(); cv.drawCircle(ex - ew * 0.35f, cy - hh * 0.4f, ew * 0.32f, p); p.color = 0xFF1A1414.toInt() }
                        }
                    }
                }
                // a little mouth
                p.style = Paint.Style.STROKE; p.strokeWidth = hr * 0.06f; p.strokeCap = Paint.Cap.ROUND
                r.set(hx - hr * 0.13f, hy + hr * 0.12f, hx + hr * 0.13f, hy + hr * 0.36f)
                if (speaking) { p.style = Paint.Style.FILL; p.color = 0xFF7A2A2A.toInt(); r.set(hx - hr * 0.1f, hy + hr * 0.2f, hx + hr * 0.1f, hy + hr * (0.26f + 0.16f * level)); cv.drawOval(r, p) }
                else cv.drawArc(r, 20f, 140f, false, p)
                p.style = Paint.Style.FILL
            }
            val textX = eyesX + h * 0.55f
            val textW = (left + pw - h * 0.4f - textX).toInt()
            when {
                isMuted -> {                                             // a red dot with a slash: the mics are off
                    val mx = left + pw - h * 0.55f
                    p.color = Colors.RED; cv.drawCircle(mx, h / 2, h * 0.16f, p)
                    p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.05f; p.color = 0xFF000000.toInt()
                    cv.drawLine(mx - h * 0.1f, h / 2 + h * 0.1f, mx + h * 0.1f, h / 2 - h * 0.1f, p); p.style = Paint.Style.FILL
                }
                say != null && textW > 20 -> {                           // what she says, the end of it
                    tp.textSize = h * 0.3f
                    val line = TextUtils.ellipsize(say.takeLast(120), tp, textW.toFloat(), TextUtils.TruncateAt.START).toString()
                    cv.drawText(line, textX, h / 2 + tp.textSize * 0.35f, tp)
                }
                SystemClock.uptimeMillis() < openUntil && textW > 20 -> {     // the controls: prev, play/pause, next, listen now
                    val n = 4; val gap = textW / n.toFloat(); val cy = h / 2
                    for (i in 0 until n) {
                        val cx = textX + gap * (i + 0.5f); ctl[i] = cx
                        p.color = if (i == 3) Colors.CYAN else 0xFFF2F4F7.toInt()
                        val br = h * 0.2f
                        when (i) {
                            0 -> { path.reset(); path.moveTo(cx + br * 0.4f, cy - br * 0.6f); path.lineTo(cx - br * 0.5f, cy); path.lineTo(cx + br * 0.4f, cy + br * 0.6f); path.close(); cv.drawPath(path, p); cv.drawRect(cx - br * 0.7f, cy - br * 0.6f, cx - br * 0.5f, cy + br * 0.6f, p) }
                            1 -> if (NowPlaying.playing) { cv.drawRect(cx - br * 0.5f, cy - br * 0.6f, cx - br * 0.15f, cy + br * 0.6f, p); cv.drawRect(cx + br * 0.15f, cy - br * 0.6f, cx + br * 0.5f, cy + br * 0.6f, p) }
                                 else { path.reset(); path.moveTo(cx - br * 0.4f, cy - br * 0.6f); path.lineTo(cx + br * 0.6f, cy); path.lineTo(cx - br * 0.4f, cy + br * 0.6f); path.close(); cv.drawPath(path, p) }
                            2 -> { path.reset(); path.moveTo(cx - br * 0.4f, cy - br * 0.6f); path.lineTo(cx + br * 0.5f, cy); path.lineTo(cx - br * 0.4f, cy + br * 0.6f); path.close(); cv.drawPath(path, p); cv.drawRect(cx + br * 0.5f, cy - br * 0.6f, cx + br * 0.7f, cy + br * 0.6f, p) }
                            3 -> { r.set(cx - br * 0.35f, cy - br * 0.7f, cx + br * 0.35f, cy + br * 0.25f); cv.drawRoundRect(r, br * 0.35f, br * 0.35f, p)
                                p.style = Paint.Style.STROKE; p.strokeWidth = h * 0.03f; r.set(cx - br * 0.6f, cy - br * 0.4f, cx + br * 0.6f, cy + br * 0.5f); cv.drawArc(r, 0f, 180f, false, p); cv.drawLine(cx, cy + br * 0.5f, cx, cy + br * 0.75f, p); p.style = Paint.Style.FILL }
                        }
                    }
                }
                happy > 0.02f && NowPlaying.title != null && textW > 60 -> {   // music: the song's title beside her bopping face
                    tp.textSize = h * 0.27f; tp.color = 0xFFF2F4F7.toInt()
                    val line = TextUtils.ellipsize(NowPlaying.title + (if (NowPlaying.artist.isNotEmpty()) " \u00B7 " + NowPlaying.artist else ""), tp, textW.toFloat(), TextUtils.TruncateAt.END).toString()
                    cv.drawText(line, textX, h / 2 + tp.textSize * 0.35f, tp)
                }
                timer != null && textW > 20 -> {
                    tp.textSize = h * 0.36f; tp.color = Colors.YELLOW
                    cv.drawText(timer, left + pw - h * 0.4f - tp.measureText(timer), h / 2 + tp.textSize * 0.36f, tp)
                    tp.color = 0xFFF2F4F7.toInt()
                }
                happy > 0.02f -> {                                       // five little bars
                    val bw = h * 0.07f; val x0 = left + pw - h * 0.4f - bw * 1.8f * 4 - bw; val maxH = h * 0.5f
                    for (i in 0 until 5) {
                        bars[i] += (Beat.bands[(i * 3 + 1).coerceAtMost(Beat.BANDS - 1)] - bars[i]) * 0.5f
                        val bh = maxH * (0.15f + 0.85f * bars[i]) * happy
                        val x = x0 + i * bw * 1.8f
                        p.color = mixColor(Colors.CYAN, 0xFFB07BFF.toInt(), i / 4f); p.alpha = (255 * happy).toInt()
                        r.set(x, h / 2 - bh / 2, x + bw, h / 2 + bh / 2)
                        cv.drawRoundRect(r, bw / 2, bw / 2, p)
                    }
                    p.alpha = 255
                }
            }
            // still: fewer frames (muted, nothing moving); else smooth
            if (isMuted && muted > 0.99f) postInvalidateDelayed(500) else postInvalidateOnAnimation()
        }
    }

    companion object { const val W_SMALL = 220; const val W_MID = 280; const val W_WIDE = 460; const val H = 64 }
}
