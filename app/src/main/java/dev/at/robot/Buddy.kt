package dev.at.robot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/* How her body is held at one moment. Angles in degrees. Arms: 0 hanging down, 90 straight out to her side,
 * 180 straight up; below 0, across her front (a hug, namaste, a paw to her face). Bend: the elbow (+ towards her). */
class Pose {
    var lean = 0f                     // the whole body tilted (+ to the right)
    var squashX = 1f; var squashY = 1f
    var jump = 0f                     // off the ground, in body radii
    var armL = 8f; var armR = 8f
    var bendL = 15f; var bendR = 15f
    var handL = Hand.MITTEN; var handR = Hand.MITTEN
    var footL = 0f; var footR = 0f   // a foot lifted (kick, step), in body radii
    var sit = 0f                      // 0 standing .. 1 sitting (legs out in front, soles showing)
    var lying = 0f                    // 0 standing .. 1 lying back (asleep)
    var lyingDir = -1f                // lying back: -1 her head to the left, 1 to the right
    var lyingAngle = 65f              // how far she lies back (88: on her side in bed)
    var turn = 0f                     // her face turned (-1 left .. 1 right)
    var lookX = 0f; var lookY = 0f   // where her eyes look, -1..1
    var earDroop = 0f                 // ears down (+: sad, sleepy, muted), up (-) when surprised or listening
    var earTwitch = 0f                // a quick twitch (decays)
    var shadow = 1f
    fun reset() { lean = 0f; squashX = 1f; squashY = 1f; jump = 0f; armL = 8f; armR = 8f; bendL = 15f; bendR = 15f
        handL = Hand.MITTEN; handR = Hand.MITTEN; footL = 0f; footR = 0f; sit = 0f; lying = 0f; turn = 0f; lookX = 0f; lookY = 0f
        earDroop = 0f; earTwitch = 0f; shadow = 1f }
}

/* AT as a character: a round, fluffy cream ball with round ears, a cyan orb on an antenna and
 * another on her belly, big glossy black eyes, pink cheeks, soft bending arms with paws, little feet with toe beans.
 * The fur body and belly patch are drawn once into a bitmap (moved and squashed every frame); everything that moves
 * (ears, face, arms, legs, antenna, orbs) is drawn live, each in its own true shape: nothing is painted over. */
class Buddy {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path(); private val path2 = Path(); private val eyePath = Path(); private val cut = Path()
    private val rect = RectF()
    private val attachM = android.graphics.Matrix(); private val attachPt = FloatArray(2)
    private var body: Bitmap? = null
    private var bodyR = 0f
    private var bodyModern: Boolean? = null
    var modern = true
    private var antennaV = 0f; private var antennaA = 0f      // the antenna's spring
    private var earV = 0f; private var earA = 0f               // the ears' spring (they wobble after a jump)
    private var lastX = 0f; private var lastJump = 0f

    // where the face was drawn last, for effects (hearts, tears...) and taps: in screen pixels
    var eyeCX = 0f; var eyeCY = 0f; var eyeW = 0f; var eyeH = 0f; var eyeSep = 0f
    var headTop = 0f; var centerX = 0f; var centerY = 0f; var radius = 0f
    var antennaX = 0f; var antennaY = 0f
    var pawLX = 0f; var pawLY = 0f; var pawLDir = 0f
    var pawRX = 0f; var pawRY = 0f; var pawRDir = 0f
    var footLX = 0f; var footLY = 0f; var footRX = 0f; var footRY = 0f
    fun boing(strength: Float = 1f) { antennaV += 22f * strength }          // a flick on the antenna

    companion object {
        const val FUR_LIGHT = 0xFFFBEBD0.toInt(); const val FUR = 0xFFEBD2A8.toInt(); const val FUR_DARK = 0xFFC9A673.toInt()
        const val RIM = 0xFFB8935F.toInt(); const val BELLY = 0xFFF8EBD3.toInt(); const val EAR_IN = 0xFFF2A79A.toInt()
        const val EYE = 0xFF1A1414.toInt(); const val MOUTH = 0xFF3A2222.toInt(); const val MOUTH_IN = 0xFF8A2E36.toInt()
        const val TONGUE = 0xFFF0788A.toInt(); const val BLUSH = 0xFFF49A9A.toInt(); const val PAD = 0xFFF4A7A7.toInt()
        const val BROW = 0xFFB08A5A.toInt()
    }

