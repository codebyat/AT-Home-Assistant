package dev.at.robot

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/* What the stage gives an activity each frame: the screen, the ground, her size, and ways to change her face or say
 * a word in her bubble. */
interface Stage {
    val W: Float; val H: Float; val ground: Float; val r: Float
    val ctx: Context
    fun face(name: String, ms: Long = 0)
    fun say(text: String, ms: Long = 1800)
    fun sky(): Scene.Sky
    val world: World                                 // the yard and the room (doors, closet, TV)
    var place: World.Place                           // where she is now
    var iris: Float                                  // the round wipe between places: 1 open .. 0 closed
    fun body(): FloatArray                           // her centre x, y and radius as drawn last
    fun pawL(): FloatArray = body()                  // left paw: x, y, angleDeg
    fun pawR(): FloatArray = body()                  // right paw: x, y, angleDeg
    fun footL(): FloatArray = body()                 // left foot: x, y
    fun footR(): FloatArray = body()                 // right foot: x, y
    fun antenna(): FloatArray = body()               // antenna orb: x, y
    fun sfx(name: String) = Sfx.play(name)
}

/* One keyframed body pose in a timed clip, smoothly eased into the next. */
data class KeyPose(
    val t: Float,
    val armL: Float = 8f, val armR: Float = 8f,
    val bendL: Float = 15f, val bendR: Float = 15f,
    val footL: Float = 0f, val footR: Float = 0f,
    val lean: Float = 0f, val jump: Float = 0f, val turn: Float = 0f,
    val squashX: Float = 1f, val squashY: Float = 1f,
)

fun sampleClip(keys: List<KeyPose>, time: Float, p: Pose) {
    if (keys.isEmpty()) return
    val t = time.coerceIn(keys.first().t, keys.last().t)
    val idx = keys.indexOfLast { it.t <= t }.coerceIn(0, keys.lastIndex)
    val a = keys[idx]
    val b = keys[min(idx + 1, keys.lastIndex)]
    val span = (b.t - a.t).coerceAtLeast(0.001f)
    val u = ((t - a.t) / span).coerceIn(0f, 1f)
    val e = u * u * (3f - 2f * u)
    fun lerp(v0: Float, v1: Float) = v0 + (v1 - v0) * e
    p.armL = lerp(a.armL, b.armL); p.armR = lerp(a.armR, b.armR)
    p.bendL = lerp(a.bendL, b.bendL); p.bendR = lerp(a.bendR, b.bendR)
    p.footL = lerp(a.footL, b.footL); p.footR = lerp(a.footR, b.footR)
    p.lean = lerp(a.lean, b.lean); p.jump = lerp(a.jump, b.jump); p.turn = lerp(a.turn, b.turn)
    p.squashX = lerp(a.squashX, b.squashX); p.squashY = lerp(a.squashY, b.squashY)
}

/* Something she does by herself while nobody needs her. step() moves her (x, pose) and its props; false when it is
 * over. stop(): someone came; she leaves it quickly (props fade). */
abstract class Activity(val name: String) {
    open val id: String get() = resolve(name) ?: name
    var t = 0f; protected set
    var x = 0f                                     // where she is (screen x)
    var fade = 0f; protected set                    // props: 0 gone .. 1 there
    protected var leaving = false
    private val fired = HashSet<String>()
    protected fun once(key: String): Boolean = fired.add(key)
    protected val rnd = Random(System.nanoTime())
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    protected val rect = RectF(); protected val path = Path(); protected val path2 = Path()
    open val place = World.Place.YARD                 // where it happens (she goes there first)
    open var floor: Float? = null                     // what she stands on (screen y; null: the ground)
    open var costume = 0                              // 0 none, 1 Batman, 2 Spider-Man, 3 Superman
    open var lyingDir = -1f                           // lying back: -1 head to the left, 1 to the right
    open val lyingAngle = 65f                         // how far (88: on her side, in bed)
    open val smaller = 0f                             // 0..1: she is drawn this much smaller (in bed)

    fun update(dt: Float, s: Stage, p: Pose): Boolean {
        t += dt
        fade = (fade + dt * (if (leaving) -2.5f else 2f)).coerceIn(0f, 1f)
        if (leaving) { p.reset(); return fade > 0f }
        return step(dt, s, p)
    }
    protected abstract fun step(dt: Float, s: Stage, p: Pose): Boolean
    open fun drawBack(c: Canvas, s: Stage) {}           // behind her
    open fun drawFront(c: Canvas, s: Stage) {}          // in front of her
    open fun onTap(tx: Float, ty: Float, s: Stage): Boolean = false
    open fun stop() { leaving = true }
    val done get() = leaving && fade <= 0f
    /* a word about it for Gemini ("what are you doing?") */
    open fun describe(): String = name

    // walking: she hops from foot to foot towards tx; returns true when there
    protected fun walkTo(tx: Float, dt: Float, s: Stage, p: Pose, speed: Float = 0.9f): Boolean {
        val d = tx - x
        if (abs(d) < s.r * 0.05f) { p.footL = 0f; p.footR = 0f; return true }
        val v = s.r * speed
        x += d.coerceIn(-v * dt, v * dt)
        val ph = t * 9f
        p.jump = abs(sin(ph)) * 0.08f
        p.footL = max(0f, sin(ph)) * 0.25f; p.footR = max(0f, -sin(ph)) * 0.25f
        p.lean = if (d > 0) 5f else -5f
        p.turn = if (d > 0) 0.6f else -0.6f
        p.armL = 15f + sin(ph) * 12f; p.armR = 15f - sin(ph) * 12f
        return false
    }

    protected fun breathe(p: Pose, t: Float, slow: Float = 1f) {
        val b = sin(t * 1.8f / slow) * 0.012f
        p.squashX = 1f - b; p.squashY = 1f + b
    }

    companion object {
        /* the next thing to do, for the hour and how she feels (avoids repeating recent activities) */
        fun pick(energy: Float, recent: List<String> = emptyList()): Activity =
            byName(pickKey(energy, recent, Calendar.getInstance().get(Calendar.HOUR_OF_DAY), Bus.weatherWind >= 20))!!

        internal fun pickKey(
            energy: Float,
            recent: List<String> = emptyList(),
            hour: Int = 12,
            windy: Boolean = false,
        ): String {
            val recentKeys = recent.map { resolve(it) ?: it }
            if (hour >= 23 || hour < 6) return "sleep"
            if (energy < 0.25f && recentKeys.lastOrNull() != "sleep") return "sleep"
            val base = when {
                hour < 9 -> listOf("exercise" to 3, "gardening" to 3, "snack" to 2, "butterfly" to 2)
                hour < 12 -> listOf("gardening" to 2, "painting" to 2, "football" to 3, "bubbles" to 2, "fishing" to 2)
                hour < 14 -> listOf("snack" to 3, "reading" to 2, "blocks" to 2, "bubbles" to 1, "painting" to 1)
                hour < 16 -> listOf("sleep" to 2, "reading" to 2, "tv" to 2, "painting" to 2, "fishing" to 2)
                hour < 19 -> listOf("football" to 3, "fishing" to 3, "kite" to (if (windy) 5 else 2), "costume" to 2, "blocks" to 2, "bubbles" to 1)
                hour < 21 -> listOf("tv" to 3, "reading" to 2, "snack" to 2, "costume" to 2, "painting" to 1)
                else -> listOf("stars" to 3, "reading" to 2, "tv" to 2, "costume" to 1, "blocks" to 1)
            }
            val recentSet = recentKeys.toSet()
            val choices = base.filter { it.first !in recentSet }
                .ifEmpty { base.filter { it.first != recentKeys.lastOrNull() } }
                .ifEmpty { base }
            val total = choices.sumOf { it.second }
            var r = Random.nextInt(total)
            return choices.first { r -= it.second; r < 0 }.first
        }
        fun resolve(n: String): String? {
            val q = n.lowercase().trim().replace('-', ' ').replace('_', ' ')
            return when {
                q.contains("sleep") || q.contains("nap") || q.contains("bed") -> "sleep"
                q.contains("football") || q.contains("soccer") || q.contains("ball") -> "football"
                q.contains("fish") -> "fishing"
                q.contains("read") || q.contains("book") -> "reading"
                q.contains("bubble") -> "bubbles"
                q.contains("butterfly") -> "butterfly"
                q.contains("star") || q.contains("telescope") -> "stars"
                q.contains("exercise") || q.contains("workout") || q.contains("yoga") -> "exercise"
                q.contains("garden") || q.contains("plant") || q.contains("water") -> "gardening"
                q.contains("paint") || q.contains("draw") || q.contains("easel") -> "painting"
                q.contains("kite") -> "kite"
                q.contains("snack") || q.contains("cookie") || q.contains("eat") -> "snack"
                q.contains("block") || q.contains("tower") -> "blocks"
                q == "tv" || q.contains("tv") || q.contains("television") || q.contains("cartoon") -> "tv"
                q.contains("spider") -> "spiderman"
                q.contains("bat") -> "batman"
                q.contains("super") -> "superman"
                q.contains("costume") || q.contains("dress") || q.contains("suit") -> "costume"
                else -> null
            }
        }
        fun byName(n: String): Activity? = when (val key = resolve(n)) {
            "sleep" -> Sleep()
            "football" -> Football()
            "fishing" -> Fishing()
            "reading" -> Reading()
            "bubbles" -> Bubbles()
            "butterfly" -> Butterfly()
            "stars" -> Stars()
            "exercise" -> Exercise()
            "gardening" -> Gardening()
            "painting" -> Painting()
            "kite" -> Kite()
            "snack" -> Snack()
            "blocks" -> Blocks()
            "tv" -> TvTime()
            "spiderman", "batman", "superman", "costume" -> CostumeTime(key)
            else -> null
        }
        val NAMES = listOf("spiderman", "batman", "superman", "costume", "sleep", "football", "fishing", "reading", "bubbles", "butterfly", "stars", "exercise", "gardening", "painting", "kite", "snack", "blocks", "tv")
    }
}

