package dev.at.robot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/* Her world, over the sky (Scene): the yard outside her house, and the room inside it.
 *   yard: hills and two round trees far away, her round dome house at the left (an arched door, a round window that
 *         glows at night, a chimney with a little smoke), a wooden fence, flowers in the grass that sway.
 *   room: a warm wall and a wooden floor; from the left: the door, the closet (it opens, clothes inside), the window
 *         (the same sky as outside, curtains), the TV on a stand with the bean bag before it, her bed at the right
 *         (a pillow, a blanket), a lamp that glows at night, a shelf with her trophies, a wall clock.
 * Still parts are drawn once into bitmaps (again when the time of day changes); moving parts live. Positions are
 * fractions of the screen so activities can find things (door, closet, bed, TV, bean bag). */
class World {
    enum class Place { YARD, ROOM }

    companion object {
        // the yard
        const val HOUSE_X = 0.12f; const val HOUSE_DOOR_X = 0.13f
        // the room (x as a fraction of the width; tops as fractions of the height)
        const val ROOM_DOOR_X = 0.05f
        const val CLOSET_L = 0.1f; const val CLOSET_R = 0.29f; const val CLOSET_TOP = 0.22f
        const val WIN_L = 0.39f; const val WIN_R = 0.57f; const val WIN_T = 0.1f; const val WIN_B = 0.44f
        const val TV_L = 0.6f; const val TV_R = 0.73f; const val TV_T = 0.45f; const val TV_B = 0.64f
        const val BEANBAG_X = 0.5f
        const val BED_L = 0.76f; const val BED_R = 0.99f; const val BED_TOP = 0.7f        // the mattress's top
        const val SHELF_Y = 0.22f
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val bmp = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF(); private val path = Path()
    private var yard: Bitmap? = null; private var room: Bitmap? = null
    private var builtFor: Scene.Sky? = null; private var bw = 0; private var bh = 0; private var builtModern: Boolean? = null
    var modernTheme = true
    private val flowers = Array(18) { val r = Random(it * 31 + 7); floatArrayOf(0.25f + r.nextFloat() * 0.72f, 0.905f + r.nextFloat() * 0.07f, r.nextInt(4).toFloat(), r.nextFloat() * 6f) }
    var closetOpen = 0f                        // 0 shut .. 1 open (the costume activity)
    var tvOn = 0f                              // 0 off .. 1 on (TV time); the picture is drawn live
    var tvChannel = 0                          // increments when tapped
    var doorOpen = 0f                          // the house's (or room's) door, 0 .. 1

    private fun ensure(w: Int, h: Int, sky: Scene.Sky) {
        if (modernTheme) {
            if (builtModern != true) { yard?.recycle(); room?.recycle(); yard = null; room = null; builtModern = true }
            return
        }
        if (yard != null && builtFor == sky && bw == w && bh == h && builtModern == false) return
        yard?.recycle(); room?.recycle()
        yard = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buildYard(Canvas(it), w.toFloat(), h.toFloat(), sky) }
        room = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buildRoom(Canvas(it), w.toFloat(), h.toFloat(), sky) }
        builtFor = sky; bw = w; bh = h; builtModern = false
    }

    /* over the sky: the place's still picture, then its moving bits */
    fun draw(c: Canvas, place: Place, w: Int, h: Int, sky: Scene.Sky, t: Float) {
        ensure(w, h, sky)
        if (modernTheme) return
        val W = w.toFloat(); val H = h.toFloat()
        if (place == Place.YARD) {
            c.drawBitmap(yard!!, 0f, 0f, bmp)
            val night = sky == Scene.Sky.NIGHT || sky == Scene.Sky.EVENING
            // the house's window glows at night; smoke from the chimney when it is cold or evening
            if (night) { fill.shader = RadialGradient(W * HOUSE_X, H * 0.64f, H * 0.12f, 0x66FFD58A, 0x00FFD58A, Shader.TileMode.CLAMP); c.drawCircle(W * HOUSE_X, H * 0.64f, H * 0.12f, fill); fill.shader = null }
            for (k in 0..3) {
                val ph = ((t * 0.12f + k / 4f) % 1f)
                fill.color = 0xFFEDEDF2.toInt(); fill.alpha = (110 * (1 - ph)).toInt()
                c.drawCircle(W * (HOUSE_X + 0.055f) + sin(t + k) * W * 0.01f + ph * W * 0.03f, H * 0.4f - ph * H * 0.2f, H * (0.015f + 0.02f * ph), fill)
            }
            fill.alpha = 255
            // the door opening (she goes in or comes out)
            if (doorOpen > 0.01f) { fill.color = 0xFF2A1A12.toInt(); rect.set(W * (HOUSE_DOOR_X - 0.03f), H * 0.69f, W * (HOUSE_DOOR_X + 0.03f), H * 0.9f)
                path.reset(); path.addRoundRect(rect, floatArrayOf(W * 0.03f, W * 0.03f, W * 0.03f, W * 0.03f, 0f, 0f, 0f, 0f), Path.Direction.CW); c.save(); c.clipPath(path)
                c.drawRect(rect, fill); fill.color = 0xFF9A6A40.toInt(); rect.set(W * (HOUSE_DOOR_X - 0.03f), H * 0.69f, W * (HOUSE_DOOR_X - 0.03f + 0.06f * (1 - doorOpen)), H * 0.9f); c.drawRect(rect, fill); c.restore() }
            // flowers in the grass, swaying
            for (f in flowers) {
                val x = f[0] * W + sin(t * 1.3f + f[3]) * W * 0.003f; val y = f[1] * H
                stroke.color = 0xFF3E8A46.toInt(); stroke.strokeWidth = H * 0.004f; c.drawLine(f[0] * W, y + H * 0.02f, x, y, stroke)
                fill.color = when (f[2].toInt()) { 0 -> 0xFFFF8FB8.toInt(); 1 -> 0xFFFFE066.toInt(); 2 -> 0xFFB79CFF.toInt(); else -> 0xFFFFFFFF.toInt() }
                for (k in 0..4) { val a = k * 2 * PI.toFloat() / 5 + t * 0.2f; c.drawCircle(x + cos(a) * H * 0.008f, y + sin(a) * H * 0.008f, H * 0.006f, fill) }
                fill.color = 0xFFFFC44D.toInt(); c.drawCircle(x, y, H * 0.005f, fill)
            }
        } else {
            c.drawBitmap(room!!, 0f, 0f, bmp)
            // the window: the real sky outside, a moon or a sun
            drawWindowSky(c, W, H, sky, t)
            // the lamp's glow at night
            if (sky == Scene.Sky.NIGHT || sky == Scene.Sky.EVENING) { fill.shader = RadialGradient(W * 0.345f, H * 0.5f, H * 0.3f, 0x55FFD89A, 0x00FFD89A, Shader.TileMode.CLAMP); c.drawCircle(W * 0.345f, H * 0.5f, H * 0.3f, fill); fill.shader = null }
            // the closet's doors (they swing open), clothes inside
            drawCloset(c, W, H)
            // the TV's picture: a little cartoon (a ball bouncing over hills, colours changing)
            drawTv(c, W, H, t)
            drawWallClock(c, W, H)
        }
    }

    // ---------------------------------------------------------------- the yard

    private fun buildYard(c: Canvas, W: Float, H: Float, sky: Scene.Sky) {
        val g = H * 0.9f
        val (far, near) = when (sky) {
            Scene.Sky.DAY -> 0xFF7FBF8A.toInt() to 0xFF5FAE5C.toInt()
            Scene.Sky.MORNING -> 0xFF8AA6A0.toInt() to 0xFF5C9A63.toInt()
            Scene.Sky.EVENING -> 0xFF6A4F7A.toInt() to 0xFF4B3D6A.toInt()
            Scene.Sky.NIGHT -> 0xFF2E3466.toInt() to 0xFF23285A.toInt()
        }
        // far hills, then near hills
        fill.color = far; path.reset(); path.moveTo(0f, g); path.quadTo(W * 0.2f, g - H * 0.3f, W * 0.45f, g - H * 0.12f); path.quadTo(W * 0.7f, g - H * 0.32f, W, g - H * 0.15f); path.lineTo(W, g); path.close(); c.drawPath(path, fill)
        // two round trees on the hills
        for ((tx, s) in listOf(0.66f to 1f, 0.8f to 0.8f)) {
            val ty = g - H * 0.2f
            fill.color = 0xFF6B4A32.toInt(); rect.set(W * tx - H * 0.012f * s, ty - H * 0.02f, W * tx + H * 0.012f * s, g - H * 0.08f); c.drawRect(rect, fill)
            fill.color = mixColor(near, 0xFF1E5A2E.toInt(), 0.35f); c.drawCircle(W * tx, ty - H * 0.07f * s, H * 0.085f * s, fill)
            fill.color = mixColor(near, 0xFFFFFFFF.toInt(), 0.12f); c.drawCircle(W * tx - H * 0.03f * s, ty - H * 0.1f * s, H * 0.04f * s, fill)
        }
        fill.color = near; path.reset(); path.moveTo(0f, g); path.quadTo(W * 0.35f, g - H * 0.12f, W * 0.62f, g - H * 0.05f); path.quadTo(W * 0.85f, g - H * 0.1f, W, g - H * 0.04f); path.lineTo(W, g); path.close(); c.drawPath(path, fill)
        // the fence behind her
        val wood = if (sky == Scene.Sky.NIGHT) 0xFF6E5A4A.toInt() else 0xFFC9A57A.toInt()
        fill.color = wood
        rect.set(W * 0.25f, g - H * 0.12f, W * 0.58f, g - H * 0.1f); c.drawRect(rect, fill)
        rect.set(W * 0.25f, g - H * 0.06f, W * 0.58f, g - H * 0.04f); c.drawRect(rect, fill)
        var x = W * 0.26f
        while (x < W * 0.58f) { path.reset(); path.moveTo(x, g); path.lineTo(x, g - H * 0.14f); path.lineTo(x + W * 0.008f, g - H * 0.16f); path.lineTo(x + W * 0.016f, g - H * 0.14f); path.lineTo(x + W * 0.016f, g); path.close(); c.drawPath(path, fill); x += W * 0.035f }
        // her house: a round dome, a terracotta cap, an arched door, a round window, a chimney
        val hx = W * HOUSE_X; val hw = W * 0.105f; val top = H * 0.46f
        fill.shader = LinearGradient(0f, top, 0f, g, 0xFFFFE2C2.toInt(), 0xFFE9B98C.toInt(), Shader.TileMode.CLAMP)
        rect.set(hx - hw, top, hx + hw, g + H * 0.25f); c.drawOval(rect, fill); fill.shader = null
        fill.color = 0xFFD9694F.toInt(); path.reset(); rect.set(hx - hw, top, hx + hw, g + H * 0.25f); path.addOval(rect, Path.Direction.CW)
        c.save(); c.clipPath(path); rect.set(hx - hw * 1.2f, top - H * 0.05f, hx + hw * 1.2f, top + H * 0.09f); c.drawOval(rect, fill); c.restore()
        fill.color = 0xFF8C5A3A.toInt(); rect.set(hx + hw * 0.4f, top - H * 0.02f, hx + hw * 0.62f, top + H * 0.08f); c.drawRect(rect, fill)
        fill.color = if (sky == Scene.Sky.NIGHT || sky == Scene.Sky.EVENING) 0xFFFFD58A.toInt() else 0xFF9FD4F0.toInt()
        c.drawCircle(hx, H * 0.6f, H * 0.04f, fill)
        stroke.color = 0xFF8C5A3A.toInt(); stroke.strokeWidth = H * 0.008f; c.drawCircle(hx, H * 0.6f, H * 0.04f, stroke)
        c.drawLine(hx - H * 0.04f, H * 0.6f, hx + H * 0.04f, H * 0.6f, stroke); c.drawLine(hx, H * 0.56f, hx, H * 0.64f, stroke)
        fill.color = 0xFF9A6A40.toInt(); path.reset(); rect.set(W * (HOUSE_DOOR_X - 0.03f), H * 0.69f, W * (HOUSE_DOOR_X + 0.03f), H * 0.9f)
        path.addRoundRect(rect, floatArrayOf(W * 0.03f, W * 0.03f, W * 0.03f, W * 0.03f, 0f, 0f, 0f, 0f), Path.Direction.CW); c.drawPath(path, fill)
        fill.color = 0xFFFFD27A.toInt(); c.drawCircle(W * (HOUSE_DOOR_X + 0.018f), H * 0.8f, H * 0.008f, fill)
    }

    // ---------------------------------------------------------------- modern studio interior (minimalist dark loft)

    private fun buildModernRoom(c: Canvas, W: Float, H: Float, sky: Scene.Sky) {
        val g = H * 0.86f
        val night = sky == Scene.Sky.NIGHT || sky == Scene.Sky.EVENING
        fill.shader = LinearGradient(0f, 0f, 0f, g, if (night) 0xFF0A0E16.toInt() else 0xFF101824.toInt(), if (night) 0xFF131B28.toInt() else 0xFF1C2838.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W, g, fill); fill.shader = null
        fill.shader = LinearGradient(0f, g, 0f, H, 0xFF1D222B.toInt(), 0xFF0B0E14.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, g, W, H, fill); fill.shader = null
        fill.color = 0xFF080C12.toInt(); c.drawRect(0f, g - H * 0.014f, W, g, fill)
        // Minimalist charcoal rug
        fill.color = 0xFF1A222E.toInt(); rect.set(W * 0.36f, g + H * 0.03f, W * 0.66f, g + H * 0.12f); c.drawOval(rect, fill)
        stroke.color = 0x336090B0; stroke.strokeWidth = H * 0.003f; c.drawOval(rect, stroke)
        // Slim dark doorway (left)
        fill.color = 0xFF18202B.toInt(); rect.set(W * 0.0f, H * 0.34f, W * 0.085f, g); c.drawRoundRect(rect, W * 0.006f, W * 0.006f, fill)
        // Minimalist wardrobe frame
        fill.color = 0xFF1C2430.toInt(); rect.set(W * CLOSET_L, H * CLOSET_TOP, W * CLOSET_R, g); c.drawRoundRect(rect, W * 0.008f, W * 0.008f, fill)
        fill.color = 0xFF10151D.toInt(); rect.set(W * (CLOSET_L + 0.008f), H * (CLOSET_TOP + 0.02f), W * (CLOSET_R - 0.008f), g - H * 0.02f); c.drawRect(rect, fill)
        // Architectural window frame (no pink curtains)
        fill.color = 0xFF0C1018.toInt(); rect.set(W * WIN_L - H * 0.012f, H * WIN_T - H * 0.012f, W * WIN_R + H * 0.012f, H * WIN_B + H * 0.012f); c.drawRoundRect(rect, H * 0.014f, H * 0.014f, fill)
        // Sleek credenza + dark TV bezel
        fill.color = 0xFF181E28.toInt(); rect.set(W * (TV_L - 0.01f), H * (TV_B + 0.02f), W * (TV_R + 0.01f), g); c.drawRoundRect(rect, W * 0.006f, W * 0.006f, fill)
        fill.color = 0xFF090C11.toInt(); rect.set(W * TV_L, H * TV_T, W * TV_R, H * TV_B); c.drawRoundRect(rect, H * 0.012f, H * 0.012f, fill)
        // Modern slate ottoman/beanbag
        fill.shader = RadialGradient(W * BEANBAG_X - H * 0.02f, g - H * 0.06f, H * 0.13f, 0xFF2E3B4E.toInt(), 0xFF18202C.toInt(), Shader.TileMode.CLAMP)
        rect.set(W * BEANBAG_X - H * 0.12f, g - H * 0.11f, W * BEANBAG_X + H * 0.12f, g + H * 0.025f); c.drawOval(rect, fill); fill.shader = null
        // Minimalist low platform bed
        fill.color = 0xFF202834.toInt(); rect.set(W * (BED_R - 0.02f), H * 0.50f, W * BED_R, g); c.drawRoundRect(rect, W * 0.008f, W * 0.008f, fill)
        rect.set(W * BED_L, H * (BED_TOP + 0.04f), W * (BED_R - 0.01f), g); c.drawRoundRect(rect, W * 0.008f, W * 0.008f, fill)
        fill.color = 0xFFCED8E4.toInt(); rect.set(W * BED_L, H * BED_TOP, W * (BED_R - 0.02f), H * (BED_TOP + 0.07f)); c.drawRoundRect(rect, H * 0.025f, H * 0.025f, fill)
        fill.color = 0xFFE6EDF5.toInt(); rect.set(W * (BED_R - 0.11f), H * (BED_TOP - 0.055f), W * (BED_R - 0.025f), H * (BED_TOP + 0.02f)); c.drawRoundRect(rect, H * 0.03f, H * 0.03f, fill)
        fill.color = 0xFF2B3A4E.toInt(); rect.set(W * BED_L, H * (BED_TOP - 0.005f), W * (BED_L + 0.07f), H * (BED_TOP + 0.07f)); c.drawRoundRect(rect, H * 0.02f, H * 0.02f, fill)
        // Sleek floor lamp
        fill.color = 0xFF3E4A59.toInt(); rect.set(W * 0.342f, H * 0.46f, W * 0.348f, g); c.drawRect(rect, fill)
        fill.color = if (night) 0xFFFFDFB0.toInt() else 0xFF607082.toInt()
        path.reset(); path.moveTo(W * 0.324f, H * 0.46f); path.lineTo(W * 0.366f, H * 0.46f); path.lineTo(W * 0.358f, H * 0.395f); path.lineTo(W * 0.332f, H * 0.395f); path.close(); c.drawPath(path, fill)
        // Minimal floating shelf
        fill.color = 0xFF222A36.toInt(); rect.set(W * 0.77f, H * SHELF_Y, W * 0.96f, H * (SHELF_Y + 0.016f)); c.drawRect(rect, fill)
    }

    // ---------------------------------------------------------------- the room (Kids theme)

    private fun buildRoom(c: Canvas, W: Float, H: Float, sky: Scene.Sky) {
        val g = H * 0.86f
        val night = sky == Scene.Sky.NIGHT || sky == Scene.Sky.EVENING
        // the wall (soft dots), the floor (planks), a skirting board
        fill.shader = LinearGradient(0f, 0f, 0f, g, if (night) 0xFF5A4A7A.toInt() else 0xFFF6D9C2.toInt(), if (night) 0xFF3E3460.toInt() else 0xFFE9BFA3.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, W, g, fill); fill.shader = null
        fill.color = if (night) 0x18FFFFFF else 0x22FFFFFF
        var yy = H * 0.05f; var row = 0
        while (yy < g) { var xx = if (row % 2 == 0) W * 0.02f else W * 0.05f; while (xx < W) { c.drawCircle(xx, yy, H * 0.006f, fill); xx += W * 0.06f }; yy += H * 0.08f; row++ }
        fill.shader = LinearGradient(0f, g, 0f, H, if (night) 0xFF7A5A40.toInt() else 0xFFC48E5E.toInt(), if (night) 0xFF4E3826.toInt() else 0xFF9A6A40.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, g, W, H, fill); fill.shader = null
        stroke.color = 0x33000000; stroke.strokeWidth = H * 0.003f
        var px = 0f; while (px < W) { c.drawLine(px, g, px - W * 0.03f, H, stroke); px += W * 0.08f }
        fill.color = if (night) 0xFF3A2A4A.toInt() else 0xFFFFF4EA.toInt(); c.drawRect(0f, g - H * 0.02f, W, g, fill)
        // the rug
        fill.color = if (night) 0xFF8A5A9A.toInt() else 0xFFE88FA0.toInt(); rect.set(W * 0.36f, g + H * 0.03f, W * 0.66f, g + H * 0.12f); c.drawOval(rect, fill)
        fill.color = if (night) 0xFFB07ABF.toInt() else 0xFFF6B8C4.toInt(); rect.set(W * 0.39f, g + H * 0.045f, W * 0.63f, g + H * 0.105f); c.drawOval(rect, fill)
        // the door (left)
        fill.color = 0xFF9A6A40.toInt(); rect.set(W * 0.0f, H * 0.34f, W * 0.085f, g); c.drawRoundRect(rect, W * 0.01f, W * 0.01f, fill)
        fill.color = 0xFFFFD27A.toInt(); c.drawCircle(W * 0.07f, H * 0.62f, H * 0.009f, fill)
        // the closet's body (the doors are drawn live)
        fill.color = 0xFF8A5A36.toInt(); rect.set(W * CLOSET_L, H * CLOSET_TOP, W * CLOSET_R, g); c.drawRoundRect(rect, W * 0.008f, W * 0.008f, fill)
        fill.color = 0xFF4A2E1C.toInt(); rect.set(W * (CLOSET_L + 0.008f), H * (CLOSET_TOP + 0.02f), W * (CLOSET_R - 0.008f), g - H * 0.02f); c.drawRect(rect, fill)
        // the window frame and curtains (the sky inside is live)
        fill.color = 0xFFFFF4EA.toInt(); rect.set(W * WIN_L - H * 0.015f, H * WIN_T - H * 0.015f, W * WIN_R + H * 0.015f, H * WIN_B + H * 0.015f); c.drawRoundRect(rect, H * 0.02f, H * 0.02f, fill)
        fill.color = if (night) 0xFF6A7AC8.toInt() else 0xFF8FC8E8.toInt(); rect.set(W * WIN_L, H * WIN_T, W * WIN_R, H * WIN_B); c.drawRect(rect, fill)
        // the TV stand and the TV's frame
        fill.color = 0xFF6A4A32.toInt(); rect.set(W * (TV_L - 0.01f), H * (TV_B + 0.02f), W * (TV_R + 0.01f), g); c.drawRoundRect(rect, W * 0.006f, W * 0.006f, fill)
        fill.color = 0xFF22222A.toInt(); rect.set(W * TV_L, H * TV_T, W * TV_R, H * TV_B); c.drawRoundRect(rect, H * 0.015f, H * 0.015f, fill)
        // the bean bag before the TV
        fill.shader = RadialGradient(W * BEANBAG_X - H * 0.03f, g - H * 0.08f, H * 0.14f, 0xFFFFB86B.toInt(), 0xFFE07A3A.toInt(), Shader.TileMode.CLAMP)
        rect.set(W * BEANBAG_X - H * 0.13f, g - H * 0.12f, W * BEANBAG_X + H * 0.13f, g + H * 0.03f); c.drawOval(rect, fill); fill.shader = null
        // her bed: a headboard, the mattress, a pillow, a folded blanket at its foot
        fill.color = 0xFF9A6A40.toInt(); rect.set(W * (BED_R - 0.02f), H * 0.48f, W * BED_R, g); c.drawRoundRect(rect, W * 0.01f, W * 0.01f, fill)
        rect.set(W * BED_L, H * (BED_TOP + 0.04f), W * (BED_R - 0.01f), g); c.drawRoundRect(rect, W * 0.01f, W * 0.01f, fill)
        fill.color = 0xFFFFFFFF.toInt(); rect.set(W * BED_L, H * BED_TOP, W * (BED_R - 0.02f), H * (BED_TOP + 0.07f)); c.drawRoundRect(rect, H * 0.03f, H * 0.03f, fill)
        fill.color = 0xFFE9E4FF.toInt(); rect.set(W * (BED_R - 0.11f), H * (BED_TOP - 0.06f), W * (BED_R - 0.025f), H * (BED_TOP + 0.02f)); c.drawRoundRect(rect, H * 0.035f, H * 0.035f, fill)
        fill.color = 0xFF7C8CE8.toInt(); rect.set(W * BED_L, H * (BED_TOP - 0.005f), W * (BED_L + 0.07f), H * (BED_TOP + 0.07f)); c.drawRoundRect(rect, H * 0.02f, H * 0.02f, fill)
        // the lamp by the closet
        fill.color = 0xFF6A4A32.toInt(); rect.set(W * 0.34f, H * 0.46f, W * 0.35f, g); c.drawRect(rect, fill)
        fill.color = 0xFFFFE6B0.toInt(); path.reset(); path.moveTo(W * 0.32f, H * 0.47f); path.lineTo(W * 0.37f, H * 0.47f); path.lineTo(W * 0.36f, H * 0.39f); path.lineTo(W * 0.33f, H * 0.39f); path.close(); c.drawPath(path, fill)
        // the shelf above the bed with her trophies: a cup, a fish, books
        fill.color = 0xFF9A6A40.toInt(); rect.set(W * 0.77f, H * SHELF_Y, W * 0.96f, H * (SHELF_Y + 0.02f)); c.drawRect(rect, fill)
        fill.color = 0xFFFFD24C.toInt(); rect.set(W * 0.79f, H * (SHELF_Y - 0.08f), W * 0.82f, H * (SHELF_Y - 0.03f)); c.drawRoundRect(rect, H * 0.01f, H * 0.01f, fill)
        rect.set(W * 0.8f, H * (SHELF_Y - 0.03f), W * 0.81f, H * SHELF_Y); c.drawRect(rect, fill)
        fill.color = 0xFFFF9A3C.toInt(); rect.set(W * 0.85f, H * (SHELF_Y - 0.045f), W * 0.88f, H * (SHELF_Y - 0.01f)); c.drawOval(rect, fill)
        for ((k, col) in listOf(0xFF5C8AE6.toInt(), 0xFFE65C7A.toInt(), 0xFF5CC88A.toInt()).withIndex()) { fill.color = col; rect.set(W * (0.9f + k * 0.017f), H * (SHELF_Y - 0.07f), W * (0.913f + k * 0.017f), H * SHELF_Y); c.drawRect(rect, fill) }
    }

    private fun drawWindowSky(c: Canvas, W: Float, H: Float, sky: Scene.Sky, t: Float) {
        val (top, bottom) = when (sky) {
            Scene.Sky.MORNING -> 0xFF6F8FD0.toInt() to 0xFFF0B9A0.toInt()
            Scene.Sky.DAY -> 0xFF4A90D8.toInt() to 0xFFA8D8F2.toInt()
            Scene.Sky.EVENING -> 0xFF4A3A8A.toInt() to 0xFFF09A70.toInt()
            Scene.Sky.NIGHT -> 0xFF1E2254.toInt() to 0xFF323A7A.toInt()
        }
        fill.shader = LinearGradient(0f, H * WIN_T, 0f, H * WIN_B, top, bottom, Shader.TileMode.CLAMP)
        rect.set(W * WIN_L, H * WIN_T, W * WIN_R, H * WIN_B); c.drawRect(rect, fill); fill.shader = null
        if (sky == Scene.Sky.NIGHT) { fill.color = 0xFFFFF2C8.toInt(); c.drawCircle(W * (WIN_L + 0.05f), H * (WIN_T + 0.08f), H * 0.03f, fill)
            fill.color = top; c.drawCircle(W * (WIN_L + 0.057f), H * (WIN_T + 0.07f), H * 0.026f, fill)
            fill.color = 0xFFFFFFFF.toInt(); for (k in 0..5) { fill.alpha = (150 * (0.5f + 0.5f * abs(sin(t + k)))).toInt(); c.drawCircle(W * (WIN_L + 0.03f + k * 0.025f), H * (WIN_T + 0.2f + (k % 3) * 0.04f), H * 0.004f, fill) }; fill.alpha = 255 }
        else { fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 170; val cx = W * WIN_L + ((t * 0.01f) % 1f) * W * (WIN_R - WIN_L); c.drawCircle(cx, H * (WIN_T + 0.12f), H * 0.03f, fill); c.drawCircle(cx + H * 0.035f, H * (WIN_T + 0.13f), H * 0.025f, fill); fill.alpha = 255 }
        // window frame: clean dark in Modern, cream & curtains in Kids
        if (modernTheme) {
            stroke.color = 0xFF1F2A38.toInt(); stroke.strokeWidth = H * 0.006f
            c.drawLine(W * (WIN_L + WIN_R) / 2, H * WIN_T, W * (WIN_L + WIN_R) / 2, H * WIN_B, stroke)
            return
        }
        // the cross bars and curtains
        stroke.color = 0xFFFFF4EA.toInt(); stroke.strokeWidth = H * 0.01f
        c.drawLine(W * (WIN_L + WIN_R) / 2, H * WIN_T, W * (WIN_L + WIN_R) / 2, H * WIN_B, stroke); c.drawLine(W * WIN_L, H * (WIN_T + WIN_B) / 2, W * WIN_R, H * (WIN_T + WIN_B) / 2, stroke)
        fill.color = 0xFFE88FA0.toInt()
        path.reset(); path.moveTo(W * WIN_L - H * 0.02f, H * WIN_T - H * 0.03f); path.lineTo(W * (WIN_L + 0.03f), H * WIN_T - H * 0.03f); path.quadTo(W * (WIN_L + 0.01f), H * 0.3f, W * (WIN_L + 0.02f), H * (WIN_B + 0.02f)); path.lineTo(W * WIN_L - H * 0.02f, H * (WIN_B + 0.02f)); path.close(); c.drawPath(path, fill)
        path.reset(); path.moveTo(W * WIN_R + H * 0.02f, H * WIN_T - H * 0.03f); path.lineTo(W * (WIN_R - 0.03f), H * WIN_T - H * 0.03f); path.quadTo(W * (WIN_R - 0.01f), H * 0.3f, W * (WIN_R - 0.02f), H * (WIN_B + 0.02f)); path.lineTo(W * WIN_R + H * 0.02f, H * (WIN_B + 0.02f)); path.close(); c.drawPath(path, fill)
        stroke.color = 0xFF9A6A40.toInt(); stroke.strokeWidth = H * 0.008f; c.drawLine(W * WIN_L - H * 0.04f, H * WIN_T - H * 0.035f, W * WIN_R + H * 0.04f, H * WIN_T - H * 0.035f, stroke)
    }

    private fun drawCloset(c: Canvas, W: Float, H: Float) {
        val g = H * 0.86f; val mid = W * (CLOSET_L + CLOSET_R) / 2; val half = W * (CLOSET_R - CLOSET_L) / 2
        if (closetOpen > 0.02f) {                                      // inside: a rail, clothes in colours
            stroke.color = 0xFFB0B0B8.toInt(); stroke.strokeWidth = H * 0.006f; c.drawLine(W * (CLOSET_L + 0.015f), H * (CLOSET_TOP + 0.06f), W * (CLOSET_R - 0.015f), H * (CLOSET_TOP + 0.06f), stroke)
            val cols = intArrayOf(0xFF2A2A30.toInt(), 0xFFD8353A.toInt(), 0xFF2E5FD8.toInt(), 0xFF6BCF8A.toInt(), 0xFFF2C14E.toInt())
            for ((k, col) in cols.withIndex()) { fill.color = col; val x = W * (CLOSET_L + 0.03f + k * 0.032f)
                path.reset(); path.moveTo(x - W * 0.012f, H * (CLOSET_TOP + 0.07f)); path.lineTo(x + W * 0.012f, H * (CLOSET_TOP + 0.07f)); path.lineTo(x + W * 0.016f, H * (CLOSET_TOP + 0.3f)); path.lineTo(x - W * 0.016f, H * (CLOSET_TOP + 0.3f)); path.close(); c.drawPath(path, fill) }
        }
        // the two doors, swinging open (narrowing towards their hinges)
        val open = closetOpen
        fill.color = if (modernTheme) 0xFF242D3B.toInt() else 0xFFB07A4A.toInt()
        rect.set(W * CLOSET_L, H * CLOSET_TOP, W * CLOSET_L + half * (1 - open * 0.85f), g); c.drawRect(rect, fill)
        rect.set(W * CLOSET_R - half * (1 - open * 0.85f), H * CLOSET_TOP, W * CLOSET_R, g); c.drawRect(rect, fill)
        if (open < 0.5f) { stroke.color = if (modernTheme) 0xFF10151C.toInt() else 0xFF6A4A32.toInt(); stroke.strokeWidth = H * 0.004f; c.drawLine(mid, H * CLOSET_TOP, mid, g, stroke)
            fill.color = if (modernTheme) 0xFF6A8096.toInt() else 0xFFFFD27A.toInt(); c.drawCircle(mid - W * 0.01f, H * 0.55f, H * 0.007f, fill); c.drawCircle(mid + W * 0.01f, H * 0.55f, H * 0.007f, fill) }
    }

    private fun drawTv(c: Canvas, W: Float, H: Float, t: Float) {
        val l = W * TV_L + H * 0.012f; val r = W * TV_R - H * 0.012f; val tp = H * TV_T + H * 0.012f; val b = H * TV_B - H * 0.012f
        if (tvOn < 0.02f) { fill.color = 0xFF33343F.toInt(); rect.set(l, tp, r, b); c.drawRect(rect, fill); return }
        c.save(); c.clipRect(l, tp, r, b)
        val scene = ((t / 6f).toInt() + tvChannel) % 3
        val (sk, gr) = when (scene) { 0 -> 0xFF8FD8FF.toInt() to 0xFF6BCF6B.toInt(); 1 -> 0xFFFFC28F.toInt() to 0xFFCF9A6B.toInt(); else -> 0xFF1E2254.toInt() to 0xFF4A3A8A.toInt() }
        fill.color = sk; c.drawRect(l, tp, r, b, fill)
        fill.color = gr; path.reset(); path.moveTo(l, b); path.quadTo((l + r) / 2, b - (b - tp) * 0.5f, r, b - (b - tp) * 0.2f); path.lineTo(r, b); path.close(); c.drawPath(path, fill)
        val bx = l + ((t * 0.25f) % 1f) * (r - l); val by = b - (b - tp) * (0.35f + 0.35f * abs(sin(t * 4f)))
        fill.color = 0xFFFF5C93.toInt(); c.drawCircle(bx, by, (b - tp) * 0.1f, fill)
        fill.color = 0xFFFFFFFF.toInt(); c.drawCircle(bx + (b - tp) * 0.03f, by - (b - tp) * 0.04f, (b - tp) * 0.025f, fill)
        c.restore()
        fill.color = 0x22FFFFFF; c.drawRect(l, tp, r, tp + (b - tp) * 0.1f, fill)
    }

    private fun drawWallClock(c: Canvas, W: Float, H: Float) {
        val cal = Calendar.getInstance(); val cx = W * 0.66f; val cy = H * 0.2f; val r = H * 0.07f
        fill.color = if (modernTheme) 0xFF141B24.toInt() else 0xFFFFF4EA.toInt(); c.drawCircle(cx, cy, r, fill)
        stroke.color = if (modernTheme) 0xFF3A4B5E.toInt() else 0xFF9A6A40.toInt(); stroke.strokeWidth = H * 0.009f; c.drawCircle(cx, cy, r, stroke)
        val m = cal.get(Calendar.MINUTE); val h = cal.get(Calendar.HOUR) + m / 60f
        stroke.color = if (modernTheme) 0xFFD8E6F2.toInt() else 0xFF3A2A20.toInt(); stroke.strokeWidth = H * 0.007f
        val ha = (h / 12f) * 2 * PI.toFloat() - PI.toFloat() / 2; c.drawLine(cx, cy, cx + cos(ha) * r * 0.5f, cy + sin(ha) * r * 0.5f, stroke)
        stroke.strokeWidth = H * 0.005f
        val ma = (m / 60f) * 2 * PI.toFloat() - PI.toFloat() / 2; c.drawLine(cx, cy, cx + cos(ma) * r * 0.75f, cy + sin(ma) * r * 0.75f, stroke)
        fill.color = if (modernTheme) 0xFF5AF0FF.toInt() else 0xFF3A2A20.toInt(); c.drawCircle(cx, cy, H * 0.007f, fill)
    }
}
