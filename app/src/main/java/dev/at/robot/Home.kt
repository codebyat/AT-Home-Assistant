package dev.at.robot

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/* Going between the yard and her room: she walks to the door, it opens, the view closes in a round wipe around her,
 * and opens again with her at the other side's door; then whatever comes next. */
class Travel(private val to: World.Place, val next: Activity?) : Activity("going ${if (to == World.Place.ROOM) "home" else "outside"}") {
    private var phase = 0; private var at = 0f
    override val place get() = to
    override fun describe() = next?.describe() ?: name
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val doorX = if (s.place == World.Place.YARD) s.W * World.HOUSE_DOOR_X else s.W * (World.ROOM_DOOR_X + 0.02f)
        when (phase) {
            0 -> if (walkTo(doorX + s.r * 0.6f, dt, s, p, 1.4f)) { phase = 1; at = t }
            1 -> { if (once("door")) s.sfx("door"); s.world.doorOpen = ((t - at) / 0.5f).coerceIn(0f, 1f); p.turn = -0.8f; if (t - at > 0.5f) { phase = 2; at = t } }
            2 -> { walkTo(doorX, dt, s, p, 1f); s.iris = 1f - ((t - at) / 0.6f).coerceIn(0f, 1f)
                if (t - at > 0.6f) { s.place = to; s.world.doorOpen = 1f; x = if (to == World.Place.ROOM) s.W * (World.ROOM_DOOR_X + 0.03f) else s.W * World.HOUSE_DOOR_X; phase = 3; at = t } }
            3 -> { s.iris = ((t - at) / 0.6f).coerceIn(0f, 1f); walkTo(x + s.r * 0.3f, dt, s, p, 1f)
                if (t - at > 0.6f) { s.iris = 1f; phase = 4; at = t } }
            4 -> { s.world.doorOpen = 1f - ((t - at) / 0.5f).coerceIn(0f, 1f); if (t - at > 0.5f) return false }
        }
        return true
    }
}

/* TV time: on the bean bag, watching cartoons; she laughs, gasps, sometimes dozes off */
class TvTime : Activity("watching cartoons on TV") {
    override val place = World.Place.ROOM
    private var sat = false; private var next = 6f
    override fun describe() = "watching cartoons on my TV"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val bx = s.W * World.BEANBAG_X
        if (!sat) {
            if (walkTo(bx, dt, s, p, 1.2f)) { sat = true }
            return true
        }
        floor = s.H * 0.86f - s.r * 0.1f
        s.world.tvOn = (s.world.tvOn + dt * 2f).coerceAtMost(1f)
        p.sit = 1f; p.turn = 0.55f; p.lookX = 0.9f; p.lookY = -0.15f
        p.armL = -45f; p.armR = -40f; p.bendL = 40f; p.bendR = 40f
        breathe(p, t)
        if (t > next) {
            next = t + 5f + rnd.nextFloat() * 6f
            s.face(listOf("laugh", "giggle", "surprised", "wow", "joy", "curious").random(rnd), 2000)
        }
        if (t > 70f) { s.face("sleepy", 6000); p.lookY = 0.4f }                 // dozing at the end
        if (t > 80f) { s.world.tvOn = 0f; return false }
        return true
    }
    override fun stop() { super.stop() }
    override fun onTap(tx: Float, ty: Float, s: Stage): Boolean {
        if (tx in s.W * World.TV_L..s.W * World.TV_R && ty in s.H * World.TV_T..s.H * World.TV_B) {
            s.world.tvChannel++; s.sfx("pop"); s.face("excited", 1100); s.say("Ooh, a new cartoon!", 1400)
            return true
        }
        return false
    }
    override fun drawFront(c: Canvas, s: Stage) { if (leaving) s.world.tvOn = (s.world.tvOn - 0.1f).coerceAtLeast(0f) }
}