// ================================================================== sleeping

class Sleep : Activity("sleeping") {
    override val place = World.Place.ROOM
    override var lyingDir = 1f                                     // her head on the pillow at the bed's right end
    override val lyingAngle = 48f                                  // tilted comfortably onto the pillow & mattress
    override val smaller get() = if (phase >= 2) 0.36f else 0f
    private var phase = 0; private var until = 0f
    private val zs = FloatArray(3) { it / 3f }
    private var turnAt = 0f
    override fun describe() = "sleeping in my bed"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val bedX = s.W * 0.865f
        val bedRest = s.H * World.BED_TOP + s.r * 0.68f            // rests squarely on top of the mattress
        when (phase) {
            0 -> { if (walkTo(s.W * World.BED_L - s.r * 0.8f, dt, s, p, 1.2f)) { phase = 1; until = t + 1.8f; s.face("yawn", 1800) } }
            1 -> { p.armL = -150f; p.armR = 20f; if (t > until) { phase = 2; until = t + 0.7f } }        // a yawn, rubbing an eye
            2 -> {                                                                                      // a hop onto the mattress
                val k = 1 - ((until - t) / 0.7f).coerceIn(0f, 1f)
                x = (s.W * World.BED_L - s.r * 0.8f) + (bedX - (s.W * World.BED_L - s.r * 0.8f)) * k
                floor = s.ground + (bedRest - s.ground) * k
                p.jump = sin(k * PI.toFloat()) * 0.5f; p.armL = 120f; p.armR = 120f
                p.shadow = 1f - k
                if (t > until) { phase = 3; until = t + 1.2f; floor = bedRest }
            }
            3 -> { p.lying = ((1.2f - (until - t)) / 1.2f).coerceIn(0f, 1f); p.shadow = 0f; if (t > until) { phase = 4; s.face("sleeping", 600_000); turnAt = t + 25f } }
            4 -> {
                p.lying = 1f; p.shadow = 0f; breathe(p, t, 2.4f); p.armL = -25f; p.armR = -35f
                if (t > turnAt) { turnAt = t + 20f + rnd.nextFloat() * 25f; p.lean = 2f }      // she shifts a little now and then
            }
        }
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return (h >= 23 || h < 6) || t < 240f                                                   // a day nap: 4 minutes
    }
    override fun drawFront(c: Canvas, s: Stage) {
        if (phase < 4 || fade < 0.05f) return
        val a = (fade * 255).toInt()
        val b = s.body(); val cx = b[0]; val cy = b[1]; val r = b[2]
        val matTop = s.H * World.BED_TOP
        val matBot = s.H * 0.845f
        // Blanket covers neatly from the foot of the mattress up to her chin, leaving both closed eyes & pillow clearly visible
        val breath = sin(t * 1.8f / 2.4f) * r * 0.02f
        val left = s.W * World.BED_L
        val neckX = minOf(s.W * (World.BED_R - 0.055f), cx + r * 0.28f)
        val crestY = maxOf(matTop - r * 0.24f, cy + r * 0.05f) - breath
        path.reset()
        path.moveTo(left, matTop + s.H * 0.004f)
        path.quadTo(cx - r * 0.8f, matTop - r * 0.04f, cx - r * 0.22f, crestY)
        path.quadTo(cx + r * 0.12f, crestY - r * 0.02f, neckX, matTop + s.H * 0.01f)
        path.quadTo(neckX + r * 0.15f, (matTop + matBot) * 0.5f, neckX - r * 0.05f, matBot)
        path.lineTo(left, matBot)
        path.close()
        fill.shader = LinearGradient(0f, crestY, 0f, matBot, 0xFF8E9CF0.toInt(), 0xFF5A63C4.toInt(), Shader.TileMode.CLAMP); fill.alpha = a
        c.drawPath(path, fill); fill.shader = null
        // quilting: soft diagonal stitch lines and hearts clipped cleanly to the mattress blanket
        c.save(); c.clipPath(path)
        stroke.color = 0xFFB4BEFF.toInt(); stroke.alpha = (a * 0.55f).toInt(); stroke.strokeWidth = r * 0.025f
        var qx = left + r * 0.28f; while (qx < neckX + r * 0.2f) { c.drawLine(qx, crestY - r * 0.15f, qx - r * 0.12f, matBot, stroke); qx += r * 0.42f }
        fill.color = 0xFFFFB3C8.toInt(); fill.alpha = (a * 0.8f).toInt()
        for (k in 0..1) { val hx = left + (neckX - left) * (0.35f + k * 0.35f); val hy = (crestY + matBot) * 0.52f; c.drawCircle(hx - r * 0.04f, hy, r * 0.04f, fill); c.drawCircle(hx + r * 0.04f, hy, r * 0.04f, fill)
            path2.reset(); path2.moveTo(hx - r * 0.08f, hy + r * 0.01f); path2.lineTo(hx + r * 0.08f, hy + r * 0.01f); path2.lineTo(hx, hy + r * 0.09f); path2.close(); c.drawPath(path2, fill) }
        c.restore()
        // neat folded white hem along the top edge near her chin
        stroke.color = 0xFFE6EBFF.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.065f
        path2.reset(); path2.moveTo(cx - r * 0.3f, crestY + r * 0.02f); path2.quadTo(cx + r * 0.12f, crestY - r * 0.02f, neckX, matTop + s.H * 0.01f); c.drawPath(path2, stroke)
        // Zzz drifting up gently from her head on the pillow
        for (i in zs.indices) {
            val ph = ((t * 0.25f + zs[i]) % 1f)
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = (a * (1 - ph)).toInt(); fill.textSize = r * (0.24f + 0.14f * i); fill.typeface = android.graphics.Typeface.DEFAULT_BOLD
            c.drawText("z", minOf(s.W * 0.96f, cx + r * 0.65f + ph * r * 0.25f + i * r * 0.08f), cy - r * 0.55f - ph * r * 1.15f, fill)
        }
        fill.alpha = 255
    }
}

// ================================================================== football

