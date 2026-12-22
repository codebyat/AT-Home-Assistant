package dev.at.robot

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.sin

/* The line along the top of the screen that says AT hears you: over her face and over any other app (a window of
 * its own, AT may draw over apps). Cyan and moving with your voice while she listens, violet and sweeping while she
 * thinks, cyan to violet with her voice while she speaks; gone when she waits. It takes no touches. */
class ListenBar(private val c: Context) {
    private var view: Bar? = null

    fun attach() {
        if (view != null) return
        val v = Bar(c)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, (c.resources.displayMetrics.density * 10).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP }
        try {
            (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(v, lp)
            view = v
            Bus.bar = { s, l -> if (s != null) v.state = s; if (l != null) v.level = l; v.invalidate() }
        } catch (e: Exception) { android.util.Log.w("AT", "listen bar: ${e.message}") }
    }

    fun detach() {
        Bus.bar = null
        view?.let { try { (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(it) } catch (e: Exception) {} }
        view = null
    }

    private class Bar(c: Context) : View(c) {
        var state = VoiceState.IDLE
        var level = 0f
        private var shown = 0f; private var lv = 0f; private var last = 0L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(cv: Canvas) {
            val now = SystemClock.uptimeMillis()
            val dt = if (last == 0L) 0.016f else ((now - last) / 1000f).coerceIn(0.001f, 0.1f); last = now
            val on = (state == VoiceState.LISTENING || state == VoiceState.THINKING || state == VoiceState.SPEAKING) &&
                !(Bus.atFront && Bus.buddyLook)                         // (her own signs on her screen: rings, a thought cloud)
            shown += ((if (on) 1f else 0f) - shown) * (1 - kotlin.math.exp(-dt / 0.12f))
            lv += (level - lv) * 0.4f
            if (shown < 0.01f) { if (on) postInvalidateOnAnimation(); return }
            val w = width.toFloat(); val h = height.toFloat(); val t = now / 1000f
            val (a, b) = when (state) {
                VoiceState.THINKING -> 0xFF9B7BFF.toInt() to 0xFF4D7CFF.toInt()
                VoiceState.MUTED -> 0xFFFF4F4F.toInt() to 0xFFFF7A4F.toInt()
                VoiceState.SPEAKING -> 0xFF2BE4FF.toInt() to 0xFFB07BFF.toInt()
                else -> 0xFF2BE4FF.toInt() to 0xFF3D7BFF.toInt()
            }
            // from the middle outwards, as wide as the voice is loud (a sweep while she thinks)
            val half = if (state == VoiceState.MUTED) w * 0.5f
                       else if (state == VoiceState.THINKING) w * 0.3f
                       else w * (0.18f + 0.32f * (0.35f + 0.65f * lv)) * (0.9f + 0.1f * abs(sin(t * 6f)))
            val cx = if (state == VoiceState.THINKING) w / 2 + sin(t * 2.4f) * w * 0.3f else w / 2
            p.shader = LinearGradient(cx - half, 0f, cx + half, 0f, intArrayOf(0x00000000, a, b, 0x00000000), floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP)
            p.alpha = (255 * shown).toInt()
            val th = if (state == VoiceState.MUTED) h * 0.35f else h * (0.4f + 0.35f * lv)
            cv.drawRoundRect(cx - half, 0f, cx + half, th, th / 2, th / 2, p)
            p.alpha = (70 * shown).toInt()                                 // a soft glow under it
            cv.drawRoundRect(cx - half, 0f, cx + half, h, h / 2, h / 2, p)
            if (state == VoiceState.MUTED && shown > 0.99f) return        // steady: no more frames needed
            postInvalidateOnAnimation()
        }
    }
}