/* Costume time: she opens her closet, rummages (head in, bottom wiggling), spins out in a puff of sparkles dressed
 * up, plays the part, then spins back and puts it away.
 *   Batman: broods on top of the closet, cape blowing ("I'm Batman."), shines the bat signal on the wall, swings on a
 *           grappling line from the curtain rail, glides down with the cape open, lands in a crouch.
 *   Spider-Man: the web pose, but no web comes out; again, a limp little string ("pfft"); climbs the wall, sticks a
 *           moment and slides down; hangs from the shelf and falls on the bed; at last a web works, and she is so
 *           surprised she falls over; a proud crouch.
 *   Superman: hands on hips, cape flowing; runs and jumps fist first, drops right back; from the bed floats a moment,
 *           flops; then a gust from the window and she really flies a loop round the room, lands proudly.
 * (Fan-made costumes, for this home only.) */
class CostumeTime(private val wish: String = "") : Activity("trying on a costume") {
    override val place = World.Place.ROOM
    private var who = 0                                // 1 Batman, 2 Spider-Man, 3 Superman
    private var phase = 0; private var at = 0f; private var step2 = 0
    private var puff = -1f; private var puffX = 0f; private var puffY = 0f
    private var webT = -1f; private var limpT = -1f; private var signal = 0f
    override fun describe() = "playing dress-up as " + listOf("", "Batman", "Spider-Man", "Superman")[who.coerceIn(0, 3)]
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        if (who == 0) {
            val pref = s.ctx.getSharedPreferences("life", 0)
            who = when { "bat" in wish -> 1; "spider" in wish -> 2; "super" in wish -> 3; else -> (pref.getInt("costume", 0) % 3) + 1 }
            pref.edit().putInt("costume", who).putInt("costumes_tried", pref.getInt("costumes_tried", 0) + 1).apply()
        }
        if (puff >= 0f) puff += dt
        val closetX = s.W * (World.CLOSET_L + World.CLOSET_R) / 2
        val e = t - at
        when (phase) {
            0 -> if (walkTo(closetX, dt, s, p, 1.3f)) { phase = 1; at = t }
            1 -> { s.world.closetOpen = (e / 0.6f).coerceIn(0f, 1f); p.turn = 0f; if (e > 0.7f) { phase = 2; at = t; s.face("curious", 2500) } }
            2 -> {                                         // rummaging: leaning in, wiggling, little hops
                p.lean = sin(t * 9f) * 8f; p.squashY = 0.95f; p.jump = abs(sin(t * 6f)) * 0.06f; p.armL = 120f + sin(t * 12f) * 20f; p.armR = 110f - sin(t * 12f) * 20f
                if (e > 2.6f) { phase = 3; at = t; puff = 0f; puffX = x; puffY = s.ground - s.r; s.sfx("poof") }
            }
            3 -> {                                         // a spin and a puff: dressed
                p.lean = (e / 0.6f).coerceIn(0f, 1f) * 360f
                if (e > 0.3f) costume = who
                if (e > 0.6f) { p.lean = 0f; phase = 4; at = t; s.face(listOf("", "determined", "excited", "proud")[who], 2000)
                    s.say(listOf("", "I'm Batman.", "Your friendly neighbourhood Buddy!", "Up, up and away!")[who], 2200) }
            }
            4 -> { s.world.closetOpen = 1f - (e / 0.6f).coerceIn(0f, 1f); if (e > 0.8f) { phase = 5; at = t; step2 = 0 } }
            5 -> if (!perform(dt, s, p, e)) { phase = 6; at = t; puff = 0f; puffX = x; puffY = (floor ?: s.ground) - s.r; s.sfx("poof") }
            6 -> { p.lean = (e / 0.6f).coerceIn(0f, 1f) * 360f; if (e > 0.3f) costume = 0
                if (e > 0.6f) { p.lean = 0f; floor = null; s.face("happy", 2000); return false } }
        }
        return t < 150f
    }

    /* the part she plays; false when done */
    private fun perform(dt: Float, s: Stage, p: Pose, e0: Float): Boolean {
        val e = t - at
        fun next() { step2++; at = t }
        when (who) {
            1 -> when (step2) {                             // Batman
                0 -> { if (walkTo(s.W * 0.86f, dt, s, p, 1.3f)) next() }
                1 -> { val k = (e / 0.8f).coerceIn(0f, 1f)      // a jump up onto her bed (her rooftop)
                    floor = s.ground + (s.H * World.BED_TOP - s.ground) * k; p.jump = sin(k * PI.toFloat()) * 0.6f; p.armL = 150f; p.armR = 150f; if (k >= 1f) next() }
                2 -> { p.squashY = 0.88f; p.squashX = 1.08f; p.armL = 20f; p.armR = 20f; if (once("bat_2")) { s.face("determined", 4000); s.say("I'm Batman.", 2500) }; if (e > 4f) next() }
                3 -> { p.armR = 155f; p.handR = Hand.FIST; signal = (e / 0.6f).coerceIn(0f, 1f); if (e > 4.5f) { signal = 0f; next() } }
                4 -> { val k = (e / 2.2f).coerceIn(0f, 1f)       // the grappling swing to the middle of the room
                    val sx = s.W * 0.86f; val ex = s.W * 0.45f
                    x = sx + (ex - sx) * k; floor = s.H * World.BED_TOP - sin(k * PI.toFloat()) * s.H * 0.12f
                    p.armR = 170f; p.armL = 90f; p.lean = sin(k * PI.toFloat() * 2) * 15f; webT = k; if (k >= 1f) { webT = -1f; next() } }
                5 -> { val k = (e / 1.6f).coerceIn(0f, 1f)       // the glide down, cape spread
                    floor = s.H * World.BED_TOP + (s.ground - s.H * World.BED_TOP) * k; p.armL = 100f; p.armR = 100f; capeOpen = 1f; if (k >= 1f) { capeOpen = 0f; floor = null; next() } }
                6 -> { p.squashY = 0.82f; p.squashX = 1.12f; p.armL = 40f; p.armR = 150f; if (once("bat_6")) s.face("smug", 2400); if (e > 2.5f) return false }
            }
            2 -> when (step2) {                             // Spider-Man
                0 -> { p.armR = 95f; p.handR = Hand.OPEN; if (once("sp_0")) s.say("Thwip!", 1000); if (e > 1.3f) { s.face("confused", 1500); next() } }
                1 -> { p.armR = 95f + sin(t * 30f) * 12f; p.handR = Hand.OPEN; if (e > 1.2f) next() }       // shaking the paw
                2 -> { p.armR = 95f; p.handR = Hand.OPEN; limpT = e; if (once("sp_2")) { s.say("pfft...", 1500); s.face("eyeroll", 1800) }; if (e > 2f) { limpT = -1f; next() } }
                3 -> if (walkTo(s.W * 0.36f, dt, s, p, 1.4f)) next()
                4 -> { val k = (e / 0.5f).coerceIn(0f, 1f); p.jump = k * 1.3f; p.armL = 170f; p.armR = 170f; if (e > 1.6f) next() }       // stuck to the wall...
                5 -> { p.jump = (1.3f - e * 0.55f).coerceAtLeast(0f); p.armL = 170f; p.armR = 170f; if (once("sp_5")) s.face("nervous", 2500)  // ...sliding down
                    if (p.jump <= 0f) { p.squashY = 0.8f; s.face("sulky", 1800); next() } }
                6 -> if (walkTo(s.W * 0.86f, dt, s, p, 1.4f)) next()
                7 -> { val k = (e / 0.5f).coerceIn(0f, 1f); p.jump = k * 1.3f; p.armL = 175f; p.armR = 175f; p.footL = 0.3f; p.footR = 0.3f   // hanging from the shelf
                    if (e > 2f) { s.face("shocked", 900); next() } }
                8 -> { val k = (e / 0.45f).coerceIn(0f, 1f); floor = s.ground + (s.H * World.BED_TOP - s.ground) * k; p.jump = 1.3f * (1 - k) * (1 - k)
                    if (k >= 1f) { p.squashY = 0.75f; s.face("dizzy", 1800); next() } }
                9 -> { if (e > 1.8f) { floor = null; next() } }
                10 -> if (walkTo(s.W * 0.5f, dt, s, p, 1.4f)) next()
                11 -> { p.armR = 165f; p.handR = Hand.OPEN; webT = (e / 0.4f).coerceIn(0f, 1f); if (once("sp_11")) s.say("THWIP!", 1000)   // it works!
                    if (e > 0.5f) { p.jump = 0.5f }; if (e > 1.1f) { webT = -1f; s.face("shocked", 1500); next() } }
                12 -> { val k = (e / 0.4f).coerceIn(0f, 1f); p.lean = 85f * k; if (e > 1.6f) next() }
                13 -> { p.lean = 85f * (1 - (e / 0.6f).coerceIn(0f, 1f)); if (e > 0.7f) { s.face("proud", 2500); next() } }
                14 -> { p.squashY = 0.8f; p.squashX = 1.12f; p.armL = 30f; p.armR = 120f; p.handR = Hand.OPEN; if (e > 2.5f) return false }
            }
            3 -> when (step2) {                             // Superman
                0 -> { p.armL = 35f; p.armR = 35f; p.bendL = 110f; p.bendR = 110f; p.handL = Hand.FIST; p.handR = Hand.FIST; capeWind = 0.6f
                    if (e > 3f) next() }
                1 -> { if (walkTo(s.W * 0.6f, dt, s, p, 2.2f)) next() }
                2 -> { val k = (e / 0.9f).coerceIn(0f, 1f); p.jump = sin(k * PI.toFloat()) * 0.7f; p.armR = 170f; p.handR = Hand.FIST; p.lean = 20f
                    if (k >= 1f) { p.squashY = 0.78f; s.face("sulky", 1500); next() } }
                3 -> { if (e > 1.2f) next() }
                4 -> if (walkTo(s.W * 0.84f, dt, s, p, 1.4f)) next()
                5 -> { val k = (e / 0.5f).coerceIn(0f, 1f); floor = s.ground + (s.H * World.BED_TOP - s.ground) * k; p.jump = sin(k * PI.toFloat()) * 0.4f; if (k >= 1f) next() }
                6 -> { val k = (e / 1.6f).coerceIn(0f, 1f)        // off the bed: a float... and a flop
                    x = s.W * 0.84f - k * s.W * 0.2f; p.armR = 170f; p.handR = Hand.FIST; p.lean = -25f
                    floor = if (k < 0.55f) s.H * World.BED_TOP - s.H * 0.05f else s.H * World.BED_TOP + (s.ground - s.H * World.BED_TOP) * ((k - 0.55f) / 0.45f)
                    if (k >= 1f) { floor = null; p.squashY = 0.75f; s.face("dizzy", 1600); next() } }
                7 -> { if (e > 1.8f) { s.face("surprised", 1200); s.say("Whoa, a gust!", 1500); next() } }
                8 -> { val k = (e / 3.6f).coerceIn(0f, 1f)        // she really flies: a loop round the room
                    val a = k * 2 * PI.toFloat()
                    x = s.W * 0.5f + cos(a + PI.toFloat()) * s.W * 0.3f
                    floor = s.H * 0.62f + sin(a) * s.H * 0.12f
                    p.lean = if (sin(a + PI.toFloat() / 2) > 0) -70f else 70f; p.armR = 175f; p.handR = Hand.FIST; p.armL = 10f; capeWind = 1f
                    if (k > 0.05f && once("sup_fly")) { s.face("starstruck", 3000); s.sfx("whoosh") }
                    if (k >= 1f) next() }
                9 -> { val k = (e / 0.6f).coerceIn(0f, 1f); floor = s.H * 0.62f + (s.ground - s.H * 0.62f) * k; p.lean = 0f
                    if (k >= 1f) { floor = null; p.squashY = 0.85f; next() } }
                10 -> { p.armL = 35f; p.armR = 35f; p.bendL = 110f; p.bendR = 110f; p.handL = Hand.FIST; p.handR = Hand.FIST; capeWind = 0.8f
                    if (once("sup_end")) { s.face("proud", 2500); s.say("Up, up and away!", 2000) }; if (e > 2.8f) return false }
            }
        }
        return true
    }

    var capeOpen = 0f; var capeWind = 0.3f

    override fun drawBack(c: Canvas, s: Stage) {
        // the bat signal on the wall above the window
        if (signal > 0.02f) {
            val cx = s.W * 0.48f; val cy = s.H * 0.07f
            fill.shader = RadialGradient(cx, cy, s.H * 0.12f, 0xCCFFF2A0.toInt(), 0x00FFF2A0, Shader.TileMode.CLAMP); fill.alpha = (255 * signal).toInt()
            c.drawCircle(cx, cy, s.H * 0.12f, fill); fill.shader = null
            fill.color = 0xFFFFE780.toInt(); fill.alpha = (200 * signal).toInt(); rect.set(cx - s.H * 0.09f, cy - s.H * 0.055f, cx + s.H * 0.09f, cy + s.H * 0.055f); c.drawOval(rect, fill)
            fill.color = 0xFF111111.toInt(); fill.alpha = (255 * signal).toInt(); bat(path, cx, cy, s.H * 0.07f); c.drawPath(path, fill)
            // the beam from her paw
            val b = s.body(); fill.color = 0x33FFF2A0; path.reset(); path.moveTo(b[0] + b[2] * 0.8f, b[1] - b[2] * 0.6f)
            path.lineTo(cx - s.H * 0.09f, cy); path.lineTo(cx + s.H * 0.09f, cy); path.close(); c.drawPath(path, fill)
            fill.alpha = 255
        }
    }

    override fun drawFront(c: Canvas, s: Stage) {
        val b = s.body(); val r = b[2]
        // the grappling line / the web: from her paw up to the curtain rail or the ceiling
        if (webT >= 0f) {
            stroke.color = if (who == 1) 0xFF333333.toInt() else 0xFFFFFFFF.toInt(); stroke.strokeWidth = r * 0.025f; stroke.alpha = 255
            val hx = b[0] + r * 0.8f; val hy = b[1] - r * 0.9f
            val tx = if (who == 1) s.W * (World.WIN_L + World.WIN_R) / 2 else b[0] + r * 0.4f
            val ty = if (who == 1) s.H * World.WIN_T - s.H * 0.035f else 0f
            val k = if (who == 2) webT else 1f
            c.drawLine(hx, hy, hx + (tx - hx) * k, hy + (ty - hy) * k, stroke)
        }
        // the limp little string
        if (limpT >= 0f) {
            val hx = b[0] + r * 1.1f; val hy = b[1] - r * 0.1f; val len = (limpT / 0.6f).coerceIn(0f, 1f) * r * 0.6f
            stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = r * 0.02f
            path.reset(); path.moveTo(hx, hy); path.quadTo(hx + r * 0.15f, hy + len * 0.3f, hx + r * 0.05f, hy + len); c.drawPath(path, stroke)
        }
        // the sparkle puff when she changes
        if (puff in 0f..0.8f) {
            val k = puff / 0.8f
            for (i in 0 until 14) {
                val a = i * 2 * PI.toFloat() / 14
                fill.color = listOf(0xFFFFE066.toInt(), 0xFFFFFFFF.toInt(), 0xFFFF8FB8.toInt(), 0xFF9BE7FF.toInt())[i % 4]
                fill.alpha = (255 * (1 - k)).toInt()
                c.drawCircle(puffX + cos(a) * r * (0.4f + 1.2f * k), puffY + sin(a) * r * (0.4f + 1.2f * k), r * 0.07f * (1 - k * 0.5f), fill)
            }
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = (160 * (1 - k)).toInt(); c.drawCircle(puffX, puffY, r * (0.6f + 0.8f * k), fill)
            fill.alpha = 255
        }
    }

    override fun stop() { super.stop(); costume = 0 }

    private fun bat(p: Path, x: Float, y: Float, s: Float) {
        p.reset(); p.moveTo(x, y - s * 0.12f)
        p.lineTo(x - s * 0.08f, y - s * 0.3f); p.lineTo(x - s * 0.12f, y - s * 0.12f)
        p.quadTo(x - s * 0.5f, y - s * 0.45f, x - s, y - s * 0.1f)
        p.quadTo(x - s * 0.75f, y + s * 0.0f, x - s * 0.6f, y + s * 0.25f)
        p.quadTo(x - s * 0.4f, y + s * 0.05f, x - s * 0.2f, y + s * 0.3f)
        p.lineTo(x, y + s * 0.15f)
        p.lineTo(x + s * 0.2f, y + s * 0.3f)
        p.quadTo(x + s * 0.4f, y + s * 0.05f, x + s * 0.6f, y + s * 0.25f)
        p.quadTo(x + s * 0.75f, y + s * 0.0f, x + s, y - s * 0.1f)
        p.quadTo(x + s * 0.5f, y - s * 0.45f, x + s * 0.12f, y - s * 0.12f)
        p.lineTo(x + s * 0.08f, y - s * 0.3f); p.close()
    }
}