class Football : Activity("playing football") {
    private var bx = 0f; private var by = 0f; private var vx = 0f; private var vy = 0f; private var spin = 0f
    private var state = 0; private var wait = 0f; private var keepies = 0
    private var goals = 0; private var kicks = 0
    private var net = 0f
    private var goalX = 0f
    companion object {
        private val KICK_CLIP = listOf(
            KeyPose(0.00f, armL = 25f, armR = 20f, footR = 0.05f, lean = 2f, turn = 0.4f),
            KeyPose(0.14f, armL = 55f, armR = -10f, footR = 0.18f, lean = -4f, turn = 0.5f),
            KeyPose(0.30f, armL = 45f, armR = 48f, footR = 0.72f, lean = -10f, jump = 0.08f, turn = 0.6f),
            KeyPose(0.42f, armL = 30f, armR = 25f, footR = 0.2f, lean = 0f, turn = 0.5f),
        )
    }
    override fun describe() = "playing football by myself ($goals goals so far today)"
    override fun onTap(tx: Float, ty: Float, s: Stage): Boolean {
        if (hypot(tx - bx, ty - by) < s.r * 0.48f) {
            vx = s.W * 0.65f; vy = -s.H * 0.62f; state = 2; s.sfx("pop"); s.face("excited", 1200)
            return true
        }
        return false
    }
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r; val br = r * 0.2f
        goalX = s.W * 0.88f
        if (once("init")) { x = s.W * 0.4f; bx = s.W * 0.55f; by = s.ground - br; goals = s.ctx.getSharedPreferences("life", 0).getInt("goals", 0) }
        // the ball: gravity, bounces, friction on the ground
        vy += s.H * 2.4f * dt
        bx += vx * dt; by += vy * dt
        if (by > s.ground - br) { by = s.ground - br; vy = -vy * 0.45f; vx *= 0.85f; if (abs(vy) < s.H * 0.05f) vy = 0f }
        if (by >= s.ground - br - 1) vx *= (1 - 1.2f * dt)
        spin += vx * dt / br
        if (bx < br) { bx = br; vx = abs(vx) * 0.5f }
        // the goal: in under the bar is a goal, the post bounces it back
        val barY = s.ground - r * 1.3f
        if (bx > goalX && state == 2) {
            if (by > barY) { state = 3; wait = 2.6f; goals++; net = 1f; s.sfx("cheer"); s.face("party", 2600); s.say(listOf("GOAL!", "Goooal!", "Yesss!", "What a shot!").random(rnd), 2200)
                s.ctx.getSharedPreferences("life", 0).edit().putInt("goals", goals).apply() }
            else { state = 4; wait = 1.8f; vx = -abs(vx) * 0.5f; s.face(listOf("sad", "eyeroll", "surprised").random(rnd), 1600); s.say(listOf("Aww!", "So close!", "Oops!").random(rnd)) }
        }
        if (bx > s.W - br) { bx = s.W - br; vx = -abs(vx) * 0.4f }
        net = max(0f, net - dt * 0.8f)
        when (state) {
            0 -> {                                                   // run to just behind the ball
                val there = walkTo(bx - r * 0.95f, dt, s, p, 1.6f)
                p.lookX = 0.6f; p.lookY = 0.4f
                if (there && abs(vx) < s.W * 0.05f && by >= s.ground - br - 2) {
                    if (bx < goalX - s.W * 0.35f && rnd.nextFloat() < 0.28f) { state = 5; keepies = 0; wait = 0.35f; vy = -s.H * 0.55f; vx = s.W * 0.05f; s.sfx("pop"); s.face("excited", 1600) }
                    else { state = 1; wait = 0.42f }
                }
            }
            1 -> {                                                   // the kick clip
                wait -= dt; sampleClip(KICK_CLIP, 0.42f - wait, p)
                if (wait <= 0.12f && abs(vx) < s.W * 0.05f) {
                    kicks++; s.sfx("pop")
                    val fr = s.footR(); if (fr[0] > 1f) { bx = max(bx, fr[0] + br * 0.4f) }
                    val power = 0.55f + rnd.nextFloat() * 0.6f
                    vx = s.W * 0.9f * power; vy = -s.H * (0.4f + rnd.nextFloat() * 0.9f)
                    state = if (bx < goalX - s.W * 0.42f) 0 else 2               // far from the goal: a dribble first
                    if (state == 0) { vx *= 0.45f; vy *= 0.3f }
                    s.face("determined", 900)
                }
                if (wait <= 0f) state = 0
            }
            2 -> { walkTo(min(bx - r, goalX - r * 1.6f), dt, s, p, 1.2f); p.lookX = 0.8f; if (abs(vx) < 5f && bx < goalX) state = 0 }
            3 -> { wait -= dt; p.armL = 165f + sin(t * 14f) * 12f; p.armR = 165f - sin(t * 14f) * 12f; p.jump = abs(sin(t * 7f)) * 0.3f
                if (wait <= 0) { bx = s.W * 0.25f; by = s.ground - r * 2.5f; vx = s.W * 0.05f; vy = 0f; state = 0 } }
            4 -> { wait -= dt; p.armR = -120f; p.handR = Hand.MITTEN; if (wait <= 0) state = 0 }
            5 -> {                                                   // keepy-uppy: juggling off her feet
                walkTo(bx - r * 0.35f, dt, s, p, 1.1f)
                p.lookX = ((bx - x) / (r * 2f)).coerceIn(-0.8f, 0.8f); p.lookY = ((by - (s.ground - r)) / (r * 2f)).coerceIn(-0.9f, 0.5f)
                p.armL = 45f; p.armR = 45f
                if (vy > 0f && by > s.ground - r * 0.55f) {
                    keepies++; s.sfx("pop")
                    if (keepies % 2 == 1) p.footR = 0.5f else p.footL = 0.5f
                    vy = -s.H * (0.48f + rnd.nextFloat() * 0.12f); vx = (x + r * 0.45f - bx) * 1.2f
                    if (keepies >= 3) { state = 1; wait = 0.42f; s.say("Keepy-uppy!", 1200) }
                } else if (by >= s.ground - br - 2 && vy == 0f) state = 0
            }
        }
        if (state != 0 && state != 2 && state != 5) breathe(p, t)
        return t < 75f || state == 3
    }
    override fun drawBack(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r; val gx = s.W * 0.88f; val top = s.ground - r * 1.3f; val depth = r * 0.5f
        // the net (shaking after a goal), then the posts
        stroke.color = 0xFFFFFFFF.toInt(); stroke.alpha = a / 3; stroke.strokeWidth = r * 0.015f
        val shake = sin(t * 40f) * net * r * 0.05f
        for (k in 0..6) { val y = top + k * (s.ground - top) / 6; c.drawLine(gx, y, gx + depth + shake, y + r * 0.05f, stroke) }
        for (k in 0..4) { val xx = gx + k * depth / 4 + shake * k / 4; c.drawLine(xx, top + k * r * 0.03f, xx, s.ground, stroke) }
        stroke.alpha = a; stroke.color = 0xFFF4F4F4.toInt(); stroke.strokeWidth = r * 0.06f
        c.drawLine(gx, s.ground, gx, top, stroke); c.drawLine(gx, top, gx + depth, top + r * 0.12f, stroke)
        c.drawLine(gx + depth, top + r * 0.12f, gx + depth, s.ground, stroke)
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val br = s.r * 0.2f
        // the ball's shadow, then the ball: white with black patches that turn as it rolls
        fill.color = 0x44000000; fill.alpha = (0x44 * fade).toInt(); val sh = br * (1f - min(1f, (s.ground - br - by) / (s.H * 0.4f)) * 0.6f)
        rect.set(bx - sh, s.ground - br * 0.12f, bx + sh, s.ground + br * 0.12f); c.drawOval(rect, fill)
        fill.color = 0xFFFFFFFF.toInt(); fill.alpha = a; c.drawCircle(bx, by, br, fill)
        fill.color = 0xFF222222.toInt(); fill.alpha = a
        for (k in 0..4) { val ang = spin + k * 2 * PI.toFloat() / 5; val px = bx + cos(ang) * br * 0.62f; val py = by + sin(ang) * br * 0.62f
            if (cos(ang - PI.toFloat() / 4) > -0.3f) c.drawCircle(px, py, br * 0.2f, fill) }
        c.drawCircle(bx, by, br * 0.24f, fill)
        stroke.color = 0xFF999999.toInt(); stroke.alpha = a; stroke.strokeWidth = br * 0.08f; c.drawCircle(bx, by, br, stroke)
        fill.alpha = 255
    }
}

// ================================================================== fishing

