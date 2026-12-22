package dev.at.robot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

/* Where she lives: a sky for the time of day (the indigo night of the mock-ups with stars and the moon; a soft
 * morning; a blue day with clouds and grass; a sunset), a soft round glow behind her, little gold sparkles drifting,
 * the ground she stands on, and her speech bubble. The sky and ground are drawn once into a bitmap (again when the
 * time of day changes); the glow, sparkles, clouds and stars move live. */
class Scene {
    enum class Sky { MORNING, DAY, EVENING, NIGHT }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private val path = Path()
    private val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF262A5A.toInt() }
    private var bg: Bitmap? = null
    private var bgSky: Sky? = null; private var bgW = 0; private var bgH = 0; private var bgModern: Boolean? = null
    private val rnd = Random(7)
    private val sparks = Array(16) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), 0.4f + rnd.nextFloat() * 0.6f, rnd.nextFloat() * 6f) }
    private val stars = Array(40) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat() * 0.62f, 0.5f + rnd.nextFloat(), rnd.nextFloat() * 6f) }
    private val clouds = Array(3) { floatArrayOf(rnd.nextFloat(), 0.1f + rnd.nextFloat() * 0.25f, 0.7f + rnd.nextFloat() * 0.6f) }
    var sky = Sky.NIGHT; private set
    var groundY = 0f; private set
    var rain = 0f                                                  // 0..1 rain falling (the weather)

    fun skyNow(): Sky {
        val c = Calendar.getInstance(); val m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        return when (m) { in 360 until 600 -> Sky.MORNING; in 600 until 1050 -> Sky.DAY; in 1050 until 1170 -> Sky.EVENING; else -> Sky.NIGHT }
    }

    /* the ground's colours, for props that stand on it */
    fun grass() = sky == Sky.DAY || sky == Sky.MORNING

    fun drawBack(c: Canvas, w: Int, h: Int, t: Float, glowX: Float, glowY: Float, glowR: Float, dim: Float, modern: Boolean = false) {
        sky = skyNow()
        groundY = h * 0.9f
        if (bg == null || bgSky != sky || bgW != w || bgH != h || bgModern != modern) build(w, h, modern)
        c.drawBitmap(bg!!, 0f, 0f, bmpPaint)
        val W = w.toFloat(); val H = h.toFloat()
        if (modern) {
            // Soft radial spotlight on wall & warm-cool studio desk key light beneath the robot
            val nightDim = if (sky == Sky.NIGHT) 0.90f else if (sky == Sky.EVENING) 0.95f else 1f
            val hor = H * 0.745f
            val rSpot = maxOf(glowR * 2.15f, H * 0.74f)
            fill.shader = RadialGradient(glowX, hor - H * 0.06f, rSpot, intArrayOf(0x462F5568, 0x1E1A303E, 0x00000000), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
            fill.alpha = (255 * dim * nightDim).toInt().coerceIn(0, 255)
            c.save(); c.clipRect(0f, 0f, W, hor); c.drawCircle(glowX, hor - H * 0.06f, rSpot, fill); c.restore()
            fill.shader = RadialGradient(glowX, hor + H * 0.11f, maxOf(glowR * 1.65f, W * 0.30f), intArrayOf(0x364C6D80, 0x142A404D, 0x00000000), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.save(); c.clipRect(0f, hor, W, H); c.drawCircle(glowX, hor + H * 0.11f, maxOf(glowR * 1.65f, W * 0.30f), fill); c.restore()
            fill.shader = null; fill.alpha = 255
            return
        }
        // stars and the moon at night, twinkling
        if (sky == Sky.NIGHT || sky == Sky.EVENING) {
            val a = if (sky == Sky.NIGHT) 1f else 0.4f
            for (s in stars) {
                val tw = 0.45f + 0.55f * abs(sin(t * 1.3f * s[2] + s[3]))
                fill.color = 0xFFFFF4D6.toInt(); fill.alpha = (200 * tw * a * dim).toInt()
                c.drawCircle(s[0] * W, s[1] * H, H * 0.0032f * s[2], fill)
            }
        }
        // clouds drifting in the day
        if (sky == Sky.DAY || sky == Sky.MORNING) {
            for (k in clouds) {
                val x = ((k[0] + t * 0.004f * k[2]) % 1.3f - 0.15f) * W; val y = k[1] * H; val s = H * 0.07f * k[2]
                fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 150
                c.drawCircle(x, y, s, fill); c.drawCircle(x + s * 1.1f, y + s * 0.15f, s * 0.8f, fill); c.drawCircle(x - s * 1.0f, y + s * 0.2f, s * 0.7f, fill)
                rect.set(x - s * 1.6f, y, x + s * 1.8f, y + s * 0.8f); c.drawRoundRect(rect, s * 0.4f, s * 0.4f, fill)
            }
            fill.alpha = 255
        }
        // the glow behind her: two soft rings
        fill.shader = RadialGradient(glowX, glowY, glowR, intArrayOf(0x30FFFFFF, 0x18FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        fill.alpha = (255 * dim).toInt(); c.drawCircle(glowX, glowY, glowR, fill); fill.shader = null; fill.alpha = 255
        // sparkles drifting up
        if (sky != Sky.DAY) for (s in sparks) {
            val y = ((s[1] - t * 0.012f * s[2]) % 1f + 1f) % 1f
            val x = s[0] + sin(t * 0.3f + s[3]) * 0.01f
            fill.color = 0xFFFFE6A0.toInt(); fill.alpha = (170 * (0.4f + 0.6f * abs(sin(t * 1.1f + s[3]))) * dim).toInt()
            c.drawCircle(x * W, y * H * 0.88f, H * 0.0055f * s[2], fill)
        }
        fill.alpha = 255
    }

    /* rain over everything (from the weather) */
    fun drawFront(c: Canvas, w: Int, h: Int, t: Float) {
        if (rain < 0.02f) return
        fill.color = 0xFFBFD8FF.toInt(); fill.alpha = (120 * rain).toInt(); fill.strokeWidth = h * 0.004f
        for (i in 0 until 50) {
            val x = ((i * 0.618f + t * 0.05f) % 1f) * w; val y = ((i * 0.37f + t * 1.4f) % 1f) * h
            c.drawLine(x, y, x - h * 0.01f, y + h * 0.05f, fill)
        }
        fill.alpha = 255
    }

    private fun build(w: Int, h: Int, modern: Boolean) {
        bg?.recycle()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)      // (565 showed bands in the sky)
        val c = Canvas(b)
        if (modern) {
            val hor = h * 0.745f
            val (wTop, wBot, fTop, fBot) = when (sky) {
                Sky.MORNING -> listOf(0xFF090E14.toInt(), 0xFF14212C.toInt(), 0xFF25323E.toInt(), 0xFF080B0F.toInt())
                Sky.DAY -> listOf(0xFF080D13.toInt(), 0xFF121E28.toInt(), 0xFF222F3A.toInt(), 0xFF080B0F.toInt())
                Sky.EVENING -> listOf(0xFF070A10.toInt(), 0xFF111A24.toInt(), 0xFF1F2A34.toInt(), 0xFF07090D.toInt())
                Sky.NIGHT -> listOf(0xFF05080D.toInt(), 0xFF0D1620.toInt(), 0xFF19232D.toInt(), 0xFF05070B.toInt())
            }
            fill.shader = LinearGradient(0f, 0f, 0f, hor, wTop, wBot, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w.toFloat(), hor + 1f, fill)
            fill.shader = LinearGradient(0f, hor, 0f, h.toFloat(), fTop, fBot, Shader.TileMode.CLAMP)
            c.drawRect(0f, hor, w.toFloat(), h.toFloat(), fill)
            fill.shader = LinearGradient(0f, hor, w.toFloat(), hor, intArrayOf(0x00466478, 0x2674A4BE, 0x00466478), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            c.drawRect(0f, hor - 0.8f, w.toFloat(), hor + 1.0f, fill)
            fill.shader = null
            bg = b; bgSky = sky; bgW = w; bgH = h; bgModern = modern
            return
        }
        val (top, bottom) = when (sky) {
            Sky.MORNING -> 0xFF3F5AA0.toInt() to 0xFFD59A8E.toInt()
            Sky.DAY -> 0xFF3270BE.toInt() to 0xFF8CC4EA.toInt()
            Sky.EVENING -> 0xFF35296A.toInt() to 0xFFD8775A.toInt()
            Sky.NIGHT -> 0xFF2E3170.toInt() to 0xFF1A1B3A.toInt()
        }
        val g = h * 0.9f
        fill.shader = LinearGradient(0f, 0f, 0f, g, top, bottom, Shader.TileMode.CLAMP); c.drawRect(0f, 0f, w.toFloat(), g + 2, fill)
        // the moon (night) or a sun (morning, day)
        when (sky) {
            Sky.NIGHT -> { fill.shader = RadialGradient(w * 0.86f, h * 0.16f, h * 0.16f, 0x40FFF2C8, 0x00FFF2C8, Shader.TileMode.CLAMP); c.drawCircle(w * 0.86f, h * 0.16f, h * 0.16f, fill)
                fill.shader = null; fill.color = 0xFFFFF2C8.toInt(); c.drawCircle(w * 0.86f, h * 0.16f, h * 0.06f, fill)
                fill.color = top; c.drawCircle(w * 0.875f, h * 0.145f, h * 0.052f, fill) }
            Sky.DAY, Sky.MORNING -> { fill.shader = RadialGradient(w * 0.88f, h * 0.14f, h * 0.2f, 0x60FFF3B0, 0x00FFF3B0, Shader.TileMode.CLAMP); c.drawCircle(w * 0.88f, h * 0.14f, h * 0.2f, fill)
                fill.shader = null; fill.color = 0xFFFFF1A8.toInt(); c.drawCircle(w * 0.88f, h * 0.14f, h * 0.06f, fill) }
            Sky.EVENING -> { fill.shader = null; fill.color = 0xFFFFC07A.toInt(); c.drawCircle(w * 0.82f, g - h * 0.02f, h * 0.08f, fill) }
        }
        // the ground: grass by day, a soft dark floor at night
        val (g1, g2) = when (sky) {
            Sky.DAY -> 0xFF5FAE5C.toInt() to 0xFF3C7D3E.toInt()
            Sky.MORNING -> 0xFF5C9A63.toInt() to 0xFF3A6A46.toInt()
            Sky.EVENING -> 0xFF4B3D6A.toInt() to 0xFF2B2244.toInt()
            Sky.NIGHT -> 0xFF26285A.toInt() to 0xFF14152E.toInt()
        }
        fill.shader = LinearGradient(0f, g - h * 0.03f, 0f, h.toFloat(), g1, g2, Shader.TileMode.CLAMP)
        path.reset(); path.moveTo(0f, g); path.quadTo(w / 2f, g - h * 0.035f, w.toFloat(), g); path.lineTo(w.toFloat(), h.toFloat()); path.lineTo(0f, h.toFloat()); path.close()
        c.drawPath(path, fill); fill.shader = null
        bg = b; bgSky = sky; bgW = w; bgH = h; bgModern = modern
    }

    /* her speech bubble: white in Kids mode, dark frosted glass in Modern mode */
    fun bubble(c: Canvas, text: String, cx: Float, bottom: Float, tx: Float, w: Int, h: Int, alpha: Int, avoid: RectF? = null, modern: Boolean = false) {
        if (text.isBlank() || alpha < 5) return
        tp.textSize = h * 0.052f; tp.alpha = 255; tp.color = if (modern) 0xFFF2F6FA.toInt() else 0xFF262A5A.toInt()
        val maxW = (w * 0.46f).toInt()
        val tw = minOf(maxW.toFloat(), tp.measureText(text)).toInt().coerceAtLeast(10)
        val l = StaticLayout.Builder.obtain(text, 0, text.length, tp, tw).setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(3).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
        val padX = h * 0.05f; val padY = h * 0.03f
        val bw = l.width + padX * 2; val bh = l.height + padY * 2
        var left = (cx - bw / 2).coerceIn(w * 0.02f, w * 0.98f - bw); val top = bottom - bh
        // keep clear of the clock sign: to its left
        if (avoid != null && !avoid.isEmpty && left + bw > avoid.left && top < avoid.bottom) left = (avoid.left - bw - w * 0.01f).coerceAtLeast(w * 0.02f)
        fill.color = if (modern) 0xDF18222E.toInt() else 0xFFFFFFFF.toInt(); fill.alpha = if (modern) (225 * alpha / 255) else alpha
        rect.set(left, top, left + bw, bottom); c.drawRoundRect(rect, bh / 2.2f, bh / 2.2f, fill)
        if (modern) {
            val st = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = h * 0.003f; color = 0x558ED0F0; this.alpha = (85 * alpha / 255) }
            c.drawRoundRect(rect, bh / 2.2f, bh / 2.2f, st)
        }
        val tailX = tx.coerceIn(left + bh * 0.4f, left + bw - bh * 0.4f)
        path.reset(); path.moveTo(tailX - h * 0.025f, bottom - 1); path.lineTo(tailX + h * 0.025f, bottom - 1); path.lineTo(tailX, bottom + h * 0.035f); path.close()
        c.drawPath(path, fill)
        tp.alpha = alpha
        c.save(); c.translate(left + padX, top + padY); l.draw(c); c.restore()
    }
}