    /* the fur body and belly (Kids mode), cached at biggest size */
    private fun bodyBitmap(r: Float): Bitmap {
        body?.let { if (r <= bodyR * 1.05f && bodyModern == false) return it }
        body?.recycle()
        val pad = r * 0.15f
        val size = (r * 2 + pad * 2).toInt()
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val cx = size / 2f; val cy = size / 2f
        furPath(path, cx, cy, r, 34)
        fill.shader = RadialGradient(cx - r * 0.35f, cy - r * 0.45f, r * 1.55f, intArrayOf(FUR_LIGHT, FUR, FUR_DARK), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(path, fill); fill.shader = null
        stroke.color = RIM; stroke.strokeWidth = r * 0.022f; c.drawPath(path, stroke)
        // the belly patch, a little lighter, soft-edged
        fill.shader = RadialGradient(cx, cy + r * 0.57f, r * 0.45f, intArrayOf(BELLY, BELLY, 0x00F8EBD3), floatArrayOf(0f, 0.8f, 1f), Shader.TileMode.CLAMP)
        rect.set(cx - r * 0.42f, cy + r * 0.26f, cx + r * 0.42f, cy + r * 0.88f); c.drawOval(rect, fill); fill.shader = null
        // the gloss: a soft white oval at the top left
        fill.shader = RadialGradient(cx - r * 0.42f, cy - r * 0.55f, r * 0.45f, 0x66FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        rect.set(cx - r * 0.85f, cy - r * 0.8f, cx + r * 0.05f, cy - r * 0.32f); c.drawOval(rect, fill); fill.shader = null
        body = b; bodyR = r; bodyModern = false
        return b
    }

    private fun drawModern(c: Canvas, x: Float, ground: Float, r: Float, p: Pose, look: Look, blink: Float, talk: Float, glow: Float, t: Float, dt: Float) {
        val push = (x - lastX) / max(r, 1f) * 45f + (p.jump - lastJump) * 30f
        lastX = x; lastJump = p.jump
        antennaV += (-antennaA * 60f - antennaV * 6f + push * 14f) * dt
        antennaA = (antennaA + antennaV * dt).coerceIn(-0.45f, 0.45f)
        earV += (-earA * 90f - earV * 9f + push * 4f) * dt
        earA = (earA + earV * dt).coerceIn(-0.25f, 0.25f)

        val hover = sin(t * 2.0f) * r * 0.024f + p.jump * r
        val torsoBot = ground - r * 0.045f - hover
        val torsoH = r * 0.88f
        val torsoTop = torsoBot - torsoH
        val torsoW = r * 0.65f

        val headRX = r * 0.88f
        val headRY = r * 0.72f
        val headCY = torsoTop - r * 0.50f
        val headCX = x + p.turn * r * 0.09f
        centerX = x; centerY = (headCY + torsoBot) * 0.5f; radius = r * 1.12f
        footLX = x; footLY = torsoBot; footRX = x; footRY = torsoBot

        // Two-stage studio floor contact shadow (wide feathered penumbra + tight dark umbra directly under keel)
        val sw = r * (0.78f - 0.18f * min(p.jump, 1f)) * p.shadow
        fill.shader = RadialGradient(x, ground, max(sw * 2.1f, 6f), intArrayOf(0x8A020305.toInt(), 0x3A04060A, 0x00000000), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        rect.set(x - sw * 2.1f, ground - r * 0.16f, x + sw * 2.1f, ground + r * 0.16f)
        c.drawOval(rect, fill)
        fill.shader = RadialGradient(x, ground, max(sw * 0.78f, 4f), intArrayOf(0xEA010203.toInt(), 0x8C020305.toInt(), 0x00000000), floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
        rect.set(x - sw * 0.82f, ground - r * 0.075f, x + sw * 0.82f, ground + r * 0.075f)
        c.drawOval(rect, fill); fill.shader = null

        c.save()
        c.rotate(p.lean * 0.6f, x, ground)
        c.scale(p.squashX, p.squashY, x, torsoBot)

        // Tapered egg/U-pod torso in rich matte neutral charcoal-graphite (NO feet/legs)
        path.reset()
        path.moveTo(x, torsoBot)
        path.cubicTo(x + torsoW * 0.66f, torsoBot - torsoH * 0.01f, x + torsoW * 0.99f, torsoTop + torsoH * 0.44f, x + torsoW * 0.94f, torsoTop + torsoH * 0.16f)
        path.cubicTo(x + torsoW * 0.84f, torsoTop + torsoH * 0.01f, x + torsoW * 0.36f, torsoTop - r * 0.02f, x, torsoTop - r * 0.02f)
        path.cubicTo(x - torsoW * 0.36f, torsoTop - r * 0.02f, x - torsoW * 0.84f, torsoTop + torsoH * 0.01f, x - torsoW * 0.94f, torsoTop + torsoH * 0.16f)
        path.cubicTo(x - torsoW * 0.99f, torsoTop + torsoH * 0.44f, x - torsoW * 0.66f, torsoBot - torsoH * 0.01f, x, torsoBot)
        path.close()
        fill.shader = RadialGradient(x - torsoW * 0.22f, torsoTop + torsoH * 0.30f, r * 1.22f,
            intArrayOf(0xFF39424B.toInt(), 0xFF1E242B.toInt(), 0xFF0C1015.toInt()), floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(path, fill); fill.shader = null

        // Sculpted matte pearl-silver C-curve flank armor panels (leaving dark collar & dark keel visible) + deep chin AO
        c.save(); c.clipPath(path)
        for (s in intArrayOf(-1, 1)) {
            path2.reset()
            val yTop = torsoTop + torsoH * 0.23f
            val yBot = torsoBot - torsoH * 0.13f
            path2.moveTo(x + s * torsoW * 1.06f, yTop)
            path2.cubicTo(
                x + s * torsoW * 0.44f, torsoTop + torsoH * 0.36f,
                x + s * torsoW * 0.40f, torsoTop + torsoH * 0.64f,
                x + s * torsoW * 0.64f, yBot
            )
            path2.lineTo(x + s * torsoW * 1.06f, yBot + torsoH * 0.04f)
            path2.close()
            fill.shader = LinearGradient(x + s * torsoW * 0.95f, yTop + torsoH * 0.08f, x + s * torsoW * 0.48f, torsoBot - torsoH * 0.06f,
                intArrayOf(0xFFE0E5EA.toInt(), 0xFF9EA8B3.toInt(), 0xFF535D67.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path2, fill); fill.shader = null
            stroke.color = 0x4805070A; stroke.strokeWidth = r * 0.018f
            c.drawPath(path2, stroke)
        }
        // Subtle cool desk bounce highlight kissing bottom curve & dark collar occlusion under the head
        fill.shader = RadialGradient(x, torsoBot - r * 0.02f, torsoW * 0.72f, intArrayOf(0x1855C8E0, 0x00000000), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
        rect.set(x - torsoW * 0.8f, torsoBot - torsoH * 0.32f, x + torsoW * 0.8f, torsoBot + r * 0.04f); c.drawOval(rect, fill)
        fill.shader = RadialGradient(x, torsoTop - r * 0.03f, torsoW * 0.92f, intArrayOf(0xEA030407.toInt(), 0x8204060A.toInt(), 0x00000000), floatArrayOf(0f, 0.54f, 1f), Shader.TileMode.CLAMP)
        rect.set(x - torsoW, torsoTop - r * 0.16f, x + torsoW, torsoTop + r * 0.25f); c.drawOval(rect, fill); fill.shader = null
        c.restore()

        // Subtle torso silhouette rim light on shoulders
        stroke.color = 0x1CCADAE8; stroke.strokeWidth = r * 0.014f; c.drawPath(path, stroke)

        // Sleek tapered shoulder sleeves tucked closer along flanks with 3D-shaded pearl hand tips
        for (s in intArrayOf(-1, 1)) {
            val rawAng = if (s < 0) p.armL else p.armR
            val angOut = if (abs(rawAng - 8f) < 12f) 14.5f + sin(t * 2.0f + s) * 1.2f else (rawAng * 0.55f + 13f)
            val sx = x + s * (torsoW * 0.85f)
            val sy = torsoTop + r * 0.15f
            val armLen = r * 0.52f
            val armW = r * 0.132f
            c.save()
            c.translate(sx, sy)
            c.rotate(s * -angOut)
            path2.reset()
            rect.set(-armW, -r * 0.05f, armW, armLen)
            path2.addRoundRect(rect, armW, armW, Path.Direction.CW)
            fill.shader = LinearGradient(-armW, 0f, armW, armLen * 0.72f, 0xFF424B54.toInt(), 0xFF171D24.toInt(), Shader.TileMode.CLAMP)
            c.drawPath(path2, fill); fill.shader = null
            // 3D-shaded rounded pearl fingertip cap
            c.save(); c.clipPath(path2)
            fill.shader = RadialGradient(-armW * 0.22f, armLen * 0.72f, armW * 1.5f,
                intArrayOf(0xFFE3E8ED.toInt(), 0xFF99A4AF.toInt(), 0xFF56606B.toInt()), floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP)
            rect.set(-armW * 1.15f, armLen * 0.60f, armW * 1.15f, armLen + armW); c.drawOval(rect, fill); fill.shader = null
            stroke.color = 0x5206080B; stroke.strokeWidth = r * 0.016f; c.drawArc(rect, 185f, 170f, false, stroke)
            c.restore()
            stroke.color = 0x2AB8CCD9; stroke.strokeWidth = r * 0.012f; c.drawPath(path2, stroke)
            @Suppress("DEPRECATION") c.getMatrix(attachM)
            attachPt[0] = 0f; attachPt[1] = armLen * 0.85f; attachM.mapPoints(attachPt)
            if (s < 0) { pawLX = attachPt[0]; pawLY = attachPt[1]; pawLDir = 90f - angOut }
            else { pawRX = attachPt[0]; pawRY = attachPt[1]; pawRDir = 90f + angOut }
            c.restore()
        }

        // Antenna behind/above head crown
        val antBaseY = headCY - headRY + r * 0.02f
        val aa = antennaA + p.lean * 0.004f
        val antTipX = headCX + sin(aa) * r * 0.21f
        val antTipY = antBaseY - cos(aa) * r * 0.21f
        stroke.color = 0xFF6B7988.toInt(); stroke.strokeWidth = r * 0.040f
        c.drawLine(headCX, antBaseY + r * 0.03f, antTipX, antTipY, stroke)
        // Luminous ice-cyan orb matching reference robot
        val antOrbY = antTipY - r * 0.075f
        val orbR = r * 0.112f
        val og = (0.48f + 0.52f * glow).coerceIn(0f, 1f)
        fill.shader = RadialGradient(antTipX, antOrbY, orbR * 3.1f, (0x0052EEFF or ((160 * og).toInt() shl 24)), 0x0052EEFF, Shader.TileMode.CLAMP)
        c.drawCircle(antTipX, antOrbY, orbR * 3.1f, fill)
        fill.shader = RadialGradient(antTipX - orbR * 0.26f, antOrbY - orbR * 0.26f, orbR * 1.25f, 0xFFE8FFFF.toInt(), 0xFF3ADDF9.toInt(), Shader.TileMode.CLAMP)
        c.drawCircle(antTipX, antOrbY, orbR, fill); fill.shader = null
        antennaX = antTipX; antennaY = antOrbY
        headTop = antOrbY - orbR * 1.6f

        // Hugged side headphone ear-pods with matte pearl bevel + soft outer cyan rim diffusion
        for (s in intArrayOf(-1, 1)) {
            val ex = headCX + s * headRX * 0.92f
            val ey = headCY + r * 0.02f
            val ew = r * 0.125f; val eh = r * 0.29f
            c.save(); c.rotate(s * p.earDroop * 6f, headCX + s * headRX * 0.78f, ey)
            val ledX = ex + s * ew * 0.85f
            fill.shader = RadialGradient(ledX, ey, r * 0.24f, (0x004CEEFF or ((115 * og).toInt() shl 24)), 0x004CEEFF, Shader.TileMode.CLAMP)
            c.drawCircle(ledX, ey, r * 0.24f, fill)
            // Soft matte pearl inner trim ring peeking out against helmet
            fill.shader = LinearGradient(ex - ew, ey - eh, ex + ew, ey + eh, 0xFFD9E0E7.toInt(), 0xFF7B8793.toInt(), Shader.TileMode.CLAMP)
            rect.set(ex - ew * 0.82f, ey - eh * 0.92f, ex + ew * 0.82f, ey + eh * 0.92f)
            c.drawRoundRect(rect, ew * 0.82f, ew * 0.82f, fill)
            // Neutral obsidian-graphite outer pod cup
            fill.shader = LinearGradient(ex - ew, ey - eh, ex + ew, ey + eh, 0xFF363F49.toInt(), 0xFF11171D.toInt(), Shader.TileMode.CLAMP)
            rect.set(ex + s * r * 0.024f - ew * 0.74f, ey - eh * 0.84f, ex + s * r * 0.024f + ew * 0.74f, ey + eh * 0.84f)
            c.drawRoundRect(rect, ew * 0.74f, ew * 0.74f, fill); fill.shader = null
            // Delicate cyan rim accent curve along outer pod bezel
            stroke.color = 0xFF6CF4FF.toInt(); stroke.alpha = (145 + 95 * og).toInt().coerceIn(0, 255); stroke.strokeWidth = r * 0.017f
            c.drawArc(rect, if (s > 0) -48f else 132f, 96f, false, stroke); stroke.alpha = 255
            c.restore()
        }

        // Smooth neutral charcoal-graphite helmet head + recessed pearl crown dome
        path.reset()
        rect.set(headCX - headRX, headCY - headRY, headCX + headRX, headCY + headRY)
        path.addRoundRect(rect, r * 0.65f, r * 0.61f, Path.Direction.CW)
        fill.shader = RadialGradient(headCX - headRX * 0.22f, headCY - headRY * 0.42f, r * 1.55f,
            intArrayOf(0xFF434C56.toInt(), 0xFF20262D.toInt(), 0xFF0C1015.toInt()), floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(path, fill); fill.shader = null
        c.save(); c.clipPath(path)
        // Pearl ceramic crown pad beneath antenna + subtle cyan bounce glow
        fill.shader = LinearGradient(headCX, headCY - headRY, headCX, headCY - headRY + r * 0.24f, 0xFFE5EAEF.toInt(), 0xFF8C97A3.toInt(), Shader.TileMode.CLAMP)
        rect.set(headCX - r * 0.40f, headCY - headRY - r * 0.13f, headCX + r * 0.40f, headCY - headRY + r * 0.18f)
        c.drawOval(rect, fill)
        fill.shader = RadialGradient(headCX, headCY - headRY + r * 0.02f, r * 0.30f, (0x0054EAFF or ((55 * og).toInt() shl 24)), 0x0054EAFF, Shader.TileMode.CLAMP)
        c.drawOval(rect, fill); fill.shader = null
        // Antenna socket collar
        fill.color = 0xFF2E3741.toInt()
        rect.set(headCX - r * 0.11f, headCY - headRY - r * 0.025f, headCX + r * 0.11f, headCY - headRY + r * 0.045f)
        c.drawOval(rect, fill)
        // Seamless deep obsidian OLED visor set into front face (subtle dark bevel, no stark blue stroke)
        val vx = r * 0.65f; val vy = r * 0.47f; val vcy = headCY + r * 0.055f
        rect.set(headCX - vx, vcy - vy, headCX + vx, vcy + vy)
        fill.shader = LinearGradient(headCX, rect.top, headCX, rect.bottom, 0xFF080D13.toInt(), 0xFF020406.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, r * 0.35f, r * 0.35f, fill); fill.shader = null
        stroke.color = 0xFF192028.toInt(); stroke.strokeWidth = r * 0.014f
        c.drawRoundRect(rect, r * 0.35f, r * 0.35f, stroke)
        // Subtle glossy top glass reflection arc
        fill.shader = LinearGradient(headCX, rect.top, headCX, rect.top + vy * 0.52f, 0x22FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        rect.set(headCX - vx * 0.78f, rect.top + r * 0.025f, headCX + vx * 0.78f, rect.top + vy * 0.58f)
        c.drawOval(rect, fill); fill.shader = null
        c.restore()
        stroke.color = 0x1CCADAE8; stroke.strokeWidth = r * 0.012f; c.drawPath(path, stroke)

        // Glowing ice-cyan pill eyes & optional sleek audio wave inside the OLED visor
        val lx = (p.lookX + look.lookX * 5f).coerceIn(-1f, 1f)
        val ly = (p.lookY + look.lookY * 5f).coerceIn(-1f, 1f)
        val ex0 = headCX + lx * r * 0.08f
        val ey = vcy + ly * r * 0.06f
        val sep = r * 0.245f
        val ew = r * 0.126f * look.w
        val eh = r * 0.178f * look.h
        eyeCX = ex0; eyeCY = ey; eyeW = ew; eyeH = eh; eyeSep = sep

        for (s in intArrayOf(-1, 1)) {
            val left = s < 0
            val shape = if (left) look.shape else look.rightShape()
            val sz = if (left) look.sizeL else look.sizeR
            val lid = if (left) look.lidL else look.lidR
            eye(c, shape, ex0 + s * sep, ey, ew * sz, eh * sz, if (shape == EyeShape.NORMAL) blink else 1f, lid, look.lidBottom, look.tilt, s, r, lx, ly)
        }
        if (talk >= 0f) {
            val waveW = r * 0.26f
            val my = vcy + vy * 0.56f
            val bars = 5
            val step = waveW * 2f / (bars - 1)
            stroke.color = 0xFF66F4FF.toInt(); stroke.strokeWidth = r * 0.032f
            for (b in 0 until bars) {
                val bx = ex0 - waveW + b * step
                val amp = r * (0.018f + (0.065f * talk * (0.55f + 0.45f * abs(sin(t * 14f + b * 1.1f)))))
                c.drawLine(bx, my - amp, bx, my + amp, stroke)
            }
        }
        c.restore()
    }

    private fun furPath(p: Path, cx: Float, cy: Float, r: Float, bumps: Int) {
        p.reset()
        val steps = bumps * 6
        for (i in 0..steps) {
            val a = (i.toFloat() / steps) * 2 * PI.toFloat()
            val bump = abs(sin(a * bumps / 2f))
            val rr = r * (0.965f + 0.035f * bump) * (if (sin(a) > 0) 1.02f else 1f)
            val x = cx + cos(a) * rr; val y = cy + sin(a) * rr * 1.04f
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }

    /* Draws her standing on the ground at x (or sitting, or lying there), radius r. look: her face now; blink 1 open
     * .. 0 shut; talk: the mouth open 0..1 while she speaks (-1: not speaking); glow: her orbs' light 0..1; t seconds;
     * dt for the springs. */
    fun draw(c: Canvas, x: Float, ground: Float, r: Float, p: Pose, look: Look, blink: Float, talk: Float, glow: Float, t: Float, dt: Float) {
        if (modern) {
            drawModern(c, x, ground, r, p, look, blink, talk, glow, t, dt)
            return
        }
        val push = (x - lastX) / max(r, 1f) * 60f + (p.jump - lastJump) * 40f
        lastX = x; lastJump = p.jump
        antennaV += (-antennaA * 60f - antennaV * 6f + push * 20f) * dt
        antennaA = (antennaA + antennaV * dt).coerceIn(-0.7f, 0.7f)
        earV += (-earA * 90f - earV * 9f + (p.jump - lastJump) * 30f + push * 5f) * dt
        earA = (earA + earV * dt).coerceIn(-0.4f, 0.4f)

        val sitDrop = p.sit * r * 0.22f                                  // sitting: lower, the legs out in front
        val cy = ground - r * 1.06f - p.jump * r + sitDrop
        // the shadow (soft radial contact shadow in Modern mode, crisp oval in Kids mode)
        val sw = r * (0.95f - 0.3f * min(p.jump, 1f)) * p.shadow * (1 + p.lying * 0.5f + p.sit * 0.2f)
        if (modern) {
            fill.shader = RadialGradient(x, ground, max(sw, 4f), intArrayOf(0xAA000000.toInt(), 0x44000000, 0x00000000), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
            rect.set(x - sw * 1.15f, ground - r * 0.14f, x + sw * 1.15f, ground + r * 0.12f); c.drawOval(rect, fill); fill.shader = null
        } else {
            fill.color = 0x55000000
            rect.set(x - sw, ground - r * 0.1f, x + sw, ground + r * 0.08f); c.drawOval(rect, fill)
        }

        c.save()
        if (p.lying > 0.001f) { c.translate(0f, r * 0.12f * p.lying); c.rotate(p.lyingAngle * p.lying * p.lyingDir, x, cy) }
        // leaning far (toppling over): she rolls on her side's edge, not her feet
        val roll = (abs(p.lean) / 90f).coerceIn(0f, 1f)
        c.rotate(p.lean, x + (if (p.lean > 0) 1 else -1) * r * 0.9f * roll, ground - r * 0.05f * roll)
        c.scale(p.squashX, p.squashY, x, ground)
        centerX = x; centerY = cy; radius = r

        // legs and feet, behind the body (soles with toe beans when lifted or sitting)
        for (s in intArrayOf(-1, 1)) leg(c, x, cy, ground + sitDrop * 0f, r, s, if (s < 0) p.footL else p.footR, p.sit)
        cape(c, x, cy, r, p, t)
        // ears, behind the body: sleek headphone ear pods with cyan ring in Modern mode, bunny/bear ears in Kids mode
        if (costume != 1 && costume != 2) for (s in intArrayOf(-1, 1)) {
            if (modern) {
                val tw = if (s > 0) p.earTwitch else 0f
                val ang = s * (p.earDroop * 14f) + earA * 18f * s + tw * 16f * sin(t * 40f)
                val ex = x + s * r * 0.96f; val ey = cy - r * 0.22f
                c.save(); c.rotate(ang, x + s * r * 0.78f, ey)
                fill.shader = LinearGradient(ex, ey - r * 0.26f, ex, ey + r * 0.26f, 0xFFE2EAF2.toInt(), 0xFF5A6878.toInt(), Shader.TileMode.CLAMP)
                rect.set(ex - r * 0.15f, ey - r * 0.28f, ex + r * 0.15f, ey + r * 0.28f); c.drawRoundRect(rect, r * 0.14f, r * 0.14f, fill); fill.shader = null
                stroke.color = 0xFF5AF0FF.toInt(); stroke.alpha = (130 + 115 * glow).toInt().coerceIn(0, 255); stroke.strokeWidth = r * 0.024f
                c.drawLine(ex + s * r * 0.09f, ey - r * 0.15f, ex + s * r * 0.09f, ey + r * 0.15f, stroke); stroke.alpha = 255
                c.restore()
            } else {
                val tw = if (s > 0) p.earTwitch else 0f
                val ang = s * (12f + p.earDroop * 38f) + earA * 40f * s + tw * 25f * sin(t * 40f)
                val ex = x + s * r * 0.68f; val ey = cy - r * 0.74f
                c.save(); c.rotate(ang, x + s * r * 0.45f, cy - r * 0.55f)
                fill.shader = RadialGradient(ex - r * 0.08f, ey - r * 0.1f, r * 0.34f, FUR_LIGHT, FUR_DARK, Shader.TileMode.CLAMP)
                c.drawCircle(ex, ey, r * 0.3f, fill); fill.shader = null
                stroke.color = RIM; stroke.strokeWidth = r * 0.025f; c.drawCircle(ex, ey, r * 0.3f, stroke)
                fill.color = EAR_IN; fill.alpha = 200; c.drawCircle(ex + s * r * 0.01f, ey + r * 0.02f, r * 0.17f, fill); fill.alpha = 255
                c.restore()
            }
        }
        // the antenna: a stem from the top of her head (a spring) and the orb
        val baseX = x; val baseY = cy - r * 0.98f
        val a = antennaA + p.lean * 0.004f
        val tipX = baseX + sin(a) * r * 0.34f; val tipY = baseY - cos(a) * r * 0.34f
        stroke.color = if (modern) 0xFF8FA2B4.toInt() else 0xFFB89A6E.toInt(); stroke.strokeWidth = r * 0.05f
        path.reset(); path.moveTo(baseX, baseY + r * 0.04f); path.quadTo(baseX + sin(a) * r * 0.05f, (baseY + tipY) / 2, tipX, tipY); c.drawPath(path, stroke)
        orb(c, tipX, tipY - r * 0.12f, r * 0.16f, look.color, glow, t)
        antennaX = tipX; antennaY = tipY - r * 0.12f
        headTop = tipY - r * 0.3f

        // the body
        val b = bodyBitmap(r)
        val half = b.width / 2f * (r / bodyR)
        rect.set(x - half, cy - half, x + half, cy + half)
        c.drawBitmap(b, null, rect, bmpPaint)
        if (!suit(c, x, cy, r, t) && !modern) orb(c, x, cy + r * 0.58f, r * 0.13f, look.color, glow, t + 0.4f)

        // the face, then the arms in front
        if (costume == 2) { eyeCX = x + p.turn * r * 0.18f; eyeCY = cy - r * 0.2f; eyeW = r * 0.16f; eyeH = r * 0.215f; eyeSep = r * 0.33f }
        else face(c, x + p.turn * r * 0.18f, cy - r * 0.2f, r, p, look, blink, talk, t)
        mask(c, x, cy, r, p, blink)
        accessories(c, x, cy, r, t)
        val farLeft = p.turn > 0.35f; val farRight = p.turn < -0.35f
        arm(c, x, cy, r, -1, p.armL, p.bendL, p.handL, t, behind = farLeft)
        arm(c, x, cy, r, 1, p.armR, p.bendR, p.handR, t, behind = farRight)
        drawTaskProp(c, x, cy, r, t)
        umbrellaOver(c, x, cy, r, t)
        c.restore()
    }

    /* a glossy glass orb in her mood colour, glowing with glow 0..1 */
    private fun orb(c: Canvas, ox: Float, oy: Float, rr: Float, color: Int, glow: Float, t: Float) {
        val g = glow.coerceIn(0f, 1f)
        if (g > 0.02f) {
            fill.shader = RadialGradient(ox, oy, rr * (2.2f + g), (color and 0x00FFFFFF) or ((110 * g).toInt() shl 24), color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawCircle(ox, oy, rr * (2.2f + g), fill); fill.shader = null
        }
        fill.color = 0xFFFFFFFF.toInt(); c.drawCircle(ox, oy, rr * 1.12f, fill)
        fill.shader = RadialGradient(ox - rr * 0.35f, oy - rr * 0.35f, rr * 1.2f, mixColor(0xFFFFFFFF.toInt(), color, 0.35f), mixColor(color, 0xFF000000.toInt(), 0.3f), Shader.TileMode.CLAMP)
        c.drawCircle(ox, oy, rr, fill); fill.shader = null
        fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 220; c.drawCircle(ox - rr * 0.35f, oy - rr * 0.38f, rr * 0.28f, fill); fill.alpha = 255
    }

    // ---------------------------------------------------------------- the face

    private fun face(c: Canvas, fx: Float, fy: Float, r: Float, p: Pose, l: Look, blink: Float, talk: Float, t: Float) {
        val lx = (p.lookX + l.lookX * 6f).coerceIn(-1f, 1f); val ly = (p.lookY + l.lookY * 6f).coerceIn(-1f, 1f)
        val ex0 = fx + lx * r * 0.1f; val ey = fy + ly * r * 0.08f
        val sep = r * 0.33f
        val ew = r * 0.16f * l.w; val eh = r * 0.215f * l.h
        eyeCX = ex0; eyeCY = ey; eyeW = ew; eyeH = eh; eyeSep = sep
        // cheeks: warm pink in Kids mode; omitted inside OLED visor in Modern mode
        fill.shader = null
        if (!modern) for (s in intArrayOf(-1, 1)) {
            val bx = ex0 + s * r * 0.52f; val by = ey + r * 0.24f
            fill.shader = RadialGradient(bx, by, r * 0.16f, (BLUSH and 0x00FFFFFF) or ((120 + 120 * l.blush.coerceIn(0f, 1f)).toInt() shl 24), BLUSH and 0x00FFFFFF, Shader.TileMode.CLAMP)
            rect.set(bx - r * 0.16f, by - r * 0.08f, bx + r * 0.16f, by + r * 0.08f); c.drawOval(rect, fill)
        }
        fill.shader = null
        for (s in intArrayOf(-1, 1)) {
            val left = s < 0
            val shape = if (left) l.shape else l.rightShape()
            val size = if (left) l.sizeL else l.sizeR
            val lid = if (left) l.lidL else l.lidR
            eye(c, shape, ex0 + s * sep, ey, ew * size, eh * size, if (shape == EyeShape.NORMAL) blink else 1f, lid, l.lidBottom, l.tilt, s, r, lx, ly)
        }
        if (l.shape == EyeShape.SHADES) { stroke.color = if (modern) 0xFF5AF0FF.toInt() else EYE; stroke.strokeWidth = r * 0.03f; c.drawLine(ex0 - sep + ew, ey - eh * 0.1f, ex0 + sep - ew, ey - eh * 0.1f, stroke) }
        // brows: only for strong feelings (+ tilt: cross; -: worried)
        if (abs(l.tilt) > 0.2f && l.shape != EyeShape.SHADES) {
            fill.color = if (modern) 0xFF4AD8EB.toInt() else BROW
            for (s in intArrayOf(-1, 1)) {
                val bx = ex0 + s * sep; val by = ey - eh * 1.3f - abs(l.tilt) * r * 0.02f
                c.save(); c.rotate(s * l.tilt * 22f, bx, by)
                rect.set(bx - ew * 0.95f, by - r * 0.03f, bx + ew * 0.95f, by + r * 0.03f); c.drawRoundRect(rect, r * 0.03f, r * 0.03f, fill)
                c.restore()
            }
        }
        if (!modern || talk >= 0f || l.mouth != Mouth.SMILE) mouth(c, ex0, ey + r * 0.27f, r, l, talk, t)
    }

    /* an eye in its true shape: an oval, its top flattened by the lid (sloped by tilt), its bottom pushed up into a
     * crescent (smiling eyes); the glossy fill and the shine inside that shape. side -1 left, 1 right */
    private fun eye(c: Canvas, shape: EyeShape, x: Float, y: Float, w: Float, h: Float, blink: Float, lid: Float, lidBottom: Float,
                    tilt: Float, side: Int, r: Float, lx: Float, ly: Float) {
        when (shape) {
            EyeShape.NORMAL -> {
                val hh = max(h * blink, h * 0.08f)
                if (blink < 0.25f) { closedArc(c, x, y, w, r, happy = lidBottom > 0.25f); return }
                eyePath.reset(); rect.set(x - w, y - hh, x + w, y + hh); eyePath.addOval(rect, Path.Direction.CW)
                // the top lid: everything above a line (sloped: + tilt the inner end lower) goes
                val l = lid.coerceIn(0f, 0.85f)
                if (l > 0.02f || abs(tilt) > 0.05f) {
                    val topY = y - hh + 2 * hh * l
                    val slope = tilt * hh * 0.5f * (if (side < 0) 1f else -1f)   // the inner end (toward the middle)
                    cut.reset()
                    cut.moveTo(x - w * 1.5f, topY - slope); cut.lineTo(x + w * 1.5f, topY + slope)
                    cut.lineTo(x + w * 1.5f, y + hh * 2); cut.lineTo(x - w * 1.5f, y + hh * 2); cut.close()
                    eyePath.op(cut, Path.Op.INTERSECT)
                }
                // smiling eyes: an oval from below takes a bite out of the bottom (a crescent)
                if (lidBottom > 0.03f) {
                    val k = lidBottom.coerceIn(0f, 0.9f)
                    cut.reset(); rect.set(x - w * 1.4f, y + hh - 2 * hh * k * 0.85f, x + w * 1.4f, y + hh * 3f); cut.addOval(rect, Path.Direction.CW)
                    eyePath.op(cut, Path.Op.DIFFERENCE)
                }
                if (modern) {
                    fill.shader = RadialGradient(x, y, max(w, hh) * 2.15f, intArrayOf(0x624AEFFF, 0x2236D6FF, 0x00000000), floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP)
                    c.drawCircle(x, y, max(w, hh) * 2.15f, fill)
                    fill.shader = RadialGradient(x, y - hh * 0.10f, max(w, hh) * 1.40f, 0xFFD2FEFF.toInt(), 0xFF56E4FA.toInt(), Shader.TileMode.CLAMP)
                    c.drawPath(eyePath, fill); fill.shader = null
                } else {
                    fill.shader = RadialGradient(x - w * 0.3f, y - hh * 0.4f, w * 1.6f, 0xFF3A3030.toInt(), EYE, Shader.TileMode.CLAMP)
                    c.drawPath(eyePath, fill); fill.shader = null
                    // the shine, inside the eye's shape; it moves a little as she looks
                    c.save(); c.clipPath(eyePath)
                    fill.color = 0xFFFFFFFF.toInt()
                    c.drawCircle(x - w * 0.35f - lx * w * 0.08f, y - hh * 0.38f - ly * hh * 0.05f, w * 0.3f, fill)
                    fill.alpha = 200; c.drawCircle(x + w * 0.38f, y + hh * 0.38f, w * 0.13f, fill); fill.alpha = 255
                    c.restore()
                }
            }
            EyeShape.HAPPY_ARC -> closedArc(c, x, y, w, r, happy = true)
            EyeShape.CLOSED, EyeShape.LINE -> closedArc(c, x, y, w, r, happy = false)
            EyeShape.HEART -> { fill.color = 0xFFFF5C93.toInt(); heart(path, x, y - h * 0.5f, w * 2.1f); c.drawPath(path, fill)
                fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 200; c.drawCircle(x - w * 0.4f, y - h * 0.25f, w * 0.18f, fill); fill.alpha = 255 }
            EyeShape.STAR -> { fill.color = 0xFFFFD84C.toInt(); star(path, x, y, w * 1.25f, w * 0.55f); c.drawPath(path, fill)
                fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 170; c.drawCircle(x - w * 0.3f, y - w * 0.35f, w * 0.15f, fill); fill.alpha = 255 }
            EyeShape.SPIRAL -> {
                stroke.color = if (modern) 0xFF5AF0FF.toInt() else EYE; stroke.strokeWidth = r * 0.028f; path.reset()
                for (i in 0..60) { val a = i * 0.36f; val rr = w * 0.95f * i / 60f; val px = x + cos(a) * rr; val py = y + sin(a) * rr; if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
                c.drawPath(path, stroke)
            }
            EyeShape.CROSS -> { stroke.color = if (modern) 0xFF5AF0FF.toInt() else EYE; stroke.strokeWidth = r * 0.045f; val d = w * 0.7f
                c.drawLine(x - d, y - d, x + d, y + d, stroke); c.drawLine(x - d, y + d, x + d, y - d, stroke) }
            EyeShape.SHADES -> { fill.color = 0xFF111111.toInt(); rect.set(x - w * 1.3f, y - h * 0.55f, x + w * 1.3f, y + h * 0.6f); c.drawRoundRect(rect, w * 0.5f, w * 0.5f, fill)
                fill.color = 0x66FFFFFF; rect.set(x - w * 0.9f, y - h * 0.4f, x - w * 0.2f, y - h * 0.15f); c.drawRoundRect(rect, w * 0.2f, w * 0.2f, fill) }
        }
    }

    /* closed eyes: glowing cyan arcs in Modern mode, dark ink arcs in Kids mode */
    private fun closedArc(c: Canvas, x: Float, y: Float, w: Float, r: Float, happy: Boolean) {
        stroke.color = if (modern) 0xFF5AF0FF.toInt() else EYE; stroke.strokeWidth = r * 0.045f
        path.reset()
        if (happy) { path.moveTo(x - w * 0.9f, y + w * 0.25f); path.quadTo(x, y - w * 0.75f, x + w * 0.9f, y + w * 0.25f) }
        else { path.moveTo(x - w * 0.85f, y); path.quadTo(x, y + w * 0.45f, x + w * 0.85f, y) }
        c.drawPath(path, stroke)
    }

    /* the mouth in its own shapes; speaking: four shapes in time with her voice */
    private fun mouth(c: Canvas, x: Float, y: Float, r: Float, l: Look, talk: Float, t: Float) {
        val w = r * 0.15f * l.mouthW
        stroke.color = if (modern) 0xFF5AF0FF.toInt() else MOUTH; stroke.strokeWidth = r * 0.032f
        if (talk >= 0f) {
            // the four: a closed smile, a small o, an open oval, wide open (with the tongue)
            val v = (talk * 3.2f + 0.4f * sin(t * 17f)).coerceIn(0f, 3f)
            when {
                v < 0.6f -> { rect.set(x - w * 0.8f, y - w * 0.5f, x + w * 0.8f, y + w * 0.45f); c.drawArc(rect, 20f, 140f, false, stroke) }
                else -> {
                    val open = (v - 0.6f) / 2.4f
                    val mw = w * (0.45f + 0.35f * open); val mh = r * (0.04f + 0.11f * open)
                    rect.set(x - mw, y - mh * 0.3f, x + mw, y + mh * 1.2f)
                    fill.color = MOUTH_IN; c.drawOval(rect, fill)
                    if (open > 0.5f) { c.save(); path.reset(); path.addOval(rect, Path.Direction.CW); c.clipPath(path)
                        fill.color = TONGUE; c.drawCircle(x, rect.bottom, mw * 0.7f, fill); c.restore() }
                    stroke.strokeWidth = r * 0.02f; c.drawOval(rect, stroke)
                }
            }
            return
        }
        when (l.mouth) {
            Mouth.NONE, Mouth.SMILE -> { val d = w * (0.45f + l.mouthOpen * 0.45f); rect.set(x - w, y - d, x + w, y + d); c.drawArc(rect, 18f, 144f, false, stroke) }
            Mouth.GRIN, Mouth.TONGUE -> {                         // the open "D": a flat top, round bottom, dark red inside, the tongue
                val d = w * (0.7f + 0.5f * l.mouthOpen)
                path.reset(); path.moveTo(x - w, y - d * 0.12f)
                rect.set(x - w, y - d * 0.9f, x + w, y + d); path.arcTo(rect, 180f, -180f, false); path.close()
                fill.color = MOUTH_IN; c.drawPath(path, fill)
                c.save(); c.clipPath(path); fill.color = TONGUE; c.drawCircle(x + (if (l.mouth == Mouth.TONGUE) w * 0.2f else 0f), y + d * 0.95f, w * (if (l.mouth == Mouth.TONGUE) 0.62f else 0.5f), fill); c.restore()
                stroke.strokeWidth = r * 0.024f; c.drawPath(path, stroke)
            }
            Mouth.O -> { val o = r * (0.045f + 0.065f * l.mouthOpen); fill.color = MOUTH_IN; rect.set(x - o * 0.8f, y - o, x + o * 0.8f, y + o); c.drawOval(rect, fill)
                stroke.strokeWidth = r * 0.022f; c.drawOval(rect, stroke) }
            Mouth.FROWN -> { rect.set(x - w * 0.75f, y, x + w * 0.75f, y + w * 1.1f); c.drawArc(rect, 205f, 130f, false, stroke) }
            Mouth.FLAT -> { path.reset(); path.moveTo(x - w * 0.55f, y + w * 0.12f); path.quadTo(x, y + w * 0.2f, x + w * 0.55f, y + w * 0.08f); c.drawPath(path, stroke) }
            Mouth.WAVY -> { path.reset(); path.moveTo(x - w * 0.8f, y + w * 0.1f)
                path.cubicTo(x - w * 0.4f, y - w * 0.2f, x - w * 0.1f, y + w * 0.35f, x + w * 0.2f, y + w * 0.05f)
                path.quadTo(x + w * 0.5f, y - w * 0.2f, x + w * 0.8f, y + w * 0.12f); c.drawPath(path, stroke) }
            Mouth.CAT -> { path.reset(); path.moveTo(x - w * 0.9f, y - w * 0.05f); path.quadTo(x - w * 0.45f, y + w * 0.6f, x, y + w * 0.05f)
                path.quadTo(x + w * 0.45f, y + w * 0.6f, x + w * 0.9f, y - w * 0.05f); c.drawPath(path, stroke) }
        }
    }

    // ---------------------------------------------------------------- arms and paws

    /* a soft fur arm: a curve from the shoulder through the elbow to the paw, thick at the shoulder; the paw at its
     * end in its shape. angle: 0 down, + outward/up, - across her front; bend: the elbow towards her (degrees) */
    private fun arm(c: Canvas, x: Float, cy: Float, r: Float, side: Int, angleDeg: Float, bendDeg: Float, hand: Hand, t: Float, behind: Boolean) {
        val sx = x + side * r * 0.78f; val sy = cy + r * 0.1f
        val a = angleDeg * PI.toFloat() / 180f
        val b = (angleDeg + (if (angleDeg >= 0) -bendDeg else bendDeg)) * PI.toFloat() / 180f
        val l1 = r * 0.3f; val l2 = r * 0.3f
        val exx = sx + side * sin(a) * l1; val eyy = sy + cos(a) * l1
        val px = exx + side * sin(b) * l2; val py = eyy + cos(b) * l2
        val thick = r * 0.26f
        // the outline, then the fur, a soft light on top
        path.reset(); path.moveTo(sx, sy); path.quadTo(exx, eyy, px, py)
        stroke.shader = null
        stroke.color = if (modern) 0xFF141B24.toInt() else if (behind) mixColor(RIM, 0xFF000000.toInt(), 0.2f) else RIM
        stroke.strokeWidth = thick + r * 0.04f; c.drawPath(path, stroke)
        val a0 = if (modern) (if (behind) 0xFF283240.toInt() else 0xFF394656.toInt()) else if (behind) FUR else FUR_LIGHT
        val a1 = if (modern) 0xFF18202A.toInt() else FUR_DARK
        stroke.shader = LinearGradient(sx - r * 0.2f, sy - r * 0.2f, px + r * 0.2f, py + r * 0.2f, a0, a1, Shader.TileMode.CLAMP)
        stroke.strokeWidth = thick; c.drawPath(path, stroke); stroke.shader = null
        // the paw, turned along the forearm; record its screen position for activity props
        val dir = kotlin.math.atan2(py - eyy, px - exx) * 180f / PI.toFloat()
        @Suppress("DEPRECATION") c.getMatrix(attachM)
        attachPt[0] = px; attachPt[1] = py; attachM.mapPoints(attachPt)
        if (side < 0) { pawLX = attachPt[0]; pawLY = attachPt[1]; pawLDir = dir }
        else { pawRX = attachPt[0]; pawRY = attachPt[1]; pawRDir = dir }
        paw(c, px, py, r, side, dir, hand, t)
    }

    private fun paw(c: Canvas, x: Float, y: Float, r: Float, side: Int, dir: Float, hand: Hand, t: Float) {
        val pr = r * 0.155f
        c.save(); c.rotate(dir - 90f, x, y)                           // (local: +y points away from the elbow)
        fun ball(cx: Float, cy: Float, rx: Float, ry: Float) {
            rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
            val p0 = if (modern) 0xFFEBF1F7.toInt() else FUR_LIGHT
            val p1 = if (modern) 0xFF8C9CAC.toInt() else FUR_DARK
            fill.shader = RadialGradient(cx - rx * 0.3f, cy - ry * 0.3f, max(rx, ry) * 1.4f, p0, p1, Shader.TileMode.CLAMP)
            c.drawOval(rect, fill); fill.shader = null
            stroke.color = if (modern) 0xFF1A2430.toInt() else RIM; stroke.strokeWidth = r * 0.02f; c.drawOval(rect, stroke)
        }
        val padCol = if (modern) 0xFF5AF0FF.toInt() else PAD
        when (hand) {
            Hand.MITTEN -> { ball(x, y + pr * 0.2f, pr, pr * 1.05f)
                fill.color = padCol; fill.alpha = if (modern) 70 else 150; rect.set(x - pr * 0.45f, y + pr * 0.15f, x + pr * 0.45f, y + pr * 0.75f); c.drawOval(rect, fill); fill.alpha = 255 }
            Hand.OPEN -> {                                         // three toe bumps at the end, a palm pad
                for (k in -1..1) ball(x + k * pr * 0.62f, y + pr * 0.95f - abs(k) * pr * 0.12f, pr * 0.36f, pr * 0.42f)
                ball(x, y + pr * 0.15f, pr * 1.05f, pr * 0.95f)
                fill.color = padCol; fill.alpha = if (modern) 90 else 255; rect.set(x - pr * 0.5f, y + pr * 0.0f, x + pr * 0.5f, y + pr * 0.6f); c.drawOval(rect, fill)
                for (k in -1..1) { rect.set(x + k * pr * 0.62f - pr * 0.16f, y + pr * 0.82f, x + k * pr * 0.62f + pr * 0.16f, y + pr * 1.12f); c.drawOval(rect, fill) }; fill.alpha = 255
            }
            Hand.FIST -> { ball(x, y + pr * 0.15f, pr * 1.02f, pr * 0.95f)
                stroke.color = mixColor(FUR_DARK, RIM, 0.5f); stroke.strokeWidth = r * 0.022f          // one soft crease
                rect.set(x - pr * 0.55f, y - pr * 0.1f, x + pr * 0.55f, y + pr * 0.6f); c.drawArc(rect, 200f, 140f, false, stroke) }
            Hand.THUMB -> { ball(x, y + pr * 0.15f, pr * 1.02f, pr * 0.95f)
                stroke.color = mixColor(FUR_DARK, RIM, 0.5f); stroke.strokeWidth = r * 0.022f
                rect.set(x - pr * 0.5f, y, x + pr * 0.5f, y + pr * 0.6f); c.drawArc(rect, 200f, 140f, false, stroke)
                c.restore(); c.save()                                   // the thumb points up on the screen, whatever the arm does
                ball(x - side * pr * 0.25f, y - pr * 0.95f, pr * 0.32f, pr * 0.55f) }
            Hand.PALM -> { ball(x, y + pr * 0.25f, pr * 0.8f, pr * 1.2f)
                fill.color = PAD; fill.alpha = 160; rect.set(x - pr * 0.4f, y + pr * 0.1f, x + pr * 0.4f, y + pr * 0.8f); c.drawOval(rect, fill); fill.alpha = 255 }
            Hand.FLAT -> { ball(x, y + pr * 0.4f, pr * 0.7f, pr * 1.35f) }
            Hand.SCISSORS -> {
                val open = 14f + 10f * abs(sin(t * 6f))
                for (s in intArrayOf(-1, 1)) { c.save(); c.rotate(s * open, x, y + pr * 0.5f); ball(x, y + pr * 1.3f, pr * 0.32f, pr * 0.62f); c.restore() }
                ball(x, y + pr * 0.15f, pr * 0.95f, pr * 0.85f)
            }
        }
        c.restore()
    }

    // ---------------------------------------------------------------- legs and feet

    /* a short chubby leg from her hip to a foot; lifted (a kick, a step) or sitting, the foot turns up its sole:
     * a pink pad and three toe beans */
    private fun leg(c: Canvas, x: Float, cy: Float, ground: Float, r: Float, side: Int, lift: Float, sit: Float) {
        val hx = x + side * r * 0.36f; val hy = cy + r * 0.7f
        val fwd = lift * r * 0.35f + sit * r * 0.25f                                  // forward (out from her)
        val up = lift * r * 0.32f + sit * r * 0.12f
        val fx = hx + side * fwd * 0.4f; val fy = cy + r * 1.0f - up
        @Suppress("DEPRECATION") c.getMatrix(attachM)
        attachPt[0] = fx; attachPt[1] = fy; attachM.mapPoints(attachPt)
        if (side < 0) { footLX = attachPt[0]; footLY = attachPt[1] }
        else { footRX = attachPt[0]; footRY = attachPt[1] }
        stroke.shader = null; stroke.color = if (modern) 0xFF141B24.toInt() else RIM; stroke.strokeWidth = r * 0.24f
        c.drawLine(hx, hy, fx, fy - r * 0.05f, stroke)
        stroke.color = if (modern) 0xFF232C38.toInt() else FUR_DARK; stroke.strokeWidth = r * 0.2f; c.drawLine(hx, hy, fx, fy - r * 0.05f, stroke)
        val sole = (lift * 2.2f + sit).coerceIn(0f, 1f)                              // how much of the sole shows
        val fw = r * 0.27f; val fh = r * (0.11f + 0.07f * sole)
        rect.set(fx - fw, fy - fh, fx + fw, fy + fh)
        fill.shader = LinearGradient(fx, fy - fh, fx, fy + fh, if (modern) 0xFF425060.toInt() else FUR_LIGHT, if (modern) 0xFF171F2A.toInt() else FUR_DARK, Shader.TileMode.CLAMP); c.drawOval(rect, fill); fill.shader = null
        stroke.color = if (modern) 0xFF141B24.toInt() else RIM; stroke.strokeWidth = r * 0.02f; c.drawOval(rect, stroke)
        if (sole > 0.15f) {
            fill.color = if (modern) 0xFF5AF0FF.toInt() else PAD; fill.alpha = ((if (modern) 110 else 255) * sole).toInt()
            rect.set(fx - fw * 0.45f, fy - fh * 0.15f, fx + fw * 0.45f, fy + fh * 0.75f); c.drawOval(rect, fill)
            for (k in -1..1) c.drawCircle(fx + k * fw * 0.42f, fy - fh * 0.5f, fw * 0.13f, fill)
            fill.alpha = 255
        }
    }


    // ---------------------------------------------------------------- costumes (dress-up: fan-made, for home)

    var costume = 0                    // 0 none, 1 Batman, 2 Spider-Man, 3 Superman
    var capeWind = 0.3f; var capeOpen = 0f

    /* the cape behind her (Batman black with bat-wing points, Superman red), from her shoulders; it flows */
    private fun cape(c: Canvas, x: Float, cy: Float, r: Float, p: Pose, t: Float) {
        if (costume != 1 && costume != 3) return
        val wind = capeWind + abs(p.lean) / 90f
        val sway = sin(t * 7f) * r * 0.06f * (0.5f + wind) - p.lean / 90f * r * 0.7f
        val spread = r * (0.95f + 0.45f * capeOpen)
        val bottom = cy + r * (1.0f - 0.35f * wind)
        path.reset()
        path.moveTo(x - r * 0.5f, cy - r * 0.5f); path.lineTo(x + r * 0.5f, cy - r * 0.5f)
        path.quadTo(x + spread, cy + r * 0.2f, x + spread + sway, bottom)
        if (costume == 1) { for (k in 0..3) { val bx = x + spread + sway - (k + 0.5f) * (2 * spread) / 4; path.quadTo(bx + spread / 8, bottom - r * 0.18f, bx - spread / 4 + r * 0.02f, bottom) } }
        else { path.quadTo(x + sway, bottom + r * 0.12f + sin(t * 9f) * r * 0.05f, x - spread + sway, bottom) }
        path.quadTo(x - spread, cy + r * 0.2f, x - r * 0.5f, cy - r * 0.5f); path.close()
        fill.shader = LinearGradient(x, cy - r * 0.5f, x, bottom, if (costume == 1) 0xFF26262E.toInt() else 0xFFE0353B.toInt(), if (costume == 1) 0xFF0E0E12.toInt() else 0xFFA8181E.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(path, fill); fill.shader = null
    }

    /* the suit over her fur and the emblem on her belly (instead of the orb); false if she wears none */
    private fun suit(c: Canvas, x: Float, cy: Float, r: Float, t: Float): Boolean {
        if (costume == 0) return false
        c.save(); path.reset(); path.addCircle(x, cy, r * 1.02f, Path.Direction.CW); c.clipPath(path)
        when (costume) {
            1 -> { fill.color = 0xF0596070.toInt(); c.drawRect(x - r * 1.1f, cy - r * 1.1f, x + r * 1.1f, cy + r * 1.1f, fill)
                fill.color = 0xFFF2C14E.toInt(); c.drawRect(x - r * 1.1f, cy + r * 0.28f, x + r * 1.1f, cy + r * 0.38f, fill) }
            2 -> { fill.color = 0xF2D8282E.toInt(); c.drawRect(x - r * 1.1f, cy - r * 1.1f, x + r * 1.1f, cy + r * 1.1f, fill)
                fill.color = 0xF22E4FD0.toInt(); c.drawRect(x - r * 1.1f, cy + r * 0.4f, x + r * 1.1f, cy + r * 1.1f, fill)
                rect.set(x - r * 1.4f, cy - r * 0.2f, x - r * 0.55f, cy + r * 1.2f); c.drawOval(rect, fill); rect.set(x + r * 0.55f, cy - r * 0.2f, x + r * 1.4f, cy + r * 1.2f); c.drawOval(rect, fill)
                stroke.color = 0x88000000.toInt(); stroke.strokeWidth = r * 0.012f       // the web: lines out from her face, rings around
                val fy = cy - r * 0.2f
                for (k in 0 until 12) { val a = k * PI.toFloat() / 6; c.drawLine(x, fy, x + cos(a) * r * 1.3f, fy + sin(a) * r * 1.3f, stroke) }
                for (k in 1..4) c.drawCircle(x, fy, r * 0.28f * k, stroke) }
            3 -> { fill.color = 0xF22E5FD8.toInt(); c.drawRect(x - r * 1.1f, cy - r * 1.1f, x + r * 1.1f, cy + r * 1.1f, fill)
                fill.color = 0xFFD8282E.toInt(); c.drawRect(x - r * 1.1f, cy + r * 0.8f, x + r * 1.1f, cy + r * 1.1f, fill) }
        }
        c.restore()
        // the emblem
        val ex = x; val ey = cy + r * 0.52f
        when (costume) {
            1 -> { fill.color = 0xFFF2D24E.toInt(); rect.set(ex - r * 0.24f, ey - r * 0.13f, ex + r * 0.24f, ey + r * 0.13f); c.drawOval(rect, fill)
                fill.color = 0xFF111111.toInt(); batShape(path, ex, ey, r * 0.2f); c.drawPath(path, fill) }
            2 -> { fill.color = 0xFF111111.toInt(); rect.set(ex - r * 0.05f, ey - r * 0.1f, ex + r * 0.05f, ey + r * 0.1f); c.drawOval(rect, fill); c.drawCircle(ex, ey - r * 0.12f, r * 0.04f, fill)
                stroke.color = 0xFF111111.toInt(); stroke.strokeWidth = r * 0.02f
                for (s in intArrayOf(-1, 1)) for (k in 0..3) { val yy = ey - r * 0.06f + k * r * 0.05f; c.drawLine(ex, yy, ex + s * r * 0.16f, yy - r * 0.08f + k * r * 0.06f, stroke) } }
            3 -> { path.reset(); path.moveTo(ex - r * 0.26f, ey - r * 0.16f); path.lineTo(ex + r * 0.26f, ey - r * 0.16f); path.lineTo(ex + r * 0.32f, ey - r * 0.05f); path.lineTo(ex, ey + r * 0.24f); path.lineTo(ex - r * 0.32f, ey - r * 0.05f); path.close()
                fill.color = 0xFFF2D24E.toInt(); c.drawPath(path, fill); stroke.color = 0xFFD8282E.toInt(); stroke.strokeWidth = r * 0.03f; c.drawPath(path, stroke)
                fill.color = 0xFFD8282E.toInt(); fill.textSize = r * 0.26f; fill.typeface = android.graphics.Typeface.DEFAULT_BOLD; fill.textAlign = Paint.Align.CENTER
                c.drawText("S", ex, ey + r * 0.07f, fill); fill.textAlign = Paint.Align.LEFT }
        }
        return true
    }

    /* over her face: Batman's cowl with pointed ears, Spider-Man's mask lenses, Superman's curl */
    private fun mask(c: Canvas, x: Float, cy: Float, r: Float, p: Pose, blink: Float) {
        when (costume) {
            1 -> {
                val edge = eyeCY - eyeH * 1.15f
                c.save(); path.reset(); path.addCircle(x, cy, r * 1.03f, Path.Direction.CW); c.clipPath(path)
                fill.color = 0xFF2A2C34.toInt(); c.drawRect(x - r * 1.2f, cy - r * 1.2f, x + r * 1.2f, edge, fill)
                // around the eyes: the mask's lower edge dips between them
                path.reset(); path.moveTo(x - r * 1.1f, edge); path.quadTo(x - r * 0.6f, edge + r * 0.12f, x, edge + r * 0.02f); path.quadTo(x + r * 0.6f, edge + r * 0.12f, x + r * 1.1f, edge); path.lineTo(x + r * 1.1f, edge - 2); path.lineTo(x - r * 1.1f, edge - 2); path.close(); c.drawPath(path, fill)
                c.restore()
                for (s in intArrayOf(-1, 1)) { path.reset(); path.moveTo(x + s * r * 0.25f, cy - r * 0.9f); path.lineTo(x + s * r * 0.46f, cy - r * 1.35f); path.lineTo(x + s * r * 0.6f, cy - r * 0.8f); path.close(); c.drawPath(path, fill) }
            }
            2 -> {                                           // big white lenses with black rims, a blink squeezes them
                for (s in intArrayOf(-1, 1)) {
                    val lx = eyeCX + s * eyeSep; val ly = eyeCY
                    c.save(); c.rotate(s * -18f, lx, ly)
                    rect.set(lx - eyeW * 1.6f, ly - eyeH * 1.15f * maxOf(blink, 0.15f), lx + eyeW * 1.6f, ly + eyeH * 0.9f * maxOf(blink, 0.15f))
                    fill.color = 0xFF111111.toInt(); c.drawOval(rect, fill)
                    rect.inset(r * 0.03f, r * 0.03f); fill.color = 0xFFFFFFFF.toInt(); c.drawOval(rect, fill)
                    c.restore()
                }
            }
            3 -> { stroke.color = 0xFF1A1414.toInt(); stroke.strokeWidth = r * 0.03f       // the curl on her forehead
                path.reset(); path.moveTo(x - r * 0.05f, cy - r * 0.78f); path.quadTo(x + r * 0.12f, cy - r * 0.74f, x + r * 0.05f, cy - r * 0.6f); path.quadTo(x - r * 0.04f, cy - r * 0.55f, x - r * 0.02f, cy - r * 0.64f); c.drawPath(path, stroke) }
        }
    }

    private fun batShape(p: Path, x: Float, y: Float, s: Float) {
        p.reset(); p.moveTo(x, y - s * 0.15f)
        p.lineTo(x - s * 0.1f, y - s * 0.35f); p.lineTo(x - s * 0.15f, y - s * 0.12f)
        p.quadTo(x - s * 0.55f, y - s * 0.45f, x - s, y - s * 0.05f)
        p.quadTo(x - s * 0.6f, y + s * 0.05f, x - s * 0.4f, y + s * 0.35f)
        p.lineTo(x, y + s * 0.2f); p.lineTo(x + s * 0.4f, y + s * 0.35f)
        p.quadTo(x + s * 0.6f, y + s * 0.05f, x + s, y - s * 0.05f)
        p.quadTo(x + s * 0.55f, y - s * 0.45f, x + s * 0.15f, y - s * 0.12f)
        p.lineTo(x + s * 0.1f, y - s * 0.35f); p.close()
    }


    // ---------------------------------------------------------------- accessories (music, weather, festivals)

    var headphones = false; var hat = 0; var scarf = false; var umbrella = false      // hat: 1 Santa, 2 party
    var bow = false; var glasses = false; var fan = false; var coldBreath = false
    var taskProp = 0                                                                 // 0 none, 1 alarm, 2 timer, 3 note, 4 camera

    private fun accessories(c: Canvas, x: Float, cy: Float, r: Float, t: Float) {
        if (costume != 0) return
        if (scarf) {                                       // a red striped scarf round her middle, a tail hanging down
            rect.set(x - r * 0.98f, cy + r * 0.08f, x + r * 0.98f, cy + r * 0.32f)
            fill.color = 0xFFD8353A.toInt(); c.drawRoundRect(rect, r * 0.12f, r * 0.12f, fill)
            fill.color = 0xFFFFFFFF.toInt(); for (k in -3..3) c.drawRect(x + k * r * 0.26f - r * 0.04f, cy + r * 0.08f, x + k * r * 0.26f + r * 0.04f, cy + r * 0.32f, fill)
            fill.color = 0xFFD8353A.toInt(); rect.set(x + r * 0.35f, cy + r * 0.22f, x + r * 0.58f, cy + r * 0.75f); c.save(); c.rotate(-10f + sin(t * 2f) * 4f, x + r * 0.46f, cy + r * 0.22f); c.drawRoundRect(rect, r * 0.06f, r * 0.06f, fill); c.restore()
        }
        if (glasses) {                                     // dark sunglasses with glossy reflection, bridge and side temples
            val lw = max(eyeW * 1.5f, r * 0.24f); val lh = max(eyeH * 1.25f, r * 0.23f)
            for (s in intArrayOf(-1, 1)) {
                val lx = eyeCX + s * eyeSep
                fill.color = 0xFA141820.toInt(); rect.set(lx - lw, eyeCY - lh, lx + lw, eyeCY + lh); c.drawRoundRect(rect, lh * 0.42f, lh * 0.42f, fill)
                stroke.color = 0xFF3A4252.toInt(); stroke.strokeWidth = r * 0.025f; c.drawRoundRect(rect, lh * 0.42f, lh * 0.42f, stroke)
                fill.color = 0x55FFFFFF; rect.set(lx - lw * 0.72f, eyeCY - lh * 0.65f, lx - lw * 0.12f, eyeCY - lh * 0.25f); c.drawRoundRect(rect, lh * 0.2f, lh * 0.2f, fill)
            }
            stroke.color = 0xFF282E3A.toInt(); stroke.strokeWidth = r * 0.032f
            c.drawLine(eyeCX - eyeSep + lw, eyeCY - lh * 0.25f, eyeCX + eyeSep - lw, eyeCY - lh * 0.25f, stroke)
            c.drawLine(eyeCX - eyeSep - lw, eyeCY - lh * 0.2f, x - r * 0.88f, eyeCY - lh * 0.35f, stroke)
            c.drawLine(eyeCX + eyeSep + lw, eyeCY - lh * 0.2f, x + r * 0.88f, eyeCY - lh * 0.35f, stroke)
        }
        if (headphones) {                                  // a band over her head, soft cups on her ears
            stroke.color = 0xFF3A3E5A.toInt(); stroke.strokeWidth = r * 0.09f
            rect.set(x - r * 0.95f, cy - r * 1.18f, x + r * 0.95f, cy + r * 0.2f); c.drawArc(rect, 200f, 140f, false, stroke)
            for (s in intArrayOf(-1, 1)) { fill.color = 0xFFFF8FB8.toInt(); rect.set(x + s * r * 0.98f - r * 0.17f, cy - r * 0.55f, x + s * r * 0.98f + r * 0.17f, cy - r * 0.15f); c.drawRoundRect(rect, r * 0.12f, r * 0.12f, fill)
                fill.color = 0xFF3A3E5A.toInt(); rect.set(x + s * r * 0.98f - r * 0.08f, cy - r * 0.5f, x + s * r * 0.98f + r * 0.08f, cy - r * 0.2f); c.drawRoundRect(rect, r * 0.06f, r * 0.06f, fill) }
        }
        if (bow) {                                         // a ribbon bow near her left ear
            val bx = x - r * 0.5f; val by = cy - r * 0.88f
            c.save(); c.rotate(-18f, bx, by)
            for (s in intArrayOf(-1, 1)) {
                path.reset(); path.moveTo(bx, by); path.lineTo(bx + s * r * 0.26f, by - r * 0.14f); path.lineTo(bx + s * r * 0.26f, by + r * 0.14f); path.close()
                fill.color = 0xFFFF6CA6.toInt(); c.drawPath(path, fill)
                stroke.color = 0xFFD94A84.toInt(); stroke.strokeWidth = r * 0.018f; c.drawPath(path, stroke)
            }
            fill.color = 0xFFFF8FC0.toInt(); c.drawCircle(bx, by, r * 0.075f, fill)
            c.restore()
        }
        if (hat == 1 || hat == 2) {                        // a Santa hat (red, white brim and bobble) or a striped party hat
            c.save(); c.rotate(-8f, x, cy - r * 0.85f)
            path.reset(); path.moveTo(x - r * 0.5f, cy - r * 0.78f); path.lineTo(x + r * 0.5f, cy - r * 0.78f)
            if (hat == 1) path.quadTo(x + r * 0.35f, cy - r * 1.35f, x + r * 0.72f, cy - r * 1.45f) else path.lineTo(x, cy - r * 1.55f)
            path.close()
            fill.color = if (hat == 1) 0xFFD8282E.toInt() else 0xFF6BB8FF.toInt(); c.drawPath(path, fill)
            if (hat == 2) { c.save(); c.clipPath(path); fill.color = 0xFFFFE066.toInt(); for (k in 0..4) { val yy = cy - r * 0.85f - k * r * 0.17f; c.drawRect(x - r, yy - r * 0.04f, x + r, yy + r * 0.04f, fill) }; c.restore() }
            fill.color = 0xFFFFFFFF.toInt()
            if (hat == 1) { rect.set(x - r * 0.58f, cy - r * 0.9f, x + r * 0.58f, cy - r * 0.72f); c.drawRoundRect(rect, r * 0.09f, r * 0.09f, fill); c.drawCircle(x + r * 0.74f, cy - r * 1.45f, r * 0.11f, fill) }
            else { fill.color = 0xFFFF5C93.toInt(); c.drawCircle(x, cy - r * 1.57f, r * 0.08f, fill) }
            c.restore()
        }

        if (coldBreath) {
            val ph = (t * 0.45f) % 1f
            val bx = x + r * 0.14f + ph * r * 0.32f; val by = cy + r * 0.08f - ph * r * 0.16f
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = ((1f - ph) * 95f).toInt()
            c.drawCircle(bx, by, r * (0.045f + ph * 0.07f), fill)
            c.drawCircle(bx + r * 0.05f, by - r * 0.03f, r * (0.035f + ph * 0.05f), fill)
            fill.alpha = 255
        }
    }

    private fun drawTaskProp(c: Canvas, x: Float, cy: Float, r: Float, t: Float) {
        if (costume != 0) return
        if (fan && taskProp == 0) {
            val fx = if (pawRX > 1f) pawRX else x + r * 0.95f
            val fy = if (pawRY > 1f) pawRY else cy + r * 0.1f
            c.save(); c.rotate(-18f + sin(t * 7f) * 20f, fx, fy)
            path.reset(); rect.set(fx - r * 0.28f, fy - r * 0.38f, fx + r * 0.28f, fy + r * 0.05f)
            path.moveTo(fx, fy); path.arcTo(rect, 210f, 120f, false); path.close()
            fill.color = 0xFFFF98BE.toInt(); c.drawPath(path, fill)
            stroke.color = 0xFFD96A92.toInt(); stroke.strokeWidth = r * 0.015f; c.drawPath(path, stroke)
            stroke.color = 0xFF8A5A2E.toInt(); stroke.strokeWidth = r * 0.025f; c.drawLine(fx, fy, fx, fy + r * 0.1f, stroke)
            c.restore()
        }
        if (taskProp == 0) return
        val px = if (pawRX > 1f) pawRX else x + r * 0.9f
        val py = if (pawRY > 1f) pawRY else cy + r * 0.2f
        when (taskProp) {
            1 -> { // ringing alarm clock in her paw
                val shake = sin(t * 36f) * 14f
                c.save(); c.rotate(shake, px, py - r * 0.15f)
                val cx = px; val cyy = py - r * 0.2f; val cr = r * 0.2f
                fill.color = 0xFFE64848.toInt(); c.drawCircle(cx, cyy, cr, fill)
                fill.color = 0xFFFFF8EC.toInt(); c.drawCircle(cx, cyy, cr * 0.72f, fill)
                fill.color = 0xFFFFD24C.toInt(); c.drawCircle(cx - cr * 0.72f, cyy - cr * 0.72f, cr * 0.28f, fill); c.drawCircle(cx + cr * 0.72f, cyy - cr * 0.72f, cr * 0.28f, fill)
                stroke.color = 0xFF222222.toInt(); stroke.strokeWidth = r * 0.02f
                c.drawLine(cx, cyy, cx, cyy - cr * 0.42f, stroke); c.drawLine(cx, cyy, cx + cr * 0.32f, cyy, stroke)
                c.restore()
            }
            2 -> { // hourglass beside her paw for running timer
                val hx = px + r * 0.22f; val hy = py - r * 0.12f; val hs = r * 0.16f
                fill.color = 0xFF9A6A40.toInt(); c.drawRect(hx - hs, hy - hs * 1.15f, hx + hs, hy - hs * 0.95f, fill); c.drawRect(hx - hs, hy + hs * 0.95f, hx + hs, hy + hs * 1.15f, fill)
                fill.color = 0xAA9CE8FF.toInt()
                path.reset(); path.moveTo(hx - hs * 0.8f, hy - hs * 0.95f); path.lineTo(hx + hs * 0.8f, hy - hs * 0.95f); path.lineTo(hx, hy); path.lineTo(hx + hs * 0.8f, hy + hs * 0.95f); path.lineTo(hx - hs * 0.8f, hy + hs * 0.95f); path.lineTo(hx, hy); path.close()
                c.drawPath(path, fill)
                val sand = (t * 0.3f) % 1f
                fill.color = 0xFFFFD86B.toInt(); c.drawCircle(hx, hy + hs * (0.65f - 0.15f * sand), hs * 0.32f, fill)
            }
            3 -> { // reminder note held in her paw
                val nx = px; val ny = py - r * 0.22f; val nw = r * 0.2f
                c.save(); c.rotate(-8f, nx, ny)
                fill.color = 0xFFFFE97D.toInt(); rect.set(nx - nw, ny - nw * 1.1f, nx + nw, ny + nw * 1.1f); c.drawRoundRect(rect, r * 0.03f, r * 0.03f, fill)
                stroke.color = 0xFFAA8A32.toInt(); stroke.strokeWidth = r * 0.018f
                c.drawLine(nx - nw * 0.55f, ny - nw * 0.35f, nx + nw * 0.55f, ny - nw * 0.35f, stroke)
                c.drawLine(nx - nw * 0.55f, ny, nx + nw * 0.55f, ny, stroke)
                c.drawLine(nx - nw * 0.55f, ny + nw * 0.35f, nx + nw * 0.25f, ny + nw * 0.35f, stroke)
                c.restore()
            }
            4 -> { // mini camera in her paw while looking
                val cx = px; val cyy = py - r * 0.16f; val cw = r * 0.22f
                fill.color = 0xFF2B303A.toInt(); rect.set(cx - cw, cyy - cw * 0.65f, cx + cw, cyy + cw * 0.65f); c.drawRoundRect(rect, r * 0.05f, r * 0.05f, fill)
                fill.color = 0xFF5CF0FF.toInt(); c.drawCircle(cx, cyy, cw * 0.34f, fill)
                fill.color = 0xFFFF4040.toInt(); c.drawCircle(cx + cw * 0.6f, cyy - cw * 0.35f, cw * 0.14f, fill)
            }
        }
    }

    /* an umbrella over her in the rain, its handle in her right paw */
    private fun umbrellaOver(c: Canvas, x: Float, cy: Float, r: Float, t: Float) {
        if (!umbrella) return
        val hx = x + r * 0.95f; val top = cy - r * 1.75f + sin(t * 1.5f) * r * 0.02f
        stroke.color = 0xFF5A4A3A.toInt(); stroke.strokeWidth = r * 0.04f; c.drawLine(hx, cy - r * 0.35f, x + r * 0.2f, top + r * 0.05f, stroke)
        path.reset(); rect.set(x - r * 1.0f, top - r * 0.5f, x + r * 1.4f, top + r * 0.55f); path.arcTo(rect, 180f, 180f, false)
        for (k in 0..3) { val ex = x + r * 1.4f - (k + 1) * r * 0.6f; path.quadTo(ex + r * 0.3f, top - r * 0.12f, ex, top) }
        path.close()
        fill.color = 0xFFFF8FB8.toInt(); c.drawPath(path, fill)
        fill.color = 0x33FFFFFF; rect.set(x - r * 0.7f, top - r * 0.42f, x + r * 0.5f, top - r * 0.1f); c.drawOval(rect, fill)
    }

    private fun heart(p: Path, x: Float, y: Float, s: Float) {
        p.reset(); p.moveTo(x, y + s * 0.35f)
        p.cubicTo(x - s * 0.5f, y - s * 0.05f, x - s * 0.25f, y - s * 0.45f, x, y - s * 0.18f)
        p.cubicTo(x + s * 0.25f, y - s * 0.45f, x + s * 0.5f, y - s * 0.05f, x, y + s * 0.35f); p.close()
        p.offset(0f, s * 0.2f)
    }
    private fun star(p: Path, x: Float, y: Float, ro: Float, ri: Float) {
        p.reset()
        for (i in 0 until 10) { val a = -PI.toFloat() / 2 + i * PI.toFloat() / 5; val rr = if (i % 2 == 0) ro else ri
            val px = x + cos(a) * rr; val py = y + sin(a) * rr; if (i == 0) p.moveTo(px, py) else p.lineTo(px, py) }
        p.close()
    }
}