class Fishing : Activity("fishing") {
    private var state = 0; private var wait = 0f
    private var bobX = 0f; private var bobY = 0f
    private var catchT = -1f; private var caught = 0; private var kind = 0   // 0 fish 1 big fish 2 boot 3 nothing
    private var ripples = FloatArray(3) { -1f }
    private var total = 0
    private val colours = intArrayOf(0xFFFF9A3C.toInt(), 0xFF5CC8FF.toInt(), 0xFFFFD84C.toInt(), 0xFFFF6FB5.toInt())
    private var fishColour = 0
    companion object {
        private val CAST_CLIP = listOf(
            KeyPose(0.0f, armL = -40f, armR = 155f, bendL = 30f, bendR = 15f, lean = -6f),
            KeyPose(0.6f, armL = -50f, armR = 135f, bendL = 30f, bendR = 20f, lean = -4f),
            KeyPose(1.0f, armL = -55f, armR = 62f, bendL = 30f, bendR = 25f, lean = 4f),
            KeyPose(1.2f, armL = -55f, armR = 55f, bendL = 30f, bendR = 25f, lean = 0f),
        )
        private val REEL_CLIP = listOf(
            KeyPose(0.0f, armL = 35f, armR = 95f, bendL = 35f, bendR = 25f, lean = -6f),
            KeyPose(0.4f, armL = 65f, armR = 128f, bendL = 40f, bendR = 30f, lean = -12f),
            KeyPose(0.8f, armL = 55f, armR = 115f, bendL = 35f, bendR = 28f, lean = -8f),
        )
    }
    override fun describe() = "fishing ($caught caught this time, $total in all)"
    override fun onTap(tx: Float, ty: Float, s: Stage): Boolean {
        val r = s.r; val bkX = x - r * 1.35f; val bkY = s.ground - r * 0.25f
        if (hypot(tx - bkX, ty - bkY) < r * 0.5f) {
            s.sfx("pop"); s.face("joy", 1800)
            s.say(if (caught == 0) "$total fish in my bucket!" else "Caught $caught today ($total total)!", 2200)
            return true
        }
        if (state == 1 && hypot(tx - bobX, ty - bobY) < r * 0.7f) {
            wait = 0.02f; s.sfx("splash"); return true
        }
        return false
    }
    private fun water(s: Stage) = s.W * 0.5f
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) { x = s.W * 0.3f; total = s.ctx.getSharedPreferences("life", 0).getInt("fish", 0) }
        // sitting on the bank: legs out in front, both paws on the rod
        p.sit = 1f
        p.armL = -55f; p.armR = 55f; p.bendL = 30f; p.bendR = 25f; p.handL = Hand.FIST; p.handR = Hand.FIST
        val waterY = s.ground - r * 0.05f
        when (state) {
            0 -> { // cast: clip swings the rod forward, float arcs into the pond
                if (wait <= 0f) wait = 1.2f
                wait -= dt; val k = 1 - (wait / 1.2f).coerceIn(0f, 1f)
                sampleClip(CAST_CLIP, k * 1.2f, p)
                val tx = s.W * 0.72f
                bobX = x + r * 2f + (tx - x - r * 2f) * k; bobY = waterY - sin(k * PI.toFloat()) * r * 1.4f
                if (wait <= 0f) { state = 1; wait = 5f + rnd.nextFloat() * 14f; ripple(0f); s.sfx("splash") }
            }
            1 -> { // waiting: float bobs, she watches it and swings her feet
                wait -= dt; bobY = waterY + sin(t * 2.4f) * r * 0.03f
                p.footL = max(0f, sin(t * 2.5f)) * 0.08f; p.footR = max(0f, -sin(t * 2.5f)) * 0.08f
                p.lookX = 0.8f; p.lookY = 0.35f; breathe(p, t)
                if (rnd.nextFloat() < dt / 12f) s.face(listOf("content", "sleepy", "curious", "humming").random(rnd), 2500)
                if (wait <= 0f) { state = 2; wait = 1.3f; s.face("surprised", 1200); ripple(0f) }
            }
            2 -> { // a bite: the float dips
                wait -= dt; bobY = waterY + r * 0.12f + sin(t * 30f) * r * 0.05f
                p.lean = -4f; p.armR = 72f + sin(t * 25f) * 8f
                if (rnd.nextFloat() < dt * 3) ripple(0f)
                if (wait <= 0f) { state = 3; wait = 0.8f; kind = listOf(0, 0, 0, 1, 2, 3).random(rnd); fishColour = colours.random(rnd) }
            }
            3 -> { // reel in: clip pulls back, the rod bends
                wait -= dt; sampleClip(REEL_CLIP, 0.8f - wait, p)
                bobX += (x + r * 1.6f - bobX) * dt * 2.5f
                if (wait <= 0f) { state = 4; catchT = 0f
                    when (kind) {
                        0, 1 -> { caught++; total++; s.ctx.getSharedPreferences("life", 0).edit().putInt("fish", total).apply()
                            s.face(if (kind == 1) "starstruck" else "joy", 2600); s.say(if (kind == 1) "A big one!" else listOf("Got one!", "Yay, a fish!", "Gotcha!").random(rnd)) }
                        2 -> { s.face("eyeroll", 2400); s.say("...a boot?!") }
                        else -> { s.face("sad", 1800); s.say("It got away!") }
                    }
                }
            }
            4 -> { // holds the fish up proudly in her paw (0..1.1s), then tosses it into her bucket (1.1..2.6s)
                catchT += dt
                if (catchT < 1.1f && kind <= 1) { p.armR = 128f; p.armL = 35f; p.lean = 2f; p.lookX = 0.4f; p.lookY = -0.3f }
                else { p.armR = 150f; p.lean = -4f }
                if (kind <= 1) { p.jump = abs(sin(catchT * 8f)) * 0.14f }
                if (catchT > 2.7f) { state = if (t > 70f) 9 else 0; wait = 0f }
            }
            9 -> return false
        }
        for (i in ripples.indices) if (ripples[i] >= 0f) { ripples[i] += dt; if (ripples[i] > 1.6f) ripples[i] = -1f }
        return t < 110f
    }
    private fun ripple(at: Float) { val i = ripples.indexOfFirst { it < 0f }; if (i >= 0) ripples[i] = at }

    override fun drawBack(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r; val wx = water(s)
        // the pond: from the middle to the right, over the ground
        fill.shader = LinearGradient(0f, s.ground - r * 0.2f, 0f, s.H, 0xFF3F8FD8.toInt(), 0xFF1F4E8C.toInt(), Shader.TileMode.CLAMP); fill.alpha = a
        path.reset(); path.moveTo(wx, s.H); path.quadTo(wx - r * 0.3f, s.ground - r * 0.1f, wx + r * 0.8f, s.ground - r * 0.12f)
        path.lineTo(s.W, s.ground - r * 0.12f); path.lineTo(s.W, s.H); path.close(); c.drawPath(path, fill); fill.shader = null
        stroke.color = 0xFFBFE4FF.toInt(); stroke.alpha = a / 3; stroke.strokeWidth = r * 0.02f
        for (k in 0..3) { val yy = s.ground + k * r * 0.12f; val xx = wx + r * (1f + k * 0.7f) + sin(t * 0.8f + k) * r * 0.2f; c.drawLine(xx, yy, xx + r * 0.5f, yy, stroke) }
        // the bucket beside her
        val bkX = x - r * 1.35f; val bkY = s.ground
        fill.color = 0xFF8C9AA8.toInt(); fill.alpha = a
        path.reset(); path.moveTo(bkX - r * 0.28f, bkY - r * 0.45f); path.lineTo(bkX + r * 0.28f, bkY - r * 0.45f); path.lineTo(bkX + r * 0.22f, bkY); path.lineTo(bkX - r * 0.22f, bkY); path.close()
        c.drawPath(path, fill)
        fill.color = 0xFF6C7A88.toInt(); fill.alpha = a; rect.set(bkX - r * 0.28f, bkY - r * 0.5f, bkX + r * 0.28f, bkY - r * 0.4f); c.drawOval(rect, fill)
        // fish tails peeking out, one per catch (up to four)
        for (i in 0 until min(caught, 4)) { fill.color = colours[i % colours.size]; fill.alpha = a
            val fx = bkX - r * 0.15f + i * r * 0.1f; c.drawCircle(fx, bkY - r * 0.52f, r * 0.05f, fill) }
        fill.alpha = 255
    }

    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r
        // the rod: anchored directly to her right paw, curving up and out, line down to float
        val pr = s.pawR()
        val hx = if (pr[0] > 1f) pr[0] else x + r * 0.95f
        val hy = if (pr[1] > 1f) pr[1] else s.ground - r * 0.85f
        val swing = if (state == 0) (1f - (wait / 1.2f).coerceIn(0f, 1f)) else 1f
        val bend = if (state == 3) r * 0.28f else if (state == 2) r * 0.14f else 0f
        val tipX = hx + r * (1.25f + 0.35f * swing); val tipY = hy - r * (1.25f - 0.15f * (1f - swing)) + bend
        stroke.color = 0xFF8A5A2E.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.05f
        path.reset(); path.moveTo(hx, hy); path.quadTo(hx + r * 0.8f, hy - r * 0.9f + bend * 0.5f, tipX, tipY); c.drawPath(path, stroke)
        stroke.color = 0xEEFFFFFF.toInt(); stroke.alpha = (a * 0.7f).toInt(); stroke.strokeWidth = r * 0.012f
        if (state <= 3) { path.reset(); path.moveTo(tipX, tipY); path.quadTo((tipX + bobX) / 2, max(tipY, bobY) + r * 0.2f, bobX, bobY); c.drawPath(path, stroke) }
        // the float: red and white
        if (state <= 3) { fill.color = 0xFFFFFFFF.toInt(); fill.alpha = a; c.drawCircle(bobX, bobY, r * 0.07f, fill)
            fill.color = 0xFFFF4F4F.toInt(); fill.alpha = a; rect.set(bobX - r * 0.07f, bobY - r * 0.07f, bobX + r * 0.07f, bobY + r * 0.07f); c.drawArc(rect, 180f, 180f, true, fill) }
        // ripples
        stroke.color = 0xFFDFF3FF.toInt(); stroke.strokeWidth = r * 0.015f
        for (rp in ripples) if (rp >= 0f) { stroke.alpha = (a * (1 - rp / 1.6f) * 0.8f).toInt(); val rr = r * (0.1f + rp * 0.35f)
            rect.set(bobX - rr, bobY - rr * 0.25f, bobX + rr, bobY + rr * 0.25f); c.drawOval(rect, stroke) }
        // held fish wiggling in her paw, then flying in an arc into the bucket
        if (state == 4 && kind != 3) {
            val holdTime = if (kind <= 1) 1.1f else 0f
            val k = ((catchT - holdTime) / 1.4f).coerceIn(0f, 1f)
            val fx: Float; val fy: Float; val rot: Float
            if (catchT < holdTime && kind <= 1) {
                fx = hx + r * 0.08f; fy = hy - r * 0.14f; rot = sin(catchT * 18f) * 14f - 90f
            } else {
                val sx = if (kind <= 1) hx else bobX; val ex = x - r * 1.35f
                fx = sx + (ex - sx) * k; fy = (if (kind <= 1) hy else s.ground - r * 0.2f) - sin(k * PI.toFloat()) * r * 2.1f
                rot = k * 540f
            }
            if (k < 1f) {
                c.save(); c.rotate(rot, fx, fy)
                if (kind == 2) { fill.color = 0xFF6B4A2E.toInt(); fill.alpha = a; rect.set(fx - r * 0.12f, fy - r * 0.18f, fx + r * 0.05f, fy + r * 0.08f); c.drawRect(rect, fill)
                    rect.set(fx - r * 0.12f, fy, fx + r * 0.2f, fy + r * 0.1f); c.drawRoundRect(rect, r * 0.04f, r * 0.04f, fill) }
                else { val sz = if (kind == 1) 1.5f else 1f; fill.color = fishColour; fill.alpha = a
                    rect.set(fx - r * 0.2f * sz, fy - r * 0.09f * sz, fx + r * 0.16f * sz, fy + r * 0.09f * sz); c.drawOval(rect, fill)
                    path.reset(); path.moveTo(fx + r * 0.12f * sz, fy); path.lineTo(fx + r * 0.28f * sz, fy - r * 0.1f * sz); path.lineTo(fx + r * 0.28f * sz, fy + r * 0.1f * sz); path.close(); c.drawPath(path, fill)
                    fill.color = 0xFF111111.toInt(); c.drawCircle(fx - r * 0.12f * sz, fy - r * 0.02f * sz, r * 0.025f * sz, fill) }
                c.restore()
            }
        }
        fill.alpha = 255
    }
}

// ================================================================== reading

class Reading : Activity("reading a book") {
    private var flip = -1f; private var next = 6f
    override fun describe() = "reading a story book"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        if (once("init")) x = s.W * 0.45f
        p.sit = 1f
        p.armL = -65f; p.armR = -65f; p.bendL = 25f; p.bendR = 25f
        p.lookY = 0.5f; p.lookX = sin(t * 1.6f) * 0.5f
        breathe(p, t)
        if (t > next) { flip = 0f; next = t + 5f + rnd.nextFloat() * 5f
            if (rnd.nextFloat() < 0.3f) s.face(listOf("laugh", "surprised", "touched", "giggle", "curious").random(rnd), 1800) }
        if (flip >= 0f) { flip += dt; if (flip > 0.7f) flip = -1f }
        return t < 80f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r
        val pl = s.pawL(); val pr = s.pawR()
        val cx = if (pl[0] > 1f && pr[0] > 1f) (pl[0] + pr[0]) / 2f else x
        val cy = if (pl[1] > 1f && pr[1] > 1f) (pl[1] + pr[1]) / 2f - r * 0.05f else s.ground - r * 0.62f
        // the cover, two pages, lines of text
        fill.color = 0xFFB0413E.toInt(); fill.alpha = a; rect.set(cx - r * 0.62f, cy - r * 0.34f, cx + r * 0.62f, cy + r * 0.3f); c.drawRoundRect(rect, r * 0.05f, r * 0.05f, fill)
        fill.color = 0xFFFFF8EC.toInt(); fill.alpha = a
        rect.set(cx - r * 0.57f, cy - r * 0.3f, cx - r * 0.02f, cy + r * 0.25f); c.drawRect(rect, fill)
        rect.set(cx + r * 0.02f, cy - r * 0.3f, cx + r * 0.57f, cy + r * 0.25f); c.drawRect(rect, fill)
        stroke.color = 0xFF9A8F80.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.015f
        for (k in 0..4) { val y = cy - r * 0.2f + k * r * 0.09f
            c.drawLine(cx - r * 0.5f, y, cx - r * 0.1f, y, stroke); c.drawLine(cx + r * 0.1f, y, cx + r * 0.5f, y, stroke) }
        // a page turning
        if (flip >= 0f) { val k = flip / 0.7f; val w = r * 0.55f * cos(k * PI.toFloat())
            fill.color = 0xFFFFFDF6.toInt(); fill.alpha = a; rect.set(min(cx, cx + w), cy - r * 0.32f, max(cx, cx + w), cy + r * 0.26f); c.drawRect(rect, fill) }
        fill.alpha = 255
    }
}

// ================================================================== bubbles

class Bubbles : Activity("blowing bubbles") {
    private val bub = Array(9) { floatArrayOf(-1f, 0f, 0f, 0f) }      // x, y, size, age (-1: none)
    private var blowT = 0f
    override fun describe() = "blowing soap bubbles"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) x = s.W * 0.42f
        breathe(p, t)
        p.armR = 105f + sin(t * 2f) * 8f; p.handR = Hand.FIST
        val pr = s.pawR()
        val spawnX = if (pr[0] > 1f) pr[0] + r * 0.14f else x + r * 1.0f
        val spawnY = if (pr[1] > 1f) pr[1] - r * 0.38f else s.ground - r * 1.7f
        blowT += dt
        if (blowT > 1.6f) { blowT = 0f; s.face("humming", 1400)
            for (k in 0..2) { val i = bub.indexOfFirst { it[0] < 0f }; if (i >= 0) { bub[i][0] = spawnX; bub[i][1] = spawnY; bub[i][2] = r * (0.08f + rnd.nextFloat() * 0.12f); bub[i][3] = 0f } } }
        var nearest = -1; var nd = Float.MAX_VALUE
        for ((i, b) in bub.withIndex()) if (b[0] >= 0f) {
            b[3] += dt; b[0] += (r * 0.4f + sin(b[3] * 2f + i) * r * 0.3f) * dt; b[1] -= r * 0.45f * dt
            if (b[3] > 7f || b[1] < -r) b[0] = -1f
            val d = abs(b[0] - x); if (d < nd) { nd = d; nearest = i }
        }
        if (nearest >= 0) { val b = bub[nearest]; p.lookX = ((b[0] - x) / (s.W * 0.3f)).coerceIn(-1f, 1f); p.lookY = ((b[1] - (s.ground - r)) / s.H * 3).coerceIn(-1f, 1f) }
        // now and then she jumps to pop one
        if (rnd.nextFloat() < dt / 6f && nearest >= 0) { bub[nearest][0] = -1f; p.jump = 0.25f; s.sfx("pop"); s.face("joy", 900) }
        return t < 60f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = fade; val r = s.r
        // the wand anchored to her right paw
        val pr = s.pawR()
        val hx = if (pr[0] > 1f) pr[0] else x + r * 0.95f
        val hy = if (pr[1] > 1f) pr[1] else s.ground - r * 1.15f
        val wx = hx + r * 0.12f; val wy = hy - r * 0.38f
        stroke.color = 0xFFFF8FC7.toInt(); stroke.alpha = (255 * a).toInt(); stroke.strokeWidth = r * 0.03f
        c.drawLine(hx, hy, wx, wy + r * 0.11f, stroke); c.drawCircle(wx, wy, r * 0.11f, stroke)
        for (b in bub) if (b[0] >= 0f) {
            stroke.color = 0xFFE6F6FF.toInt(); stroke.alpha = (170 * a).toInt(); stroke.strokeWidth = r * 0.015f; c.drawCircle(b[0], b[1], b[2], stroke)
            fill.color = 0x33BFE8FF; fill.alpha = (60 * a).toInt(); c.drawCircle(b[0], b[1], b[2], fill)
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = (200 * a).toInt(); c.drawCircle(b[0] - b[2] * 0.35f, b[1] - b[2] * 0.35f, b[2] * 0.2f, fill)
        }
        fill.alpha = 255
    }
}

// ================================================================== a butterfly

class Butterfly : Activity("chasing a butterfly") {
    private var bx = 0f; private var by = 0f; private var landed = 0f; private var loveShown = false
    override fun describe() = "playing with a butterfly"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) x = s.W * 0.5f
        val cycle = t % 22f
        if (cycle < 15f) {                                   // it flutters about her
            bx = s.W * 0.5f + sin(t * 0.7f) * s.W * 0.3f + sin(t * 2.3f) * r * 0.3f
            by = s.H * 0.38f + sin(t * 1.1f) * s.H * 0.18f
            landed = 0f; loveShown = false
            // she follows it, sometimes walks after it and jumps to catch
            if (abs(bx - x) > r * 2.2f) walkTo(bx - (if (bx > x) r * 1.5f else -r * 1.5f), dt, s, p, 0.8f) else breathe(p, t)
            if (rnd.nextFloat() < dt / 5f) { p.jump = 0.4f; p.armL = 160f; p.armR = 160f; s.face("excited", 1200) }
        } else {                                              // it lands on her antenna; she looks up, cross-eyed and happy
            landed = min(1f, landed + dt * 1.5f)
            val ant = s.antenna()
            val hx = if (ant[0] > 1f) ant[0] else x
            val hy = if (ant[1] > 1f) ant[1] - r * 0.16f else s.ground - r * 2.55f
            bx += (hx - bx) * min(1f, dt * 4f); by += (hy - by) * min(1f, dt * 4f)
            p.lookY = -1f; p.lookX = 0f; breathe(p, t)
            if (!loveShown) { loveShown = true; s.face("love", 5000) }
        }
        if (p.lookY > -0.9f) { p.lookX = ((bx - x) / (s.W * 0.3f)).coerceIn(-1f, 1f); p.lookY = ((by - (s.ground - r)) / (s.H * 0.4f)).coerceIn(-1f, 1f) }
        return t < 66f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r
        val flap = abs(sin(t * (if (landed > 0.9f) 3f else 18f)))
        val w = r * 0.18f * (0.3f + 0.7f * flap)
        fill.color = 0xFFFF9AD5.toInt(); fill.alpha = a
        rect.set(bx - w, by - r * 0.14f, bx, by + r * 0.02f); c.drawOval(rect, fill)
        rect.set(bx, by - r * 0.14f, bx + w, by + r * 0.02f); c.drawOval(rect, fill)
        fill.color = 0xFFFFD0EC.toInt(); fill.alpha = a
        rect.set(bx - w * 0.75f, by - r * 0.02f, bx, by + r * 0.1f); c.drawOval(rect, fill)
        rect.set(bx, by - r * 0.02f, bx + w * 0.75f, by + r * 0.1f); c.drawOval(rect, fill)
        stroke.color = 0xFF3A2A40.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.025f; c.drawLine(bx, by - r * 0.1f, bx, by + r * 0.09f, stroke)
        fill.alpha = 255
    }
}

// ================================================================== stargazing

class Stars : Activity("stargazing") {
    private var shoot = -1f; private var sx = 0f; private var sy = 0f; private var wished = 0; private var shootPhase = 0
    override fun describe() = "looking at the stars with my telescope ($wished wishes made)"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) x = s.W * 0.38f
        breathe(p, t)
        p.turn = 0.7f; p.lookX = 1f; p.lookY = -0.7f; p.armR = 70f; p.lean = 3f
        if (shoot < 0f && rnd.nextFloat() < dt / 9f) { shoot = 0f; shootPhase = 0; sx = s.W * (0.4f + rnd.nextFloat() * 0.4f); sy = s.H * (0.05f + rnd.nextFloat() * 0.15f) }
        if (shoot >= 0f) {
            shoot += dt
            if (shootPhase == 0 && shoot > 0.2f) { shootPhase = 1; s.face("wow", 1500) }
            if (shootPhase == 1 && shoot > 1.6f) { shootPhase = 2; s.face("grateful", 2600); s.say("I made a wish!", 2200); wished++ }
            if (shoot > 1.6f && shoot < 4f) { p.armL = -60f; p.armR = -60f; p.turn = 0f; p.lookY = 0f }
            if (shoot > 4.2f) { shoot = -1f; shootPhase = 0 }
        }
        return t < 70f
    }
    override fun drawBack(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r
        // the telescope on a tripod, to her right, pointing at the sky
        val tx = x + r * 1.18f; val ty = s.ground - r * 1.08f
        stroke.color = 0xFF6E6A86.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.04f
        c.drawLine(tx, ty, tx - r * 0.3f, s.ground, stroke); c.drawLine(tx, ty, tx + r * 0.3f, s.ground, stroke); c.drawLine(tx, ty, tx, s.ground, stroke)
        c.save(); c.rotate(-35f, tx, ty)
        fill.color = 0xFFDCD7F5.toInt(); fill.alpha = a; rect.set(tx - r * 0.55f, ty - r * 0.1f, tx + r * 0.6f, ty + r * 0.1f); c.drawRoundRect(rect, r * 0.06f, r * 0.06f, fill)
        fill.color = 0xFF8E87C0.toInt(); fill.alpha = a; rect.set(tx + r * 0.5f, ty - r * 0.13f, tx + r * 0.68f, ty + r * 0.13f); c.drawRoundRect(rect, r * 0.04f, r * 0.04f, fill)
        c.restore()
        // a shooting star with its tail
        if (shoot in 0f..1.2f) {
            val k = shoot / 1.2f; val hx = sx + k * s.W * 0.25f; val hy = sy + k * s.H * 0.12f
            stroke.color = 0xFFFFF4D0.toInt(); stroke.alpha = (a * (1 - k)).toInt(); stroke.strokeWidth = r * 0.03f
            c.drawLine(hx - s.W * 0.08f, hy - s.H * 0.04f, hx, hy, stroke)
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = (a * (1 - k * 0.5f)).toInt(); c.drawCircle(hx, hy, r * 0.04f, fill)
        }
        fill.alpha = 255
    }
}

// ================================================================== exercise

class Exercise : Activity("doing my morning exercise") {
    private var count = 0; private var last = -1
    override fun describe() = "doing morning exercises ($count reps so far)"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        if (once("init")) { x = s.W * 0.5f; s.face("determined", 1500) }
        val mode = ((t / 10f).toInt()) % 3
        val ph = t * PI.toFloat() * 1.4f
        val up = abs(sin(ph))
        when (mode) {
            0 -> { // jumping jacks
                p.jump = up * 0.35f
                p.squashY = 1f + (up - 0.5f) * 0.06f; p.squashX = 1f - (up - 0.5f) * 0.05f
                p.armL = 20f + up * 150f; p.armR = 20f + up * 150f
                p.footL = up * 0.15f; p.footR = up * 0.15f
            }
            1 -> { // squats
                val down = 0.5f - 0.5f * cos(t * 2.6f)
                p.squashY = 1f - down * 0.16f; p.squashX = 1f + down * 0.12f
                p.armL = 30f + down * 65f; p.armR = 30f + down * 65f
                p.bendL = 10f; p.bendR = 10f
            }
            else -> { // side-to-side stretch
                val sway = sin(t * 2f)
                p.lean = sway * 16f
                p.armL = if (sway > 0) 172f else 25f; p.armR = if (sway < 0) 172f else 25f
                p.handL = Hand.OPEN; p.handR = Hand.OPEN
            }
        }
        val n = (ph / PI.toFloat()).toInt()
        if (n != last) { last = n; count++; if (count % 5 == 0) s.say("$count!", 900) }
        if (t > 30f && once("relieved")) s.face("relieved", 2500)
        return t < 32f
    }
}

// ================================================================== gardening

class Gardening : Activity("watering my garden") {
    private var stage = 0
    private var watered = false
    private var pouring = 0f
    private val drops = Array(8) { floatArrayOf(-1f, 0f, 0f) }   // x, y, vy
    override fun describe() = "watering my plant (stage ${stage + 1} of 5)"
    override fun onTap(tx: Float, ty: Float, s: Stage): Boolean {
        val px = x + s.r * 1.15f; val py = s.ground - s.r * 0.35f
        if (hypot(tx - px, ty - py) < s.r * 0.55f) {
            pouring = 1.6f; s.sfx("splash"); s.face("happy", 1500)
            if (stage < 4) { stage++; s.ctx.getSharedPreferences("life", 0).edit().putInt("plant_stage", stage).apply() }
            return true
        }
        return false
    }
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) {
            x = s.W * 0.42f
            val pref = s.ctx.getSharedPreferences("life", 0)
            stage = pref.getInt("plant_stage", 1).coerceIn(0, 4)
            val today = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
            if (pref.getInt("plant_day", -1) != today && stage < 4) {
                stage++; pref.edit().putInt("plant_stage", stage).putInt("plant_day", today).apply()
            }
            s.face("content", 2000)
        }
        breathe(p, t)
        if (!watered && t > 1.2f) { watered = true; pouring = 2.6f; s.sfx("splash"); s.say("Grow, little plant!", 1800) }
        if (pouring > 0f) {
            pouring -= dt
            p.armR = 95f; p.bendR = 25f; p.handR = Hand.FIST; p.lean = 6f; p.lookX = 0.7f; p.lookY = 0.4f
            if (rnd.nextFloat() < dt * 14f) drops.firstOrNull { it[0] < 0f }?.let {
                val pr = s.pawR()
                it[0] = (if (pr[0] > 1f) pr[0] else x + r * 0.9f) + r * 0.25f
                it[1] = (if (pr[1] > 1f) pr[1] else s.ground - r * 0.9f) + r * 0.05f
                it[2] = r * 0.5f
            }
        } else {
            p.armR = 20f; p.lookX = 0.6f; p.lookY = 0.3f
            if (t > 5f && once("love")) s.face("love", 2400)
        }
        for (d in drops) if (d[0] >= 0f) {
            d[2] += r * 2.2f * dt; d[1] += d[2] * dt; d[0] += r * 0.15f * dt
            if (d[1] > s.ground) d[0] = -1f
        }
        return t < 40f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r
        // the pot and growing plant to her right
        val px = x + r * 1.15f; val g = s.ground
        fill.color = 0xFFD06A42.toInt(); fill.alpha = a
        path.reset(); path.moveTo(px - r * 0.24f, g - r * 0.34f); path.lineTo(px + r * 0.24f, g - r * 0.34f); path.lineTo(px + r * 0.18f, g); path.lineTo(px - r * 0.18f, g); path.close()
        c.drawPath(path, fill)
        fill.color = 0xFFB85632.toInt(); fill.alpha = a; rect.set(px - r * 0.27f, g - r * 0.4f, px + r * 0.27f, g - r * 0.32f); c.drawRoundRect(rect, r * 0.03f, r * 0.03f, fill)
        // stem & leaves by stage (0..4)
        val stemH = r * (0.14f + stage * 0.16f)
        stroke.color = 0xFF4FB05A.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.045f
        val topY = g - r * 0.38f - stemH
        c.drawLine(px, g - r * 0.38f, px + sin(t * 2f) * r * 0.03f, topY, stroke)
        if (stage >= 1) {
            fill.color = 0xFF66CF70.toInt(); fill.alpha = a
            rect.set(px - r * 0.22f, topY + stemH * 0.35f, px, topY + stemH * 0.52f); c.drawOval(rect, fill)
            rect.set(px, topY + stemH * 0.2f, px + r * 0.22f, topY + stemH * 0.37f); c.drawOval(rect, fill)
        }
        if (stage >= 3) {
            val bx = px + sin(t * 2f) * r * 0.03f
            fill.color = if (stage == 4) 0xFFFF7EB8.toInt() else 0xFFFFC86B.toInt(); fill.alpha = a
            val petals = if (stage == 4) 5 else 3
            for (k in 0 until petals) { val ang = k * 2 * PI.toFloat() / petals; c.drawCircle(bx + cos(ang) * r * 0.1f, topY + sin(ang) * r * 0.1f, r * 0.075f, fill) }
            fill.color = 0xFFFFE45E.toInt(); c.drawCircle(bx, topY, r * 0.065f, fill)
        }
        // watering can in her right paw
        val pr = s.pawR()
        val cx = if (pr[0] > 1f) pr[0] else x + r * 0.9f
        val cy = if (pr[1] > 1f) pr[1] else s.ground - r * 0.9f
        c.save(); c.rotate(if (pouring > 0f) 28f else 0f, cx, cy)
        fill.color = 0xFF5CB8FF.toInt(); fill.alpha = a; rect.set(cx - r * 0.16f, cy - r * 0.12f, cx + r * 0.16f, cy + r * 0.14f); c.drawRoundRect(rect, r * 0.05f, r * 0.05f, fill)
        stroke.color = 0xFF429EE6.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.04f; c.drawLine(cx + r * 0.12f, cy, cx + r * 0.32f, cy - r * 0.14f, stroke)
        c.restore()
        fill.color = 0xFF9CE0FF.toInt(); fill.alpha = (a * 0.85f).toInt()
        for (d in drops) if (d[0] >= 0f) c.drawCircle(d[0], d[1], r * 0.025f, fill)
        fill.alpha = 255
    }
}

// ================================================================== painting

class Painting : Activity("painting a picture") {
    private var strokes = 0
    private var motif = 0
    private val cols = intArrayOf(0xFFFF6B8B.toInt(), 0xFF4FC3F7.toInt(), 0xFFFFD54F.toInt(), 0xFF81C784.toInt())
    override fun describe() = "painting a picture on my easel"
    override fun onTap(tx: Float, ty: Float, s: Stage): Boolean {
        val ex = x + s.r * 1.25f; val ey = s.ground - s.r * 1.0f
        if (hypot(tx - ex, ty - ey) < s.r * 0.65f) {
            strokes = (strokes + 1).coerceAtMost(4); motif = (motif + 1) % 3; s.sfx("pop"); s.face("excited", 1200)
            return true
        }
        return false
    }
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        if (once("init")) {
            x = s.W * 0.42f
            motif = Calendar.getInstance().get(Calendar.DAY_OF_YEAR) % 3
            s.face("curious", 1800)
        }
        breathe(p, t)
        p.handR = Hand.FIST
        p.lookX = 0.7f; p.lookY = -0.1f
        val dabs = (t / 4f).toInt().coerceIn(0, 4)
        if (dabs > strokes) {
            strokes = dabs
            if (strokes == 4 && once("done")) { s.face("proud", 2500); s.say("Look what I painted!", 2000); s.sfx("cheer") }
        }
        if (strokes < 4) { p.armR = 88f + sin(t * 5f) * 18f; p.bendR = 20f + sin(t * 3f) * 10f }
        else { p.armL = 30f; p.armR = 30f; p.lean = -4f }
        return t < 36f
    }
    override fun drawBack(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r; val ex = x + r * 1.25f; val ey = s.ground - r * 1.05f
        // easel legs
        stroke.color = 0xFF9A6A40.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.045f
        c.drawLine(ex, ey - r * 0.55f, ex - r * 0.35f, s.ground, stroke)
        c.drawLine(ex, ey - r * 0.55f, ex + r * 0.35f, s.ground, stroke)
        c.drawLine(ex, ey - r * 0.55f, ex, s.ground - r * 0.05f, stroke)
        // canvas
        fill.color = 0xFFFFFBF2.toInt(); fill.alpha = a; rect.set(ex - r * 0.44f, ey - r * 0.46f, ex + r * 0.44f, ey + r * 0.32f); c.drawRoundRect(rect, r * 0.03f, r * 0.03f, fill)
        stroke.color = 0xFF8A5A2E.toInt(); stroke.strokeWidth = r * 0.03f; c.drawRoundRect(rect, r * 0.03f, r * 0.03f, stroke)
        // progressive painting strokes
        if (strokes >= 1) { fill.color = 0xFF8FD8FF.toInt(); fill.alpha = a; rect.set(ex - r * 0.38f, ey - r * 0.4f, ex + r * 0.38f, ey - r * 0.05f); c.drawRect(rect, fill) }
        if (strokes >= 2) { fill.color = 0xFF6BCF6B.toInt(); fill.alpha = a; rect.set(ex - r * 0.38f, ey - r * 0.05f, ex + r * 0.38f, ey + r * 0.26f); c.drawRect(rect, fill) }
        if (strokes >= 3) { fill.color = cols[motif % cols.size]; fill.alpha = a; c.drawCircle(ex - r * 0.16f, ey - r * 0.24f, r * 0.11f, fill) }
        if (strokes >= 4) { fill.color = 0xFFFF6CA6.toInt(); fill.alpha = a; c.drawCircle(ex + r * 0.14f, ey + r * 0.08f, r * 0.09f, fill)
            fill.color = 0xFFFFE066.toInt(); c.drawCircle(ex + r * 0.14f, ey + r * 0.08f, r * 0.04f, fill) }
        fill.alpha = 255
    }
    override fun drawFront(c: Canvas, s: Stage) {
        if (strokes >= 4) return
        val a = (fade * 255).toInt(); val r = s.r; val pr = s.pawR()
        val bx = if (pr[0] > 1f) pr[0] else x + r * 0.9f
        val by = if (pr[1] > 1f) pr[1] else s.ground - r * 0.95f
        stroke.color = 0xFF7A4E2A.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.03f
        c.drawLine(bx, by, bx + r * 0.25f, by - r * 0.22f, stroke)
        fill.color = cols[strokes % cols.size]; fill.alpha = a; c.drawCircle(bx + r * 0.26f, by - r * 0.23f, r * 0.045f, fill)
        fill.alpha = 255
    }
}

// ================================================================== kite

class Kite : Activity("flying a kite") {
    private var dir = 1f; private var kx = 0f; private var ky = 0f
    override fun describe() = "flying a kite outside"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) { x = s.W * 0.35f; kx = x + r * 1.5f; ky = s.H * 0.22f; s.face("excited", 2200) }
        val tx = if (dir > 0) s.W * 0.68f else s.W * 0.32f
        if (walkTo(tx, dt, s, p, 1.15f)) dir = -dir
        p.armR = 128f + sin(t * 4f) * 10f; p.handR = Hand.FIST
        val pr = s.pawR(); val hx = if (pr[0] > 1f) pr[0] else x + r * 0.7f
        val wantKX = min(s.W * 0.72f, hx + r * 1.15f + sin(t * 1.7f) * r * 0.35f)
        val wantKY = s.H * 0.22f + sin(t * 2.5f) * s.H * 0.07f
        kx += (wantKX - kx) * min(1f, dt * 3f); ky += (wantKY - ky) * min(1f, dt * 3f)
        p.lookX = ((kx - x) / (s.W * 0.3f)).coerceIn(-0.9f, 0.9f); p.lookY = -0.6f
        return t < 50f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r; val pr = s.pawR()
        val hx = if (pr[0] > 1f) pr[0] else x + r * 0.7f; val hy = if (pr[1] > 1f) pr[1] else s.ground - r * 1.1f
        // string
        stroke.color = 0xEEFFFFFF.toInt(); stroke.alpha = (a * 0.8f).toInt(); stroke.strokeWidth = r * 0.015f
        path.reset(); path.moveTo(hx, hy); path.quadTo((hx + kx) / 2f, (hy + ky) / 2f + r * 0.35f, kx, ky); c.drawPath(path, stroke)
        // diamond kite & fluttering tail
        val ks = r * 0.36f
        c.save(); c.rotate(sin(t * 3f) * 16f, kx, ky)
        path.reset(); path.moveTo(kx, ky - ks); path.lineTo(kx + ks * 0.75f, ky); path.lineTo(kx, ky + ks * 1.1f); path.lineTo(kx - ks * 0.75f, ky); path.close()
        fill.color = 0xFFFF6CA6.toInt(); fill.alpha = a; c.drawPath(path, fill)
        fill.color = 0xFFFFE066.toInt(); path.reset(); path.moveTo(kx, ky - ks); path.lineTo(kx + ks * 0.75f, ky); path.lineTo(kx, ky); path.close(); c.drawPath(path, fill)
        stroke.color = 0xFFFFFFFF.toInt(); stroke.alpha = a; stroke.strokeWidth = r * 0.02f; c.drawLine(kx, ky - ks, kx, ky + ks * 1.1f, stroke); c.drawLine(kx - ks * 0.75f, ky, kx + ks * 0.75f, ky, stroke)
        path.reset(); path.moveTo(kx, ky + ks * 1.1f); path.quadTo(kx + sin(t * 7f) * r * 0.2f, ky + ks * 1.7f, kx + sin(t * 9f) * r * 0.3f, ky + ks * 2.2f)
        stroke.color = 0xFF5CF0FF.toInt(); stroke.strokeWidth = r * 0.025f; c.drawPath(path, stroke)
        c.restore(); fill.alpha = 255
    }
}

// ================================================================== snack

class Snack : Activity("having a cookie snack") {
    private val crumbs = Array(5) { floatArrayOf(-1f, 0f, 0f) }
    private var bite = 0
    override fun describe() = "enjoying a cookie snack"
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        val r = s.r
        if (once("init")) { x = s.W * 0.5f; s.face("happy", 2000) }
        p.sit = 1f; breathe(p, t)
        val cycle = (t / 3.5f).toInt()
        val ph = (t % 3.5f) / 3.5f
        p.armR = if (ph < 0.45f) -135f else -75f; p.bendR = 35f; p.handR = Hand.FIST
        if (cycle != bite) {
            bite = cycle; s.sfx("pop"); s.face(if (bite % 2 == 0) "happy" else "love", 1600)
            if (bite % 3 == 1) s.say("Yum!", 1000)
            crumbs.firstOrNull { it[0] < 0f }?.let { val b = s.body(); it[0] = b[0] + r * 0.1f; it[1] = b[1] + r * 0.05f; it[2] = 0f }
        }
        for (cr in crumbs) if (cr[0] >= 0f) { cr[2] += r * 1.8f * dt; cr[1] += cr[2] * dt; if (cr[1] > s.ground) cr[0] = -1f }
        return t < 24f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r; val pr = s.pawR()
        val cx = if (pr[0] > 1f) pr[0] else x + r * 0.4f; val cy = if (pr[1] > 1f) pr[1] else s.ground - r * 0.8f
        val cr = r * 0.16f
        fill.color = 0xFFD99A52.toInt(); fill.alpha = a; c.drawCircle(cx, cy, cr, fill)
        fill.color = 0xFF5A341C.toInt(); fill.alpha = a
        c.drawCircle(cx - cr * 0.35f, cy - cr * 0.25f, cr * 0.16f, fill)
        c.drawCircle(cx + cr * 0.3f, cy - cr * 0.1f, cr * 0.14f, fill)
        c.drawCircle(cx - cr * 0.1f, cy + cr * 0.32f, cr * 0.15f, fill)
        fill.color = 0xFFD99A52.toInt()
        for (crb in crumbs) if (crb[0] >= 0f) c.drawCircle(crb[0], crb[1], r * 0.025f, fill)
        fill.alpha = 255
    }
}

// ================================================================== block tower

class Blocks : Activity("building a block tower") {
    private var built = 1; private var fell = false; private var fallT = 0f; private var buildT = 0f
    private val cols = intArrayOf(0xFFFF6B6B.toInt(), 0xFF4ECDC4.toInt(), 0xFFFFE66D.toInt(), 0xFF7B68EE.toInt())
    override fun describe() = "building a block tower"
    override fun onTap(tx: Float, ty: Float, s: Stage): Boolean {
        val bx = x + s.r * 0.95f
        if (!fell && abs(tx - bx) < s.r * 0.45f && ty > s.ground - s.r * 1.4f) {
            fell = true; fallT = 0f; s.sfx("thump"); s.face("surprised", 1500); s.say("Whoa!", 1100)
            return true
        }
        return false
    }
    override fun step(dt: Float, s: Stage, p: Pose): Boolean {
        if (once("init")) { x = s.W * 0.42f; built = 1; fell = false; fallT = 0f; buildT = 0f; s.face("curious", 1800) }
        p.sit = 1f; breathe(p, t)
        p.lookX = 0.65f; p.lookY = if (fell) 0.5f else 0.15f
        if (!fell) {
            buildT += dt
            val targetBlocks = (1 + (buildT / 3.2f).toInt()).coerceAtMost(4)
            if (targetBlocks > built) { built = targetBlocks; s.sfx("pop"); if (built == 4) s.face("proud", 1400) }
            p.armR = 35f + built * 22f + sin(t * 3f) * 8f; p.handR = Hand.FIST
            if (built == 4 && buildT > 14f) { fell = true; fallT = 0f; s.sfx("thump"); s.face("surprised", 1600); s.say("Uh oh!", 1300) }
        } else {
            fallT += dt; p.armL = 120f; p.armR = 120f
            if (fallT > 3.5f) { built = 1; fell = false; buildT = 0f }
        }
        return t < 36f
    }
    override fun drawFront(c: Canvas, s: Stage) {
        val a = (fade * 255).toInt(); val r = s.r; val bx = x + r * 0.95f; val bs = r * 0.25f
        for (i in 0 until built) {
            fill.color = cols[i % cols.size]; fill.alpha = a
            val ox: Float; val oy: Float; val rot: Float
            if (!fell) {
                val wob = if (built >= 3 && i >= 2) sin(t * 9f) * r * 0.025f else 0f
                ox = bx + wob; oy = s.ground - bs * 0.5f - i * bs; rot = if (built == 4 && i == 3) sin(t * 8f) * 8f else 0f
            } else {
                val k = min(1f, fallT / 0.55f)
                ox = bx + (i - 1.5f) * bs * 1.15f * k; oy = s.ground - bs * 0.5f; rot = (i - 1.5f) * 32f * k
            }
            c.save(); c.rotate(rot, ox, oy)
            rect.set(ox - bs * 0.5f, oy - bs * 0.5f, ox + bs * 0.5f, oy + bs * 0.5f)
            c.drawRoundRect(rect, bs * 0.14f, bs * 0.14f, fill)
            stroke.color = 0x44000000; stroke.alpha = (0x44 * fade).toInt(); stroke.strokeWidth = r * 0.015f; c.drawRoundRect(rect, bs * 0.14f, bs * 0.14f, stroke)
            c.restore()
        }
        fill.alpha = 255
    }
}
