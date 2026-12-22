package dev.at.robot

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.format.DateFormat
import android.view.MotionEvent
import android.view.View
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/* AT on the screen: two glowing eyes on black, a small mouth, cheeks, little effects (hearts, tears, Zzz...) and arms
 * that come up from the bottom edge for gestures. Nothing is an image: everything is drawn from the current Look, so
 * an expression is just numbers and the face moves smoothly between any two of them.
 *
 * Alive on her own: blinks, eye darts, little idle moments (a glance, a hum, a yawn), a mood that remembers how she is
 * treated, a big clock with small eyes once nobody has touched her for a minute, sleep at night.
 * Touch: a tap giggles, a quick double tap excites, poking her eyes annoys (five quick pokes make her angry), stroking
 * pets her, rubbing back and forth tickles, holding a finger down is a hug. Three taps in the top right corner run the
 * demo of every expression. */
class FaceView(context: Context) : View(context) {

    private val rnd = Random(SystemClock.uptimeMillis())
    private val mood = Mood()

    // what shows, and the blend towards it
    private var from = Look(); private var to = Look(); private var look = Look()
    private var blendAt = 0L
    private val blendMs = 260L
    private var exprName = ""; private var exprAt = 0L; private var exprUntil = 0L   // exprUntil 0: the mood's own face
    private var gesture = Gesture.NONE; private var gestureAt = 0L; private var gestureUntil = 0L
    private var armL = 0f; private var armR = 0f       // 0 hidden .. 1 out
    private var lastHandL = floatArrayOf(0f, 0f); private var lastHandR = floatArrayOf(0f, 0f)

    // life
    private var lastFrame = 0L
    private var blinkAt = 0L; private var nextBlink = 0L; private var doubleBlink = false
    private var sacX = 0f; private var sacY = 0f; private var sacTX = 0f; private var sacTY = 0f; private var nextSaccade = 0L
    private var nextIdle = 0L
    private var lastTouch = 0L
    private var clock = 0f; private var clockOn = false
    private var card: Card? = null; private var cardUntil = 0L; private var cardA = 0f
    private var gameGen = 0
    private val cardCloseRect = RectF()
    private val cardHitRects = mutableListOf<Pair<RectF, () -> Unit>>()
    private val snoozeRect = RectF(); private val ringStopRect = RectF()
    private var partyIdx = 0
    private var cardShaderFor: android.graphics.Bitmap? = null; private var cardShader: android.graphics.BitmapShader? = null
    private val cardMatrix = android.graphics.Matrix()
    private val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val PARTY = intArrayOf(Colors.CYAN, Colors.PINK, Colors.YELLOW, Colors.GREEN, 0xFFB07BFF.toInt(), Colors.ORANGE)
    private var groove = 0f; private var sway = 0f; private var swayTo = 1f; private var bounce = 0f
    private var lastBeat = 0L; private var beats = 0; private var nextDance = 16
    private val shownBands = FloatArray(Beat.BANDS)
    var clockDelay = 60                                // seconds untouched before the clock (0: never), from Settings

    // the voice side: what she heard and says, her state, the microphone, timers, a ring
    private var voice = VoiceState.STARTING
    private var talking = false
    private var level = 0f
    private var talkOpen = 0.1f
    private var heardText = ""; private var sayText = ""; private var showText = ""; private var textUntil = 0L
    private var timers: List<Clockwork.Item> = emptyList()
    private var ringLabel: String? = null
    private var train: TrainView? = null
    private var menuOpen = false
    private val menuItems = listOf("Play Games", "Settings", "All apps", "Play Store", "Train my voice", "Show all faces", "Close")
    private val menuRects = Array(7) { RectF() }
    private val wordsCloseRect = RectF()
    private val stopRect = RectF()
    private val talkBtnRect = RectF()
    private val callBtnRect = RectF()
    private val settingsBtnRect = RectF()
    private var callPickerOpen = false
    private var callContacts: List<CallBook.Contact> = emptyList()
    private val callItemRects = mutableListOf<RectF>()
    private val callAudioRects = mutableListOf<RectF>()
    private val callVideoRects = mutableListOf<RectF>()
    private val callCloseRect = RectF()
    private val callSettingsRect = RectF()
    private var incomingCaller: String? = null
    private var incomingVideo = false
    private val callAnsRect = RectF(); private val callAnsAudioRect = RectF(); private val callDecRect = RectF()
    private val timerBadgeRects = mutableListOf<Pair<RectF, Int>>()
    // where the face sits: in the middle, up for a subtitle, left for a card, small above the clock
    private var faceX = 0.5f; private var faceY = 0.44f; private var faceS = 1f
    private var textA = 0f
    private val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val typefaceMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val typefaceBody = Typeface.create("sans-serif", Typeface.NORMAL)

    // demo
    private var demo = false; private var demoIdx = 0; private var demoNext = 0L

    // touch
    private var downAt = 0L; private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
    private var moved = 0f; private var reversals = 0; private var lastDir = 0; private var longFired = false
    private val tapTimes = ArrayDeque<Long>()
    private val longPress = Runnable { longFired = true; hug() }

    // drawing
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); style = Paint.Style.FILL }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT; color = 0xFF8A9199.toInt() }
    private val path = Path(); private val path2 = Path()
    private val rect = RectF(); private val rect2 = RectF()
    private var W = 960f; private var H = 480f

    init {
        val now = SystemClock.uptimeMillis()
        lastTouch = now; nextBlink = now + 2000; nextSaccade = now + 1500; nextIdle = now + 6000
        setBase(now, force = true)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { W = w.toFloat(); H = h.toFloat() }

    // ---------------------------------------------------------------- what to show

    /* an expression for a while (holdMs 0: its own length), then back to her mood's face */
    fun show(name: String, holdMs: Long = 0, withGesture: Gesture? = null) {
        val now = SystemClock.uptimeMillis()
        val e = Expressions.get(name)
        lookTo(e.look, now)
        exprName = name; exprAt = now; exprUntil = now + (if (holdMs > 0) holdMs else e.holdMs)
        val g = withGesture ?: e.gesture
        // a hand shown for a game stays until its time is up, whatever face comes next
        val holding = (gesture == Gesture.ROCK || gesture == Gesture.PAPER || gesture == Gesture.SCISSORS) && now < gestureUntil
        if (g != Gesture.NONE && !holding) gesture(g, max(2400L, exprUntil - now))
    }

    fun gesture(g: Gesture, ms: Long = 2600) {
        val now = SystemClock.uptimeMillis()
        gesture = g; gestureAt = now; gestureUntil = now + ms
    }

    fun startDemo() { demo = true; demoIdx = 0; demoNext = 0; clockOn = false }

    private fun lookTo(l: Look, now: Long) { from = look; to = l; blendAt = now }

    private fun hour() = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    private fun idleSec(now: Long) = (now - lastTouch) / 1000f

    private fun setBase(now: Long, force: Boolean = false) {
        // music: happy, now and then humming along; Modern mode keeps crisp alert eyes instead of constant night sleepiness
        val name = when {
            Beat.playing -> if ((now / 8000) % 3 == 2L) "humming" else "happy"
            modernTheme -> mood.base(hour(), idleSec(now)).let { if (it == "sleeping" || it == "sleepy" || it == "bored") "neutral" else it }
            else -> mood.base(hour(), idleSec(now))
        }
        if (force || name != exprName) { lookTo(Expressions.get(name).look, now); exprName = name; exprAt = now }
        exprUntil = 0
    }

    // ---------------------------------------------------------------- the frame

    private fun update(now: Long, dt: Float) {
        mood.step(dt, hour())
        if (demo) {
            if (now >= demoNext) {
                val names = Expressions.names
                val n = names[demoIdx % names.size]; demoIdx++
                show(n, 2300); demoNext = now + 2400
            }
        } else if (exprUntil != 0L && now >= exprUntil) setBase(now)
        else if (exprUntil == 0L) setBase(now)

        if (gesture != Gesture.NONE && now >= gestureUntil) gesture = Gesture.NONE

        // the clock once nobody touched her for a minute (and not while she is doing something)
        if (card != null && now > cardUntil) { card = null; gameGen++ }
        if (card == null) { cardShaderFor = null; cardShader = null }
        val cardOn = card != null && train == null && ringLabel == null
        cardA += ((if (cardOn) 1f else 0f) - cardA) * (1 - exp(-dt / 0.25f))
        val textOn = train != null || cardOn || (now < textUntil && (sayText.isNotEmpty() || showText.isNotEmpty()))
        val blocked = demo || train != null || ringLabel != null || menuOpen || callPickerOpen || incomingCaller != null || talking ||
            voice == VoiceState.LISTENING || voice == VoiceState.THINKING || voice == VoiceState.SPEAKING
        val busy = voice == VoiceState.LISTENING || voice == VoiceState.THINKING || voice == VoiceState.SPEAKING || ringLabel != null || incomingCaller != null || callPickerOpen
        clockOn = !demo && !textOn && !busy && !activityRequested && (buddyMode || (exprUntil == 0L && gesture == Gesture.NONE)) && clockDelay > 0 && idleSec(now) > clockDelay && !Beat.playing && Bus.state != VoiceState.LISTENING
        bigSign += ((if (clockOn && buddyMode) 1f else 0f) - bigSign) * (1 - exp(-dt / 0.45f))
        if (buddyMode) clockOn = false                       // (her own big clock: the sign; never the old segment one)
        clock += ((if (clockOn) 1f else 0f) - clock) * (1 - exp(-dt / 0.35f))
        val side = train == null && textOn && (cardOn || showText.isNotEmpty() || sayText.length > 140)
        sideLayout = side
        if (buddyMode) {
            val free = if (activityRequested) !blocked else (!blocked && !textOn && !cardOn && !Beat.playing && !Bus.party)
            direct(now, dt, free)
        }
        val (tx, ty, ts) = when {
            cardOn -> Triple(0.21f, 0.36f, 0.48f)
            side -> Triple(0.22f, 0.45f, 0.52f)
            textOn -> Triple(0.5f, 0.34f, 0.74f)
            clockOn -> Triple(0.5f, 0.18f, 0.45f)
            else -> Triple(0.5f, 0.44f, 1f)
        }
        val kf = 1 - exp(-dt / 0.3f)
        faceX += (tx - faceX) * kf; faceY += (ty - faceY) * kf; faceS += (ts - faceS) * kf
        textA += ((if (textOn) 1f else 0f) - textA) * kf

        // blinks: every 2.5-6.5 s, now and then twice
        if (now >= nextBlink) {
            blinkAt = now; doubleBlink = rnd.nextFloat() < 0.2f
            nextBlink = now + 2500 + rnd.nextLong(4000)
        }
        // eye darts: a new spot every 1.2-4 s, a third of the time back to the middle
        if (now >= nextSaccade) {
            val centre = rnd.nextFloat() < 0.33f
            sacTX = if (centre) 0f else (rnd.nextFloat() - 0.5f) * 0.10f
            sacTY = if (centre) 0f else (rnd.nextFloat() - 0.5f) * 0.07f
            nextSaccade = now + 1200 + rnd.nextLong(2800)
        }
        val k = 1 - exp(-dt / 0.06f)
        sacX += (sacTX - sacX) * k; sacY += (sacTY - sacY) * k

        // a little moment of her own now and then, while she rests
        if (!demo && exprUntil == 0L && now >= nextIdle && activity == null) {
            nextIdle = now + 7000 + rnd.nextLong(9000)
            val base = exprName
            if (modernTheme) {
                val r = rnd.nextFloat()
                when {
                    r < 0.35f -> show("curious", 1500)
                    r < 0.55f -> show("content", 1800)
                    else -> {}
                }
            } else if (base != "sleeping" && !clockOn) {
                val r = rnd.nextFloat()
                when {
                    mood.energy < 0.45f && r < 0.2f -> gesture(Gesture.STRETCH, 2600)
                    r > 0.93f -> gesture(listOf(Gesture.HEAD_SCRATCH, Gesture.SELF_HUG, Gesture.PEEKABOO, Gesture.JAZZ_HANDS).random(rnd), 2600)
                    mood.energy < 0.45f && r < 0.4f -> show("yawn")
                    mood.happiness > 0.62f && r < 0.25f -> show("humming")
                    r < 0.45f -> show("curious", 1600)
                    r < 0.6f -> show("content", 2000)
                    r < 0.7f -> show("wink")
                    else -> {}   // just the darts and blinks
                }
            }
        }

        // music: the face moves with it (a bounce on each beat, a sway that turns on the beats), a dance now and then
        groove += ((if (Beat.playing && !busy && train == null) 1f else 0f) - groove) * (1 - exp(-dt / 0.4f))
        if (Beat.beatAt != lastBeat) { lastBeat = Beat.beatAt; swayTo = -swayTo; beats++; if (Bus.party && beats % 2 == 0) partyIdx = (partyIdx + 1) % PARTY.size }
        sway += (swayTo - sway) * (1 - exp(-dt / 0.18f))
        bounce = maxOf(bounce * exp(-dt / 0.12f), Beat.beat)
        if (groove > 0.9f && gesture == Gesture.NONE && exprUntil == 0L && beats >= nextDance) {
            if (Bus.party) { nextDance = beats + 8 + rnd.nextInt(8); gesture(listOf(Gesture.DANCE, Gesture.JAZZ_HANDS, Gesture.CHEER, Gesture.FIST_PUMP, Gesture.CLAP).random(rnd), 3000) }
            else { nextDance = beats + 24 + rnd.nextInt(24); gesture(Gesture.DANCE, 4000) }
        }

        // the arms: out for a gesture, back down after
        val wantL = gesture != Gesture.NONE && !gesture.oneHand
        val wantR = gesture != Gesture.NONE
        val ka = 1 - exp(-dt / 0.12f)
        armL += ((if (wantL && clock < 0.5f) 1f else 0f) - armL) * ka
        armR += ((if (wantR && clock < 0.5f) 1f else 0f) - armR) * ka
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f).coerceIn(0.001f, 0.1f)
        lastFrame = now
        update(now, dt)

        if (!buddyMode) c.drawColor(0xFF000000.toInt())
        val tb = ((now - blendAt).toFloat() / blendMs).coerceIn(0f, 1f)
        val te = tb * tb * (3 - 2 * tb)
        look = lerpLook(from, to, te)
        if (Bus.party && groove > 0.05f) look = look.copy(color = mixColor(look.color, PARTY[partyIdx], groove), effect = if (look.effect == Effect.NONE) Effect.CONFETTI else look.effect)
        val shapeChange = from.shape != to.shape || from.rightShape() != to.rightShape()
        val pop = if (shapeChange && tb < 1f) 1f - sin(PI.toFloat() * te) * 0.85f else 1f
        val t = (now - exprAt) / 1000f

        if (buddyMode) drawBuddyWorld(c, now, dt, t) else {
        // the face where it sits now (the middle, up for words, left for a card, small above the clock)
        c.save()
        c.translate(W * faceX + groove * sway * W * 0.025f, H * faceY - groove * bounce * H * 0.035f)
        c.scale(faceS * (1 + groove * bounce * 0.04f), faceS * (1 - groove * bounce * 0.05f))
        c.rotate(groove * sway * 3f)
        c.translate(-W / 2, -H * 0.44f)
        drawFace(c, look, t, now, pop)
        c.restore()
        }
        if (groove > 0.02f) drawBars(c, groove)
        if (!buddyMode && faceS > 0.9f) drawArms(c, now)
        if (clock > 0.02f) drawClock(c, clock)
        train?.let { drawTrain(c, it, now) } ?: run {
            if (cardA > 0.02f && card != null) { drawCard(c, card!!, cardA); if (textA > 0.02f) drawWordsUnder(c, textA) }
            else if (textA > 0.02f && (!buddyMode || sideLayout)) drawWords(c, textA)
        }
        if (Bus.camera) drawCamera(c, now)
        if (menuOpen) drawMenu(c)
        if (voice == VoiceState.LISTENING && !buddyMode) drawEars(c, now)
        drawTimers(c)
        if (incomingCaller == null && !callPickerOpen && !menuOpen && train == null && ringLabel == null) {
            drawTalkPill(c, now); drawCallPill(c); drawSettingsPill(c)
        } else {
            talkBtnRect.setEmpty(); callBtnRect.setEmpty(); settingsBtnRect.setEmpty()
        }
        incomingCaller?.let { drawIncomingCall(c, it, now) } ?: run { if (callPickerOpen) drawCallPicker(c) }
        ringLabel?.let { drawRing(c, it, now) }
        statusLine()?.let { label.textSize = H * 0.042f; c.drawText(it, W * 0.025f, if (talkBtnRect.isEmpty) H * 0.95f else H * 0.81f, label) }
        if (demo) { label.textSize = H * 0.05f; c.drawText(exprName, W * 0.03f, H * 0.95f, label) }
        postInvalidateDelayed(33)
    }

    // ---------------------------------------------------------------- the buddy (the character)

    var buddyMode = true                                   // Settings → Screen → Look (MainActivity sets it)
    var modernTheme = true                                 // Settings → Screen → Theme ("modern" | "kids")
    var outfit = "auto"                                    // Settings → Screen → Outfit
    private val modernClockPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val modernSubPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL) }
    private val buddy = Buddy()
    private val scene = Scene()
    private val world = World()
    private var place = World.Place.YARD
    private var iris = 1f
    private val pose = Pose(); private val target = Pose()
    private var bx = -1f
    private var activity: Activity? = null
    private var activityRequested = false
    private var nextActivityAt = 0L
    private val recentActivities = ArrayDeque<String>()
    private var sayWord = ""; private var sayWordUntil = 0L; private var lastSayWordAt = 0L
    private var sideLayout = false
    private var heartAbove = false
    private var bigSign = 0f
    private var bubbleWords = ""; private var bubbleX = 0f
    private val signRect = RectF()                          // where the clock sign is (her bubble keeps clear of it)                                // 0: the small sign at the top right .. 1: big in the middle
    // touch: toppling over, being carried, falling
    private var fallAt = 0L                              // she was tapped over (0: not)
    private val bodyTaps = ArrayDeque<Long>()
    private var dragging = false; private var dragX = 0f; private var dragY = 0f; private var downOnBody = false
    private var flyVX = 0f; private var flyVY = 0f; private var flying = false; private var flyJump = 0f; private var flyFrom = 0f
    private var lastMoveAt = 0L; private var moveVX = 0f; private var moveVY = 0f
    private val signPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-black", Typeface.NORMAL) }

    private fun onBody(x: Float, y: Float) = buddyMode && hypot(x - buddy.centerX, y - buddy.centerY) < buddy.radius * 1.05f

    /* she is tapped over: topples onto her side, a bounce, dizzy, gets up rubbing her head, a mock-cross look */
    private fun fallOver(now: Long) {
        fallAt = now; activity?.stop(); Sfx.play("thump")
        show("shocked", 600)
        postDelayed({ show("dizzy", 1700) }, 600)
        postDelayed({ show("annoyed", 1300) }, 2400)
        postDelayed({ show("giggle", 1500) }, 3700)
    }

    /* the pose while she falls over, is carried or flies; true if one of them is happening */
    private fun touchPose(now: Long, dt: Float): Boolean {
        if (fallAt > 0) {
            val t = (now - fallAt) / 1000f
            when {
                t < 0.35f -> { val k = t / 0.35f; target.lean = 88f * k * k; target.armL = 120f; target.armR = 60f }
                t < 0.65f -> { target.lean = 88f; target.jump = 0.12f * sin((t - 0.35f) / 0.3f * PI.toFloat()); target.armL = 100f; target.armR = 100f }
                t < 2.3f -> { target.lean = 86f + sin(t * 3f) * 2f; target.armL = 40f; target.armR = 30f; target.footL = 0.2f; target.footR = 0.1f }
                t < 3.1f -> { val k = ((t - 2.3f) / 0.8f).coerceIn(0f, 1f); val e = k * k * (3 - 2 * k)
                    target.lean = 86f * (1 - e); target.armR = -168f + sin(t * 16f) * 6f }
                t < 4.2f -> { target.armR = -168f + sin(t * 16f) * 6f }
                else -> { fallAt = 0; return false }
            }
            return true
        }
        if (dragging) {                                   // carried: dangling legs, arms up, swinging as she moves
            target.jump = ((H * 0.9f - buddyR() * 1.06f) - (dragY + buddyR() * 0.3f)).coerceAtLeast(0f) / buddyR()
            target.armL = 150f; target.armR = 150f; target.handL = Hand.OPEN; target.handR = Hand.OPEN
            target.footL = 0.25f + 0.1f * sin(now / 120f); target.footR = 0.25f - 0.1f * sin(now / 120f)
            target.lean = (moveVX * 0.04f).coerceIn(-25f, 25f); target.shadow = 0.6f
            return true
        }
        if (flying) {                                     // let go: gravity, bounces off the floor and the sides
            val r = buddyR()
            flyVY -= 9.5f * dt; flyJump += flyVY * dt; bx += flyVX * r * dt
            if (bx < r * 1.1f) { bx = r * 1.1f; flyVX = abs(flyVX) * 0.6f }
            if (bx > W - r * 1.1f) { bx = W - r * 1.1f; flyVX = -abs(flyVX) * 0.6f }
            if (flyJump <= 0f) {
                flyJump = 0f
                if (abs(flyVY) > 1.2f) { Sfx.play("thump"); flyVY = -flyVY * 0.42f; flyVX *= 0.7f; target.squashY = 0.75f; target.squashX = 1.2f }
                else { flying = false; show(if (flyFrom > 1.5f) "dizzy" else "surprised", 1600); postDelayed({ show("happy", 1500) }, 1600) }
            }
            target.jump = flyJump; target.armL = 140f; target.armR = 140f; target.lean = flyVX * 6f
            return true
        }
        return false
    }

    /* the clock: floating StandBy typography in Modern mode, hanging wooden sign in Kids mode */
    private fun drawSignClock(c: Canvas, big: Float = 0f) {
        if (modernTheme) drawModernClock(c, big) else drawSignClockKids(c, big)
    }

    /* Modern StandBy-style translucent floating typography clock top-right (expands cleanly when idle). */
    private fun drawModernClock(c: Canvas, big: Float = 0f) {
        val cal = Calendar.getInstance()
        val h24 = DateFormat.is24HourFormat(context)
        val hh = cal.get(Calendar.HOUR_OF_DAY).let { if (h24) it else (it % 12).let { h -> if (h == 0) 12 else h } }
        val ampm = if (h24) "" else if (cal.get(Calendar.AM_PM) == Calendar.AM) " AM" else " PM"
        val time = "%d:%02d%s".format(hh, cal.get(Calendar.MINUTE), ampm)
        val date = DateFormat.format("EEE d MMM", cal).toString().uppercase()
        val wx = if (Bus.weatherTemp < 90 && Bus.weatherSky.isNotBlank()) " \u00B7 ${Bus.weatherTemp}\u00B0C ${Bus.weatherSky.replaceFirstChar { it.uppercase() }}" else ""
        val sub = "$date$wx"
        val night = scene.sky == Scene.Sky.NIGHT
        val e = big * big * (3 - 2 * big)

        modernClockPaint.textSize = H * (0.122f + 0.105f * e)
        modernClockPaint.color = if (night) 0xF2F3F7FA.toInt() else 0xF7FFFFFF.toInt()
        val subSize = H * (0.036f + 0.012f * e)
        modernSubPaint.textSize = subSize
        modernSubPaint.color = if (night) 0xD88DB5C2.toInt() else 0xE29AC2CE.toInt()

        val tw = modernClockPaint.measureText(time)
        val sw = modernSubPaint.measureText(sub)
        val bw = maxOf(tw, sw)
        if (e > 0.5f) {
            modernClockPaint.textAlign = Paint.Align.CENTER
            modernSubPaint.textAlign = Paint.Align.CENTER
            val cx = (W * 0.955f - bw / 2f) * (1 - e) + (W / 2f) * e
            val ty = H * (0.165f + 0.06f * e)
            c.drawText(time, cx, ty, modernClockPaint)
            c.drawText(sub, cx, ty + subSize * 1.42f, modernSubPaint)
            signRect.set(cx - bw / 2f - H * 0.02f, ty - modernClockPaint.textSize, cx + bw / 2f + H * 0.02f, ty + subSize * 1.8f)
        } else {
            modernClockPaint.textAlign = Paint.Align.RIGHT
            modernSubPaint.textAlign = Paint.Align.RIGHT
            val rx = W * 0.955f * (1 - e) + (W / 2f + bw / 2f) * e
            val ty = H * 0.175f
            c.drawText(time, rx, ty, modernClockPaint)
            c.drawText(sub, rx, ty + subSize * 1.42f, modernSubPaint)
            signRect.set(rx - bw - H * 0.02f, ty - modernClockPaint.textSize, rx + H * 0.02f, ty + subSize * 1.8f)
        }
    }

    private fun drawSignClockKids(c: Canvas, big: Float = 0f) {
        val cal = Calendar.getInstance()
        var h = cal.get(Calendar.HOUR); if (h == 0) h = 12
        val time = "%d:%02d".format(h, cal.get(Calendar.MINUTE))
        val ampm = if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM"
        val night = scene.sky == Scene.Sky.NIGHT
        // small at the top right, or (after the Settings clock delay) big in the middle above her
        val e = big * big * (3 - 2 * big)
        val pw = W * (0.2f + 0.26f * e); val ph = H * (0.15f + 0.17f * e)
        val px = (W * 0.97f - W * 0.2f) * (1 - e) + (W - pw) / 2 * e; val py = H * 0.075f * (1 - e) + H * 0.06f * e
        val sway = sin(SystemClock.uptimeMillis() / 1600f) * 1.2f
        c.save(); c.rotate(sway, px + pw / 2, 0f)
        stroke.color = 0xFF6B4A2E.toInt(); stroke.strokeWidth = H * 0.006f
        c.drawLine(px + pw * 0.2f, 0f, px + pw * 0.2f, py + ph * 0.1f, stroke); c.drawLine(px + pw * 0.8f, 0f, px + pw * 0.8f, py + ph * 0.1f, stroke)
        rect.set(px, py, px + pw, py + ph)
        fill.shader = android.graphics.LinearGradient(0f, py, 0f, py + ph, if (night) 0xFF7A5534.toInt() else 0xFFB98552.toInt(), if (night) 0xFF553820.toInt() else 0xFF8A5A32.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(rect, ph * 0.25f, ph * 0.25f, fill); fill.shader = null
        stroke.color = if (night) 0x33FFE0B0 else 0x2A3A2010; stroke.strokeWidth = H * 0.003f
        for (k in 1..2) c.drawLine(px + pw * 0.06f, py + ph * k / 3f, px + pw * 0.94f, py + ph * k / 3f + ph * 0.03f, stroke)
        fill.color = 0xFF4A3020.toInt(); c.drawCircle(px + pw * 0.2f, py + ph * 0.12f, H * 0.007f, fill); c.drawCircle(px + pw * 0.8f, py + ph * 0.12f, H * 0.007f, fill)
        signPaint.textSize = ph * 0.62f; signPaint.textAlign = Paint.Align.CENTER
        val tw = signPaint.measureText(time); val cx = px + pw / 2 - ph * 0.2f; val ty = py + ph * 0.72f
        signPaint.color = 0x66000000; c.drawText(time, cx + H * 0.004f, ty + H * 0.004f, signPaint)
        signPaint.color = if (night) 0xFFFFE6B8.toInt() else 0xFFFFF3DE.toInt(); c.drawText(time, cx, ty, signPaint)
        signPaint.textSize = ph * 0.26f; signPaint.textAlign = Paint.Align.LEFT
        c.drawText(ampm, cx + tw / 2 + H * 0.008f, py + ph * 0.42f, signPaint)
        c.restore()
        signPaint.textSize = H * 0.035f; signPaint.textAlign = Paint.Align.CENTER; signPaint.color = 0xDDFFF3DE.toInt()
        c.drawText(DateFormat.format("EEE, d MMM", cal).toString(), px + pw / 2, py + ph + H * 0.05f, signPaint)
        signRect.set(px - H * 0.01f, 0f, px + pw + H * 0.01f, py + ph + H * 0.07f)
    }

    /* listening: soft rings from her antenna, pulsing with your voice; thinking: a thought cloud with a sparkle */
    private fun drawSigns(c: Canvas, now: Long) {
        val ax = buddy.antennaX; val ay = buddy.antennaY; val r = buddyR()
        if (voice == VoiceState.LISTENING) {
            for (k in 0..2) {
                val ph = ((now / 900f) + k / 3f) % 1f
                stroke.color = 0xFFBFF4FF.toInt(); stroke.alpha = ((1 - ph) * (120 + 135 * level)).toInt().coerceIn(0, 255); stroke.strokeWidth = r * 0.025f
                c.drawCircle(ax, ay, r * (0.22f + ph * (0.5f + 0.4f * level)), stroke)
            }
            stroke.alpha = 255
        }
        if (voice == VoiceState.THINKING) {
            if (modernTheme) {
                // Sleek 3-dot cyan neural pulse above the head instead of a cartoon puff cloud
                val bx0 = buddy.centerX + r * 0.95f; val by0 = buddy.headTop + r * 0.2f
                for (k in 0..2) {
                    val pulse = 0.45f + 0.55f * abs(sin(now / 260f - k * 0.8f))
                    fill.color = 0xFF66F4FF.toInt(); fill.alpha = (220 * pulse).toInt().coerceIn(0, 255)
                    c.drawCircle(bx0 + k * r * 0.22f, by0 - sin(now / 260f - k * 0.8f) * r * 0.04f, r * 0.055f, fill)
                }
                fill.alpha = 255
                return
            }
            val bx0 = buddy.centerX + r * 1.05f; val by0 = buddy.headTop + r * 0.1f
            fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 235
            c.drawCircle(buddy.centerX + r * 0.7f, buddy.centerY - r * 0.95f, r * 0.05f, fill)
            c.drawCircle(buddy.centerX + r * 0.85f, buddy.centerY - r * 1.12f, r * 0.08f, fill)
            for ((dx, dy, rr) in listOf(Triple(0f, 0f, 0.22f), Triple(0.22f, -0.06f, 0.2f), Triple(-0.2f, -0.04f, 0.17f), Triple(0.08f, -0.17f, 0.18f), Triple(0.35f, 0.05f, 0.14f)))
                c.drawCircle(bx0 + dx * r, by0 + dy * r - r * 0.25f, rr * r, fill)
            val a = now / 300f
            stroke.color = 0xFF9B7BFF.toInt(); stroke.alpha = 255; stroke.strokeWidth = r * 0.035f
            val sx = bx0 + r * 0.06f; val sy = by0 - r * 0.3f; val sl = r * 0.09f
            for (k in 0..1) { val an = a + k * PI.toFloat() / 2; c.drawLine(sx - cos(an) * sl, sy - sin(an) * sl, sx + cos(an) * sl, sy + sin(an) * sl, stroke) }
            fill.alpha = 255
        }
    }


    private val stage = object : Stage {
        override val W get() = this@FaceView.W
        override val H get() = this@FaceView.H
        override val ground get() = this@FaceView.H * 0.9f
        override val r get() = buddyR()
        override val ctx: Context get() = context
        override fun face(name: String, ms: Long) = show(name, ms)
        override fun say(text: String, ms: Long) {
            val now = SystemClock.uptimeMillis()
            if (text == sayWord && now - lastSayWordAt < 800L) return
            sayWord = text; sayWordUntil = now + ms; lastSayWordAt = now
        }
        override fun sky() = scene.sky
        override val world get() = this@FaceView.world
        override var place: World.Place
            get() = this@FaceView.place
            set(v) { this@FaceView.place = v }
        override var iris: Float
            get() = this@FaceView.iris
            set(v) { this@FaceView.iris = v }
        override fun body() = floatArrayOf(buddy.centerX, buddy.centerY, buddy.radius)
        override fun pawL() = floatArrayOf(buddy.pawLX, buddy.pawLY, buddy.pawLDir)
        override fun pawR() = floatArrayOf(buddy.pawRX, buddy.pawRY, buddy.pawRDir)
        override fun footL() = floatArrayOf(buddy.footLX, buddy.footLY)
        override fun footR() = floatArrayOf(buddy.footRX, buddy.footRY)
        override fun antenna() = floatArrayOf(buddy.antennaX, buddy.antennaY)
    }

    private fun buddyR() = if (modernTheme) {
        H * 0.162f * (0.65f + 0.35f * faceS) * (1f - 0.22f * bigSign)
    } else {
        H * 0.25f * (0.55f + 0.45f * faceS) * (1f - 0.35f * bigSign)    // (smaller under the big clock)
    }

    private fun recordRecentActivity(id: String) {
        if (recentActivities.lastOrNull() != id) {
            recentActivities.remove(id)
            recentActivities.addLast(id)
            while (recentActivities.size > 4) recentActivities.removeFirst()
        }
    }

    /* she starts something now (a voice request: "play football", "spiderman"); false if Modern mode or no such thing */
    fun startActivity(name: String): Boolean {
        if (modernTheme) return false
        val a = Activity.byName(name) ?: return false
        activity?.stop(); activity = if (a.place != place) Travel(a.place, a) else a
        activityRequested = true; recordRecentActivity(a.id)
        textUntil = 0; sayText = ""; heardText = ""; showText = ""; card = null
        setBase(SystemClock.uptimeMillis(), force = true)
        return true
    }

    /* the director: while nobody needs her she does something by herself; disabled completely in Modern adult mode */
    private fun direct(now: Long, dt: Float, free: Boolean) {
        if (modernTheme) {
            activity?.let { if (!it.done) it.stop() }
            activity = null; activityRequested = false; place = World.Place.YARD; iris = 1f; Bus.activity = null
            return
        }
        val a = activity
        if (a != null) {
            if (!free && !a.done) { if (!a.done) a.stop() }
            if (a.done) { activity = null; activityRequested = false; iris = 1f; world.doorOpen = 0f; world.closetOpen = 0f; world.tvOn = 0f; lastTouch = now; nextActivityAt = now + 45_000 + rnd.nextLong(40_000); setBase(now, force = true); Bus.activity = null; return }
            target.reset()
            val going = a.update(dt, stage, target)
            // a trip done: what she went for begins (from where she is)
            if (!going && a is Travel && a.next != null && free) { val n = a.next; n.x = a.x; activity = n; return }
            if (!going && !a.done) a.stop()
            Bus.activity = a.describe()
            return
        }
        if (free && now > nextActivityAt && idleSec(now) > 25) {
            val n = Activity.pick(mood.energy, recentActivities.toList())
            n.x = bx
            activity = if (n.place != place) Travel(n.place, n).also { it.x = bx } else n; recordRecentActivity(n.id)
        }
    }

    /* her pose from what she does now (no activity): breathing, where she looks, the gesture, the music */
    private fun poseNow(now: Long) {
        target.reset()
        val tt = now / 1000f
        val b = sin(tt * 1.8f) * 0.012f
        target.squashX = 1f - b; target.squashY = 1f + b
        target.lookX = sacX * 9f; target.lookY = sacY * 9f
        val g = gesture; val t = (now - gestureAt) / 1000f
        heartAbove = false
        when (g) {
            Gesture.WAVE -> { target.armR = 150f + sin(t * 10f) * 22f; target.handR = Hand.OPEN }
            Gesture.BYE -> { target.armR = 150f + sin(t * 10f) * 22f; target.armL = 150f + sin(t * 10f + 1f) * 22f; target.handR = Hand.OPEN; target.handL = Hand.OPEN }
            Gesture.CHEER -> { target.armL = 165f + sin(t * 8f) * 10f; target.armR = 165f + sin(t * 8f + 1.5f) * 10f; target.jump = abs(sin(t * 6f)) * 0.12f }
            Gesture.SHRUG -> { val u = abs(sin(t * 4f)) * 12f; target.armL = 62f + u; target.armR = 62f + u; target.handL = Hand.OPEN; target.handR = Hand.OPEN }
            Gesture.CLAP -> { val o = abs(sin(t * 7f)) * 35f; target.armL = -45f + o; target.armR = -45f + o }
            Gesture.HEART_HANDS -> { target.armL = 172f; target.armR = 172f; heartAbove = true }
            Gesture.THUMBS_UP -> { target.armR = 78f; target.handR = Hand.THUMB }
            Gesture.FACEPALM -> { target.armR = -150f; target.lean = -4f }
            Gesture.DANCE -> { val p = sin(t * 2 * PI.toFloat() / 0.6f); target.armL = 90f + 60f * p; target.armR = 90f - 60f * p; target.lean = p * 8f; target.jump = abs(p) * 0.12f }
            Gesture.HIDE -> { target.armL = -165f; target.armR = if ((t % 1.6f) > 1.1f) -110f else -165f }
            Gesture.NAMASTE -> { target.armL = -48f; target.armR = -48f; target.handL = Hand.PALM; target.handR = Hand.PALM; target.squashY = 0.97f }
            Gesture.SALUTE -> { target.armR = 158f; target.handR = Hand.FLAT }
            Gesture.HIGH_FIVE -> { target.armR = 140f + abs(sin(t * 3f)) * 8f; target.handR = Hand.OPEN }
            Gesture.JAZZ_HANDS -> { val sh = sin(t * 30f) * 6f; target.armL = 135f + sh; target.armR = 135f - sh; target.handL = Hand.OPEN; target.handR = Hand.OPEN }
            Gesture.FIST_PUMP -> { target.armR = 120f + abs(sin(t * 7f)) * 50f; target.handR = Hand.FIST }
            Gesture.HEAD_SCRATCH -> { target.armR = -168f + sin(t * 16f) * 6f; target.turn = 0.2f }
            Gesture.CHIN_THINK -> { target.armR = -112f; target.handR = Hand.FIST; target.lookX = 0.6f; target.lookY = -0.5f }
            Gesture.STRETCH -> { target.armL = 176f; target.armR = 176f; target.handL = Hand.OPEN; target.handR = Hand.OPEN; target.squashY = 1.06f; target.squashX = 0.96f }
            Gesture.PEEKABOO -> if ((t % 1.8f) < 1.1f) { target.armL = -165f; target.armR = -165f } else { target.armL = 125f; target.armR = 125f; target.handL = Hand.OPEN; target.handR = Hand.OPEN }
            Gesture.SELF_HUG -> { target.armL = -80f + sin(t * 2.5f) * 5f; target.armR = -80f - sin(t * 2.5f) * 5f; target.lean = sin(t * 2.5f) * 3f }
            Gesture.ROCK, Gesture.PAPER, Gesture.SCISSORS -> {
                target.armR = 72f + (if (t < 1.2f) abs(sin(t * PI.toFloat() / 0.4f)) * 45f else 0f)
                target.handR = if (t < 1.2f) Hand.FIST else when (g) { Gesture.PAPER -> Hand.OPEN; Gesture.SCISSORS -> Hand.SCISSORS; else -> Hand.FIST }
            }
            Gesture.NONE -> {}
        }
        // music: a bounce on the beat and a sway
        if (groove > 0.02f) {
            val slow = bpm < 90f; val fast = bpm > 130f
            target.jump += groove * bounce * (if (slow) 0.04f else if (fast) 0.38f else 0.22f); target.lean += groove * sway * (if (slow) 11f else 7f)
            if (fast && beats % 16 == 0 && now - Beat.beatAt < 500) target.lean += groove * 360f * ((now - Beat.beatAt) / 500f)
            target.squashY -= groove * bounce * 0.05f; target.squashX += groove * bounce * 0.04f
            if (g == Gesture.NONE) { target.armL = 30f + groove * bounce * 60f; target.armR = 30f + groove * bounce * 60f }
        }
        // asleep (only in Kids mode: lying down)
        if (!modernTheme && exprName == "sleeping") target.lying = 1f
        // ears: perked while she listens, drooping when sad or sleepy
        target.earDroop = when {
            voice == VoiceState.LISTENING -> -0.35f
            exprName in setOf("sad", "crying", "lonely", "sulky", "worried", "pleading") -> 0.7f
            exprName in setOf("sleepy", "sleeping", "yawn", "bored", "sigh") -> 0.45f
            exprName in setOf("surprised", "shocked", "wow", "excited", "starstruck", "curious") -> -0.3f
            else -> 0f
        }
    }

    private fun ease(p: Pose, t: Pose, dt: Float) {
        val k = 1 - exp(-dt / 0.09f); val kl = 1 - exp(-dt / 0.5f)
        p.lean += (t.lean - p.lean) * k; p.squashX += (t.squashX - p.squashX) * k; p.squashY += (t.squashY - p.squashY) * k
        p.jump += (t.jump - p.jump) * k; p.armL += (t.armL - p.armL) * k; p.armR += (t.armR - p.armR) * k
        p.footL += (t.footL - p.footL) * k; p.footR += (t.footR - p.footR) * k; p.turn += (t.turn - p.turn) * k
        p.lookX += (t.lookX - p.lookX) * k; p.lookY += (t.lookY - p.lookY) * k; p.lying += (t.lying - p.lying) * kl
        p.earDroop += (t.earDroop - p.earDroop) * k; p.shadow = t.shadow
        p.bendL += (t.bendL - p.bendL) * k; p.bendR += (t.bendR - p.bendR) * k; p.sit += (t.sit - p.sit) * kl
        p.earTwitch = max(p.earTwitch * exp(-dt / 0.25f), t.earTwitch)
        p.handL = t.handL; p.handR = t.handR
    }

    private fun drawBuddyWorld(c: Canvas, now: Long, dt: Float, t: Float) {
        val tt = now / 1000f
        val ground = if (modernTheme) H * 0.878f else H * 0.9f
        val r = buddyR()
        val act = if (modernTheme) null else activity
        if (act == null) { poseNow(now); touchPose(now, dt) }
        ease(pose, target, dt)
        val want = act?.x ?: (W * faceX)
        bx = when {
            bx < 0f -> want
            dragging -> dragX
            flying -> bx
            else -> bx + (want - bx) * (1 - exp(-dt / (if (act != null) 0.12f else (if (fallAt > 0) 0.6f else 0.3f))))
        }
        // her face's motion and voice, as the eyes had them
        var l = look
        when (l.motion) {
            Motion.BOUNCE -> pose.jump += abs(sin(t * 2 * PI.toFloat() * 1.6f)) * 0.12f
            Motion.SHAKE -> pose.lean += sin(t * 55f) * 2.5f
            Motion.FLOAT -> pose.jump += (sin(t * 1.6f) + 1f) * 0.04f
            Motion.DART -> { val step = (t / 0.45f).toInt(); val rr = Random(step * 7919 + 17); pose.lookX = (rr.nextFloat() - 0.5f) * 1.2f; pose.lookY = (rr.nextFloat() - 0.5f) * 0.6f }
            Motion.ROLL -> { val a = (t / 1.2f).coerceIn(0f, 1f) * PI.toFloat(); pose.lookX = -cos(a) * 0.8f; pose.lookY = -sin(a) * 0.9f }
            Motion.TALK, Motion.NONE -> {}
        }
        if (talking) talkOpen += ((0.1f + 0.9f * level) - talkOpen) * 0.5f
        var blink = 1f
        val bb = now - blinkAt
        val btt = if (doubleBlink && bb in 180..360) bb - 180 else bb
        if (btt in 0..180) blink = if (btt < 70) 1f - btt / 70f else (btt - 70) / 110f
        blink = blink.coerceIn(0.06f, 1f)
        val glow = when {
            voice == VoiceState.LISTENING -> 0.45f + 0.55f * level
            talking -> 0.35f + 0.65f * level
            voice == VoiceState.THINKING -> 0.45f + 0.3f * sin(tt * 6f)
            groove > 0.1f -> 0.2f + 0.8f * bounce * groove
            else -> 0.15f + 0.08f * sin(tt * 1.5f)
        }
        val dim = if (!modernTheme && (exprName == "sleeping" || pose.lying > 0.5f)) 0.55f else 1f
        world.modernTheme = modernTheme
        buddy.modern = modernTheme
        scene.drawBack(c, W.toInt(), H.toInt(), tt, bx, ground - r * 1.1f, r * 2.2f, dim, modern = modernTheme)
        world.draw(c, place, W.toInt(), H.toInt(), scene.sky, tt)
        act?.drawBack(c, stage)
        pose.lyingDir = act?.lyingDir ?: -1f; pose.lyingAngle = act?.lyingAngle ?: 65f
        val rs = r * (1f - (act?.smaller ?: 0f))
        val stand = act?.floor ?: ground
        val ct = act as? CostumeTime
        val wx = Bus.weatherSky; val outside = place == World.Place.YARD
        val hot = outside && Bus.weatherTemp >= 32
        val cold = outside && Bus.weatherTemp in -50..13
        buddy.headphones = !modernTheme && groove > 0.3f
        when (outfit) {
            "none" -> { buddy.hat = 0; buddy.scarf = false; buddy.bow = false; buddy.glasses = false; buddy.fan = false; buddy.coldBreath = false }
            "hat" -> { buddy.hat = if (modernTheme) 0 else 2; buddy.scarf = false; buddy.bow = false; buddy.glasses = false; buddy.fan = false; buddy.coldBreath = false }
            "santa" -> { buddy.hat = if (modernTheme) 0 else 1; buddy.scarf = false; buddy.bow = false; buddy.glasses = false; buddy.fan = false; buddy.coldBreath = false }
            "scarf" -> { buddy.hat = 0; buddy.scarf = !modernTheme; buddy.bow = false; buddy.glasses = false; buddy.fan = false; buddy.coldBreath = false }
            "bow" -> { buddy.hat = 0; buddy.scarf = false; buddy.bow = !modernTheme; buddy.glasses = false; buddy.fan = false; buddy.coldBreath = false }
            "glasses" -> { buddy.hat = 0; buddy.scarf = false; buddy.bow = false; buddy.glasses = !modernTheme; buddy.fan = false; buddy.coldBreath = false }
            else -> {
                buddy.hat = if (modernTheme) 0 else when (seasonNow()) { 1 -> 1; 3 -> 2; else -> 0 }
                buddy.scarf = !modernTheme && Bus.weatherTemp in -50..13
                buddy.bow = false; buddy.glasses = !modernTheme && hot
                buddy.fan = !modernTheme && hot && act == null && gesture == Gesture.NONE && ringLabel == null
                buddy.coldBreath = !modernTheme && cold
            }
        }
        val runningTimer = timers.any { it.timer && !it.paused }
        val remActive = now < Bus.reminderActiveUntil
        buddy.taskProp = when {
            act != null -> 0
            ringLabel != null -> 1
            Bus.camera -> 4
            remActive -> 3
            runningTimer -> 2
            else -> 0
        }
        if (act == null && gesture == Gesture.NONE) when {
            buddy.taskProp in 1..4 -> { pose.armR = 95f; pose.handR = Hand.FIST }
            buddy.fan -> { pose.armR = 112f + sin(tt * 6f) * 14f; pose.handR = Hand.FIST }
            card != null -> { pose.armR = 72f; pose.handR = Hand.THUMB }
        }
        buddy.umbrella = !modernTheme && outside && act == null && (wx.contains("rain") || wx.contains("drizzle") || wx.contains("shower") || wx.contains("thunder"))
        scene.rain = if (outside && (wx.contains("rain") || wx.contains("drizzle") || wx.contains("shower") || wx.contains("thunder"))) (if (modernTheme) 0.45f else 1f) else 0f
        if (buddy.umbrella && gesture == Gesture.NONE) { pose.armR = 150f }
        buddy.costume = act?.costume ?: 0; buddy.capeWind = ct?.capeWind ?: 0.3f; buddy.capeOpen = ct?.capeOpen ?: 0f
        buddy.draw(c, bx, stand, rs, pose, l, blink, if (talking) talkOpen else -1f, glow, tt, dt)
        if (pose.lying < 0.5f) drawEffect(c, l.effect, t, buddy.eyeCX, buddy.eyeCY, buddy.eyeW * 2f, buddy.eyeH * 2f, buddy.eyeSep, l)
        if (heartAbove) { fill.color = Colors.PINK; heart(path, bx, buddy.headTop - H * 0.02f, W * 0.04f); c.drawPath(path, fill) }
        act?.drawFront(c, stage)
        if (place == World.Place.YARD) scene.drawFront(c, W.toInt(), H.toInt(), tt)
        if (!modernTheme) drawSeason(c, now, dt)
        tempo(now); drawMusicBits(c, now, dt)
        drawSigns(c, now)
        if (NowPlaying.title != null) drawNowPlaying(c) else npRect.setEmpty()
        // the round wipe between the yard and her room
        if (iris < 0.999f) {
            val rr = iris * hypot(W, H)
            path.reset(); path.fillType = Path.FillType.EVEN_ODD; path.addRect(0f, 0f, W, H, Path.Direction.CW); path.addCircle(bx, stand - r, maxOf(rr, 0.5f), Path.Direction.CW)
            fill.color = 0xFF000000.toInt(); c.drawPath(path, fill); path.fillType = Path.FillType.WINDING
        }
        // her bubble: what she says now (short), or a word from what she is doing
        val now2 = SystemClock.uptimeMillis()
        val words = when {
            !sideLayout && textA > 0.3f && sayText.isNotEmpty() && card == null -> sayText
            now2 < sayWordUntil -> sayWord
            else -> ""
        }
        bubbleWords = words; bubbleX = bx
        // the white bubble / frosted pill: what she says
        if (!sideLayout && card == null && ringLabel == null && train == null && (place == World.Place.YARD || modernTheme)) drawSignClock(c, bigSign) else signRect.setEmpty()
        if (bubbleWords.isNotEmpty()) scene.bubble(c, bubbleWords, bubbleX, buddy.headTop - H * 0.015f, bubbleX, W.toInt(), H.toInt(), 255, signRect, modern = modernTheme)
    }

    /* the buddy's words when they are short: what she heard, small at the top (what she says is in the bubble) */
    private fun drawHeardTop(c: Canvas, a: Float) {
        if (heardText.isEmpty()) return
        val l = layout("\u201C" + heardText + "\u201D", H * 0.04f, (W * 0.5f).toInt(), 0xFFE6E2F5.toInt(), (220 * a).toInt(), 1, true)
        c.save(); c.translate(W * 0.25f, H * 0.03f); l.draw(c); c.restore()
    }

    // ---------------------------------------------------------------- music, weather, festivals (her world reacts)

    private val notes = Array(8) { floatArrayOf(-1f, 0f, 0f, 0f) }       // x, y, age (-1: none), wobble seed
    private val npRect = RectF(); private val npPrev = RectF(); private val npPlay = RectF(); private val npNext = RectF()
    private val beatTimes = ArrayDeque<Long>()
    private var bpm = 110f
    private val snow = Array(40) { floatArrayOf(rnd.nextFloat(), rnd.nextFloat(), 0.5f + rnd.nextFloat()) }
    private val fw = Array(5) { floatArrayOf(-1f, 0f, 0f, 0f) }            // fireworks: x, y, age, hue

    /* today's season: 1 Christmas week, 2 New Year's night, 3 her user's birthday (from what she remembers) */
    private var seasonAt = 0L; private var season = 0
    private fun seasonNow(): Int {
        val now = System.currentTimeMillis(); if (now - seasonAt < 60_000) return season
        seasonAt = now
        val c = Calendar.getInstance(); val m = c.get(Calendar.MONTH); val d = c.get(Calendar.DAY_OF_MONTH); val h = c.get(Calendar.HOUR_OF_DAY)
        val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
        val bday = Notes.facts(context).firstOrNull { it.contains("birthday", true) }?.lowercase()?.let { f ->
            val mi = months.indexOfFirst { f.contains(it) }; val di = Regex("\\b(\\d{1,2})\\b").find(f)?.groupValues?.get(1)?.toIntOrNull()
            if (mi >= 0 && di != null) mi to di else null }
        season = when {
            bday != null && bday.first == m && bday.second == d -> 3
            (m == Calendar.DECEMBER && d == 31 && h >= 21) || (m == Calendar.JANUARY && d == 1 && h < 3) -> 2
            m == Calendar.DECEMBER && d in 20..26 -> 1
            else -> 0
        }
        return season
    }

    /* the tempo from the last beats: a sway when slow, a bounce, hops and a spin when fast */
    private fun tempo(now: Long) {
        if (Beat.beatAt != 0L && (beatTimes.isEmpty() || beatTimes.last() != Beat.beatAt)) { beatTimes.addLast(Beat.beatAt); while (beatTimes.size > 12) beatTimes.removeFirst() }
        if (beatTimes.size >= 6) { val span = (beatTimes.last() - beatTimes.first()).toFloat() / (beatTimes.size - 1); if (span in 250f..1500f) bpm += (60_000f / span - bpm) * 0.1f }
    }

    private fun drawMusicBits(c: Canvas, now: Long, dt: Float) {
        if (groove < 0.05f) return
        // a note from her head on the beat, floating up and fading
        if (Beat.beatAt != lastNoteBeat) { lastNoteBeat = Beat.beatAt
            notes.firstOrNull { it[2] < 0f }?.let { it[0] = buddy.centerX + (rnd.nextFloat() - 0.5f) * buddy.radius; it[1] = buddy.headTop + buddy.radius * 0.3f; it[2] = 0f; it[3] = rnd.nextFloat() * 6f } }
        text.textAlign = Paint.Align.CENTER
        for (n in notes) if (n[2] >= 0f) {
            n[2] += dt; n[1] -= buddy.radius * 0.8f * dt
            if (n[2] > 2.2f) { n[2] = -1f; continue }
            text.color = PARTY[(n[3] * 10).toInt() % PARTY.size]; text.alpha = (255 * groove * (1 - n[2] / 2.2f)).toInt(); text.textSize = buddy.radius * 0.35f
            c.drawText(if ((n[3] * 10).toInt() % 2 == 0) "\u266A" else "\u266B", n[0] + sin(n[2] * 4f + n[3]) * buddy.radius * 0.15f, n[1], text)
        }
        text.alpha = 255
    }
    private var lastNoteBeat = 0L

    /* Compact 2-row Now Playing card (top left): title on top row, controls cleanly underneath */
    private fun drawNowPlaying(c: Canvas) {
        val title = NowPlaying.title ?: return
        if (card != null || textA > 0.3f || ringLabel != null) { npRect.setEmpty(); return }
        val w = W * 0.255f; val h = H * 0.17f; val x = W * 0.02f; val y = H * 0.035f; val rad = H * 0.032f
        npRect.set(x, y, x + w, y + h)
        fill.color = 0xE6FFFFFF.toInt(); c.drawRoundRect(npRect, rad, rad, fill)
        stroke.color = 0x261E224D; stroke.strokeWidth = H * 0.004f; c.drawRoundRect(npRect, rad, rad, stroke)
        // Top row: pink music icon + song title
        val badgeR = h * 0.15f; val badgeX = x + h * 0.26f; val badgeY = y + h * 0.27f
        fill.color = 0xFFFF7EB3.toInt(); c.drawCircle(badgeX, badgeY, badgeR, fill)
        text.color = 0xFFFFFFFF.toInt(); text.textSize = h * 0.20f; text.textAlign = Paint.Align.CENTER; c.drawText("\u266B", badgeX, badgeY + h * 0.07f, text)
        val tw = (w - h * 0.56f).toInt().coerceAtLeast(20)
        val labelTxt = if (NowPlaying.artist.isNotEmpty() && title.length < 18) "$title \u00B7 ${NowPlaying.artist}" else title
        val l1 = layout(labelTxt, h * 0.20f, tw, 0xFF1E224D.toInt(), 255, 1, false, medium = true)
        c.save(); c.translate(x + h * 0.48f, y + h * 0.15f); l1.draw(c); c.restore()
        // Subtle divider + bottom row media controls
        stroke.color = 0x1F1E224D; stroke.strokeWidth = H * 0.003f
        c.drawLine(x + h * 0.14f, y + h * 0.51f, x + w - h * 0.14f, y + h * 0.51f, stroke)
        val cy = y + h * 0.74f; val br = h * 0.18f
        val px0 = x + w * 0.22f; val px1 = x + w * 0.50f; val px2 = x + w * 0.78f
        npPrev.set(px0 - br * 1.25f, cy - br * 1.15f, px0 + br * 1.25f, cy + br * 1.15f)
        npPlay.set(px1 - br * 1.25f, cy - br * 1.15f, px1 + br * 1.25f, cy + br * 1.15f)
        npNext.set(px2 - br * 1.25f, cy - br * 1.15f, px2 + br * 1.25f, cy + br * 1.15f)
        fill.color = 0xFF1E224D.toInt()
        fun tri(cx: Float, dir: Float, sz: Float = br) {
            path.reset(); path.moveTo(cx - dir * sz * 0.36f, cy - sz * 0.48f); path.lineTo(cx + dir * sz * 0.48f, cy); path.lineTo(cx - dir * sz * 0.36f, cy + sz * 0.48f); path.close(); c.drawPath(path, fill)
        }
        tri(px0 + br * 0.08f, -1f, br * 0.85f); c.drawRect(px0 - br * 0.44f, cy - br * 0.40f, px0 - br * 0.28f, cy + br * 0.40f, fill)
        c.drawCircle(px1, cy, br * 1.02f, fill); fill.color = 0xFFFFFFFF.toInt()
        if (NowPlaying.playing) {
            c.drawRect(px1 - br * 0.32f, cy - br * 0.38f, px1 - br * 0.08f, cy + br * 0.38f, fill)
            c.drawRect(px1 + br * 0.08f, cy - br * 0.38f, px1 + br * 0.32f, cy + br * 0.38f, fill)
        } else tri(px1 + br * 0.06f, 1f, br * 0.88f)
        fill.color = 0xFF1E224D.toInt()
        tri(px2 - br * 0.08f, 1f, br * 0.85f); c.drawRect(px2 + br * 0.28f, cy - br * 0.40f, px2 + br * 0.44f, cy + br * 0.40f, fill)
    }

    private fun nowPlayingTap(x: Float, y: Float): Boolean {
        if (npRect.isEmpty || !npRect.contains(x, y)) return false
        when { npPrev.contains(x, y) -> NowPlaying.prev(); npPlay.contains(x, y) -> NowPlaying.toggle(); npNext.contains(x, y) -> NowPlaying.next() }
        Sfx.play("pop"); return true
    }

    /* the weather and the season in her yard: rain, snow at Christmas, fireworks at New Year */
    private fun drawSeason(c: Canvas, now: Long, dt: Float) {
        val s = seasonNow()
        if (s == 1 && place == World.Place.YARD) {
            fill.color = 0xFFFFFFFF.toInt()
            for (f in snow) { f[1] += dt * 0.05f * f[2]; if (f[1] > 1f) { f[1] = 0f; f[0] = rnd.nextFloat() }
                fill.alpha = 200; c.drawCircle((f[0] + sin(now / 1500f + f[2] * 5) * 0.01f) * W, f[1] * H * 0.9f, H * 0.006f * f[2], fill) }
            fill.alpha = 255
        }
        if (s == 2 && place == World.Place.YARD) {
            if (rnd.nextFloat() < dt * 0.8f) fw.firstOrNull { it[2] < 0f }?.let { it[0] = W * (0.3f + rnd.nextFloat() * 0.6f); it[1] = H * (0.1f + rnd.nextFloat() * 0.25f); it[2] = 0f; it[3] = rnd.nextFloat() }
            for (f in fw) if (f[2] >= 0f) { f[2] += dt; if (f[2] > 1.4f) { f[2] = -1f; continue }
                val k = f[2] / 1.4f; fill.color = PARTY[(f[3] * PARTY.size).toInt() % PARTY.size]; fill.alpha = (255 * (1 - k)).toInt()
                for (i in 0 until 14) { val a = i * 2 * PI.toFloat() / 14; c.drawCircle(f[0] + cos(a) * H * 0.12f * k, f[1] + sin(a) * H * 0.12f * k + k * k * H * 0.03f, H * 0.007f, fill) } }
            fill.alpha = 255
        }
    }

    /* the music's ups and downs along the bottom: low notes in the middle, high ones outwards, cyan to violet */
    private fun drawBars(c: Canvas, a: Float) {
        val n = Beat.BANDS
        for (b in 0 until n) shownBands[b] += (Beat.bands[b] - shownBands[b]) * 0.5f
        val gap = W * 0.006f; val bw = (W * 0.7f / (2 * n)) - gap
        val base = H * 0.985f; val maxH = H * 0.12f
        fill.shader = null
        for (b in 0 until n) {
            val v = shownBands[b]
            val h = maxH * (0.06f + 0.94f * v * v) * a
            fill.color = if (buddyMode) mixColor(0xFFFFF1D6.toInt(), 0xFFFFB38A.toInt(), b / (n - 1f)) else mixColor(Colors.CYAN, 0xFFB07BFF.toInt(), b / (n - 1f))
            fill.alpha = (255 * a * (0.55f + 0.45f * v)).toInt()
            for (side in intArrayOf(-1, 1)) {
                val x = W / 2 + side * (b * (bw + gap) + gap / 2) + (if (side < 0) -bw else 0f)
                rect.set(x, base - h, x + bw, base)
                c.drawRoundRect(rect, bw / 2, bw / 2, fill)
            }
        }
        fill.alpha = 255
    }

    // ---------------------------------------------------------------- the face

    private fun eyeColor(l: Look): Int {
        val b = l.bright.coerceIn(0f, 1f)
        return mixColor(0xFF000000.toInt(), l.color, b)
    }

    private fun drawFace(c: Canvas, l0: Look, t: Float, now: Long, pop: Float) {
        var l = l0
        var dx = 0f; var dy = 0f
        when (l.motion) {
            Motion.BOUNCE -> dy = -abs(sin(t * 2 * PI.toFloat() * 1.6f)) * 0.035f * H
            Motion.SHAKE -> dx = sin(t * 55f) * 0.006f * W
            Motion.FLOAT -> dy = sin(t * 1.6f) * 0.015f * H
            Motion.DART -> {
                val step = (t / 0.45f).toInt()
                val r = Random(step * 7919 + 17)
                l = l.copy(lookX = l.lookX + (r.nextFloat() - 0.5f) * 0.08f, lookY = l.lookY + (r.nextFloat() - 0.5f) * 0.04f)
            }
            Motion.ROLL -> {
                val a = (t / 1.2f).coerceIn(0f, 1f) * PI.toFloat()
                l = l.copy(lookX = -cos(a) * 0.07f, lookY = -sin(a) * 0.10f)
            }
            Motion.TALK -> l = l.copy(mouthOpen = 0.2f + 0.6f * abs(sin(t * 9f)) * (0.6f + 0.4f * abs(sin(t * 2.3f))))
            Motion.NONE -> {}
        }
        if (talking) {                                   // speaking: whatever she feels, the mouth opens as loud as she is
            talkOpen += ((0.1f + 0.9f * level) - talkOpen) * 0.5f
            l = l.copy(mouth = Mouth.O, mouthOpen = talkOpen)
        }
        val darting = l.motion == Motion.DART || l.motion == Motion.ROLL
        val lookX = l.lookX + (if (darting) 0f else sacX)
        val lookY = l.lookY + (if (darting) 0f else sacY)

        val ew = 0.16f * W * l.w
        val eh = 0.42f * H * l.h * pop
        val sep = 0.17f * W
        val cx = W / 2 + lookX * W + dx
        val cy = 0.44f * H + lookY * H + dy
        val col = eyeColor(l)

        // a blink: the eyes close and open in 180 ms (twice now and then)
        var blink = 1f
        val b = now - blinkAt
        val bt = if (doubleBlink && b in 180..360) b - 180 else b
        if (bt in 0..180) blink = if (bt < 70) 1f - bt / 70f else (bt - 70) / 110f
        blink = blink.coerceIn(0.06f, 1f)

        for (side in 0..1) {
            val left = side == 0
            val size = if (left) l.sizeL else l.sizeR
            // the eye towards where she looks grows a little, as RoboEyes do
            val depth = (1f + (if (left) -lookX else lookX) * 0.6f).coerceIn(0.96f, 1.05f)
            val ex = cx + (if (left) -sep else sep)
            val shape = if (left) l.shape else l.rightShape()
            drawEye(c, shape, ex, cy, ew * size * depth, eh * size * depth * (if (shape == EyeShape.NORMAL) blink else 1f), l, left, col, t)
        }
        if (l.shape == EyeShape.SHADES) {            // the bridge of the sunglasses
            stroke.color = col; stroke.strokeWidth = ew * 0.08f
            c.drawLine(cx - sep + ew * 0.55f, cy - eh * 0.08f, cx + sep - ew * 0.55f, cy - eh * 0.08f, stroke)
        }

        // cheeks
        if (l.blush > 0.03f) {
            fill.color = Colors.BLUSH; fill.alpha = (190 * l.blush.coerceIn(0f, 1f)).toInt()
            for (side in 0..1) {
                val bx = cx + (if (side == 0) -(sep + ew * 0.18f) else sep + ew * 0.18f)
                val by = cy + eh * 0.6f
                rect.set(bx - ew * 0.3f, by - eh * 0.07f, bx + ew * 0.3f, by + eh * 0.07f)
                c.drawRoundRect(rect, eh * 0.07f, eh * 0.07f, fill)
            }
            fill.alpha = 255
        }

        drawMouth(c, l, cx, 0.8f * H + lookY * H * 0.5f + dy, col)
        drawEffect(c, l.effect, t, cx, cy, ew, eh, sep, l)
    }

    private fun drawEye(c: Canvas, shape: EyeShape, ex: Float, ey: Float, ew: Float, eh: Float, l: Look, left: Boolean, col: Int, t: Float) {
        fill.color = col; stroke.color = col
        when (shape) {
            EyeShape.NORMAL -> {
                rect.set(ex - ew / 2, ey - eh / 2, ex + ew / 2, ey + eh / 2)
                val r = min(ew, eh) / 2 * l.round.coerceIn(0f, 1f)
                c.save()
                path.reset(); path.addRoundRect(rect, r, r, Path.Direction.CW)
                c.clipPath(path)
                c.drawRect(rect, fill)
                if (eh > 0.35f * 0.42f * H) {          // a highlight while the eye is open enough
                    fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 120
                    rect2.set(rect.left + ew * 0.16f, rect.top + eh * 0.12f, rect.left + ew * 0.38f, rect.top + eh * 0.25f)
                    c.drawRoundRect(rect2, ew * 0.06f, ew * 0.06f, fill)
                    fill.color = col; fill.alpha = 255
                }
                // the upper lid, tilted: + inner corner down (angry), - outer corner down (sad)
                val lid = if (left) l.lidL else l.lidR
                val base = rect.top + lid * eh
                val k = l.tilt * 0.28f * eh
                val yInner = base + k; val yOuter = base - k * 0.45f
                if (lid > 0.002f || abs(l.tilt) > 0.01f) {
                    val yL = if (left) yOuter else yInner
                    val yR = if (left) yInner else yOuter
                    path2.reset()
                    path2.moveTo(rect.left - 4, rect.top - 4); path2.lineTo(rect.right + 4, rect.top - 4)
                    path2.lineTo(rect.right + 4, yR); path2.lineTo(rect.left - 4, yL); path2.close()
                    c.drawPath(path2, black)
                }
                // cheeks pushing up from below: smiling eyes
                if (l.lidBottom > 0.002f) {
                    val top = rect.bottom - l.lidBottom * eh
                    rect2.set(rect.left - ew * 0.3f, top, rect.right + ew * 0.3f, top + eh * 1.3f)
                    c.drawOval(rect2, black)
                }
                c.restore()
            }
            EyeShape.HAPPY_ARC -> {                        // ^
                stroke.strokeWidth = ew * 0.2f
                rect.set(ex - ew * 0.42f, ey - eh * 0.12f, ex + ew * 0.42f, ey + eh * 0.5f)
                c.drawArc(rect, 200f, 140f, false, stroke)
            }
            EyeShape.CLOSED -> {                           // a content U
                stroke.strokeWidth = ew * 0.18f
                rect.set(ex - ew * 0.42f, ey - eh * 0.4f, ex + ew * 0.42f, ey + eh * 0.15f)
                c.drawArc(rect, 20f, 140f, false, stroke)
            }
            EyeShape.LINE -> {                             // asleep
                stroke.strokeWidth = ew * 0.15f
                c.drawLine(ex - ew * 0.38f, ey + eh * 0.12f, ex + ew * 0.38f, ey + eh * 0.12f, stroke)
            }
            EyeShape.HEART -> {
                val s = ew * (1.05f + 0.08f * sin(t * 8f))
                heart(path, ex, ey, s); c.drawPath(path, fill)
            }
            EyeShape.STAR -> {
                star(path, ex, ey, ew * 0.58f, ew * 0.26f, t * 40f); c.drawPath(path, fill)
            }
            EyeShape.SPIRAL -> {
                stroke.strokeWidth = ew * 0.07f
                path.reset()
                val turns = 3f; val n = 90
                for (i in 0..n) {
                    val f = i / n.toFloat()
                    val a = f * turns * 2 * PI.toFloat() + t * 6f * (if (left) 1 else -1)
                    val r = f * ew * 0.48f
                    val x = ex + cos(a) * r; val y = ey + sin(a) * r
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                c.drawPath(path, stroke)
            }
            EyeShape.CROSS -> {
                stroke.strokeWidth = ew * 0.16f
                val d = ew * 0.3f
                c.drawLine(ex - d, ey - d, ex + d, ey + d, stroke); c.drawLine(ex - d, ey + d, ex + d, ey - d, stroke)
            }
            EyeShape.SHADES -> {
                path.reset()
                path.moveTo(ex - ew * 0.62f, ey - eh * 0.2f); path.lineTo(ex + ew * 0.62f, ey - eh * 0.2f)
                path.lineTo(ex + ew * 0.5f, ey + eh * 0.2f); path.quadTo(ex, ey + eh * 0.32f, ex - ew * 0.5f, ey + eh * 0.2f)
                path.close()
                c.drawPath(path, fill)
                fill.color = 0xFFFFFFFF.toInt(); fill.alpha = 150
                path2.reset()
                path2.moveTo(ex - ew * 0.35f, ey - eh * 0.14f); path2.lineTo(ex - ew * 0.18f, ey - eh * 0.14f)
                path2.lineTo(ex - ew * 0.34f, ey + eh * 0.14f); path2.lineTo(ex - ew * 0.48f, ey + eh * 0.14f); path2.close()
                c.drawPath(path2, fill)
                fill.color = col; fill.alpha = 255
            }
        }
    }

    private fun drawMouth(c: Canvas, l: Look, mx: Float, my: Float, col: Int) {
        if (l.mouth == Mouth.NONE) return
        val mw = 0.075f * W * l.mouthW
        val open = l.mouthOpen.coerceIn(0f, 1f)
        stroke.color = col; fill.color = col
        stroke.strokeWidth = 0.016f * W
        when (l.mouth) {
            Mouth.SMILE -> {
                val d = 0.03f * H + 0.06f * H * open
                rect.set(mx - mw / 2, my - d, mx + mw / 2, my + d)
                c.drawArc(rect, 20f, 140f, false, stroke)
            }
            Mouth.GRIN, Mouth.TONGUE -> {
                val d = 0.04f * H + 0.08f * H * open
                rect.set(mx - mw / 2, my - d, mx + mw / 2, my + d)
                if (l.mouth == Mouth.GRIN) c.drawArc(rect, 0f, 180f, true, fill)
                else {
                    c.drawArc(rect, 15f, 150f, false, stroke)
                    fill.color = Colors.PINK
                    rect2.set(mx - mw * 0.18f, my + d * 0.55f, mx + mw * 0.18f, my + d * 1.5f)
                    c.drawArc(rect2, 0f, 180f, true, fill)
                    fill.color = col
                }
            }
            Mouth.O -> {
                val rx = mw * (0.2f + 0.2f * open); val ry = 0.025f * H + 0.05f * H * open
                rect.set(mx - rx, my - ry, mx + rx, my + ry)
                c.drawOval(rect, fill)
            }
            Mouth.FROWN -> {
                val d = 0.03f * H + 0.04f * H * open
                rect.set(mx - mw / 2, my, mx + mw / 2, my + 2 * d)
                c.drawArc(rect, 200f, 140f, false, stroke)
            }
            Mouth.FLAT -> c.drawLine(mx - mw / 2, my, mx + mw / 2, my, stroke)
            Mouth.WAVY -> {
                path.reset()
                val n = 24
                for (i in 0..n) {
                    val f = i / n.toFloat()
                    val x = mx - mw / 2 + f * mw
                    val y = my + sin(f * 3 * PI.toFloat()) * 0.012f * H
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                c.drawPath(path, stroke)
            }
            Mouth.CAT -> {                                 // w
                val q = mw / 4; val d = 0.025f * H + 0.02f * H * open
                rect.set(mx - 2 * q, my - d, mx, my + d); c.drawArc(rect, 20f, 140f, false, stroke)
                rect.set(mx, my - d, mx + 2 * q, my + d); c.drawArc(rect, 20f, 140f, false, stroke)
            }
            Mouth.NONE -> {}
        }
    }

    private fun drawEffect(c: Canvas, e: Effect, t: Float, cx: Float, cy: Float, ew: Float, eh: Float, sep: Float, l: Look) {
        val topR = cx + sep + ew * 0.75f
        when (e) {
            Effect.HEARTS -> {
                fill.color = Colors.PINK
                for (i in 0..2) {
                    val p = ((t * 0.5f + i / 3f) % 1f)
                    fill.alpha = (255 * (1 - p)).toInt()
                    heart(path, topR + sin(p * 6 + i) * W * 0.02f - i * W * 0.03f, cy - eh * 0.3f - p * H * 0.35f, W * (0.035f + 0.01f * i))
                    c.drawPath(path, fill)
                }
                fill.alpha = 255
            }
            Effect.TEARS -> {
                fill.color = 0xFF6EC8FF.toInt()
                for (side in 0..1) for (i in 0..1) {
                    val p = ((t * 0.8f + i * 0.5f) % 1f)
                    val x = cx + (if (side == 0) -sep - ew * 0.25f else sep + ew * 0.25f)
                    val y = cy + eh * 0.4f + p * H * 0.35f
                    fill.alpha = (255 * (1 - p * 0.8f)).toInt()
                    drop(path, x, y, W * 0.018f); c.drawPath(path, fill)
                }
                fill.alpha = 255
            }
            Effect.SWEAT -> {
                val p = (t * 0.6f) % 1f
                fill.color = 0xFF8FD8FF.toInt(); fill.alpha = (255 * (1 - p * 0.6f)).toInt()
                drop(path, topR - ew * 0.15f, cy - eh * 0.55f + p * eh * 0.5f, W * 0.022f); c.drawPath(path, fill)
                fill.alpha = 255
            }
            Effect.ZZZ -> {
                text.color = eyeColor(l)
                for (i in 0..2) {
                    val p = ((t * 0.35f + i / 3f) % 1f)
                    text.alpha = (255 * (1 - p)).toInt(); text.textSize = H * (0.06f + 0.05f * p)
                    c.drawText("Z", topR + p * W * 0.06f, cy - eh * 0.2f - p * H * 0.3f, text)
                }
                text.alpha = 255
            }
            Effect.QUESTION, Effect.EXCLAIM -> {
                text.color = eyeColor(l); text.textSize = H * 0.16f
                val bob = sin(t * 5f) * H * 0.015f
                c.drawText(if (e == Effect.QUESTION) "?" else "!", topR, cy - eh * 0.3f + bob, text)
            }
            Effect.ANGER -> {                              // the cross-shaped vein, beating
                stroke.color = Colors.RED; stroke.strokeWidth = W * 0.008f
                val s = W * 0.025f * (1f + 0.15f * sin(t * 12f))
                val ax = cx - sep - ew * 0.75f; val ay = cy - eh * 0.6f
                for (q in 0..3) {
                    val a = q * 90f
                    rect.set(ax - s, ay - s, ax + s, ay + s)
                    c.save(); c.rotate(a, ax, ay)
                    c.drawArc(rect.left - s, rect.top - s, rect.left + s * 0.9f, rect.top + s * 0.9f, 0f, 90f, false, stroke)
                    c.restore()
                }
            }
            Effect.STARS -> {
                fill.color = Colors.YELLOW
                for (i in 0..4) {
                    val a = i * 1.3f + t * 0.8f
                    val tw = abs(sin(t * 3f + i))
                    fill.alpha = (255 * tw).toInt()
                    star(path, cx + cos(a) * W * 0.36f, cy + sin(a) * H * 0.3f, W * 0.018f * (0.6f + tw), W * 0.007f, 0f)
                    c.drawPath(path, fill)
                }
                fill.alpha = 255
            }
            Effect.NOTES -> {
                text.color = eyeColor(l)
                for (i in 0..2) {
                    val p = ((t * 0.4f + i / 3f) % 1f)
                    text.alpha = (255 * (1 - p)).toInt(); text.textSize = H * 0.09f
                    c.drawText(if (i % 2 == 0) "\u266A" else "\u266B", topR + sin(p * 5 + i) * W * 0.03f, cy - p * H * 0.4f, text)
                }
                text.alpha = 255
            }
            Effect.STEAM -> {
                stroke.color = 0xFFBFC6CC.toInt(); stroke.strokeWidth = W * 0.006f
                for (side in 0..1) {
                    val p = (t * 0.9f + side * 0.5f) % 1f
                    stroke.alpha = (200 * (1 - p)).toInt()
                    val x = cx + (if (side == 0) -sep - ew * 0.8f else sep + ew * 0.8f)
                    val y = cy - eh * 0.45f - p * H * 0.15f
                    rect.set(x - W * 0.02f, y - W * 0.02f, x + W * 0.02f, y + W * 0.02f)
                    c.drawArc(rect, 0f, 300f, false, stroke)
                }
                stroke.alpha = 255
            }
            Effect.IDEA -> {
                val glow = 0.7f + 0.3f * abs(sin(t * 4f))
                fill.color = Colors.YELLOW; fill.alpha = (255 * glow).toInt()
                val bx = cx; val by = cy - eh * 0.85f
                c.drawCircle(bx, by, W * 0.03f, fill)
                rect.set(bx - W * 0.014f, by + W * 0.025f, bx + W * 0.014f, by + W * 0.045f)
                c.drawRect(rect, fill)
                fill.alpha = 255
            }
            Effect.CONFETTI -> {                                   // little bits falling, many colours
                for (i in 0..13) {
                    val p = ((t * 0.35f + i * 0.071f) % 1f)
                    val x = W * (0.08f + (i * 0.137f % 1f) * 0.84f) + sin(t * 3f + i) * W * 0.01f
                    val y = -H * 0.05f + p * H * 1.05f
                    fill.color = PARTY[i % PARTY.size]; fill.alpha = (230 * (1 - p * 0.5f)).toInt()
                    c.save(); c.rotate(t * 200f + i * 40f, x, y)
                    rect.set(x - W * 0.007f, y - H * 0.008f, x + W * 0.007f, y + H * 0.008f); c.drawRect(rect, fill)
                    c.restore()
                }
                fill.alpha = 255
            }
            Effect.SHINE -> {                                      // the sparkle in big pleading eyes
                fill.color = 0xFFFFFFFF.toInt()
                for (s in intArrayOf(-1, 1)) {
                    val ex = cx + s * sep
                    fill.alpha = 235; c.drawCircle(ex - ew * 0.18f, cy - eh * 0.2f, ew * 0.13f, fill)
                    fill.alpha = 180; c.drawCircle(ex + ew * 0.12f, cy + eh * 0.12f, ew * 0.06f, fill)
                }
                fill.alpha = 255
            }
            Effect.NONE -> {}
        }
    }

    // ---------------------------------------------------------------- the arms

    /* where each hand goes for the gesture now (null: that arm rests) */
    private fun hands(g: Gesture, t: Float): Pair<FloatArray?, FloatArray?> = when (g) {
        Gesture.WAVE -> null to floatArrayOf(W * 0.86f + sin(t * 10f) * W * 0.035f, H * 0.3f)
        Gesture.BYE -> floatArrayOf(W * 0.14f + sin(t * 10f + 1f) * W * 0.035f, H * 0.3f) to floatArrayOf(W * 0.86f + sin(t * 10f) * W * 0.035f, H * 0.3f)
        Gesture.CHEER -> floatArrayOf(W * 0.12f, H * 0.2f + sin(t * 8f) * H * 0.04f) to floatArrayOf(W * 0.88f, H * 0.2f + sin(t * 8f + 1.5f) * H * 0.04f)
        Gesture.SHRUG -> { val u = abs(sin(t * 4f)) * H * 0.04f; floatArrayOf(W * 0.15f, H * 0.62f - u) to floatArrayOf(W * 0.85f, H * 0.62f - u) }
        Gesture.CLAP -> { val gap = W * 0.04f + abs(sin(t * 7f)) * W * 0.07f; floatArrayOf(W * 0.5f - gap, H * 0.86f) to floatArrayOf(W * 0.5f + gap, H * 0.86f) }
        Gesture.HEART_HANDS -> floatArrayOf(W * 0.45f, H * 0.12f) to floatArrayOf(W * 0.55f, H * 0.12f)
        Gesture.THUMBS_UP -> null to floatArrayOf(W * 0.83f, H * 0.6f + sin(t * 3f) * H * 0.01f)
        Gesture.FACEPALM -> null to floatArrayOf(W * 0.67f, H * 0.44f)
        Gesture.DANCE -> { val p = sin(t * 2 * PI.toFloat() / 0.6f); floatArrayOf(W * 0.14f, H * (0.38f + 0.14f * p)) to floatArrayOf(W * 0.86f, H * (0.38f - 0.14f * p)) }
        Gesture.HIDE -> { val peek = if ((t % 1.6f) > 1.1f) H * 0.12f else 0f; floatArrayOf(W * 0.33f, H * 0.44f) to floatArrayOf(W * 0.67f, H * 0.44f + peek) }
        Gesture.NAMASTE -> { val bow = abs(sin(t * 2.2f)) * H * 0.02f; floatArrayOf(W * 0.478f, H * 0.83f + bow) to floatArrayOf(W * 0.522f, H * 0.83f + bow) }
        Gesture.SALUTE -> null to floatArrayOf(W * 0.8f, H * 0.17f)
        Gesture.HIGH_FIVE -> { val push = abs(sin(t * 3f)) * W * 0.012f; null to floatArrayOf(W * 0.85f - push, H * 0.3f) }
        Gesture.JAZZ_HANDS -> { val sh = sin(t * 30f) * W * 0.008f; floatArrayOf(W * 0.12f + sh, H * 0.3f) to floatArrayOf(W * 0.88f - sh, H * 0.3f) }
        Gesture.FIST_PUMP -> null to floatArrayOf(W * 0.85f, H * (0.5f - 0.18f * abs(sin(t * 7f))))
        Gesture.HEAD_SCRATCH -> null to floatArrayOf(W * 0.73f + sin(t * 16f) * W * 0.012f, H * 0.1f)
        Gesture.CHIN_THINK -> null to floatArrayOf(W * 0.6f, H * 0.86f + sin(t * 2f) * H * 0.008f)
        Gesture.STRETCH -> { val s = sin(t * 1.5f) * W * 0.02f; floatArrayOf(W * 0.24f + s, H * 0.06f) to floatArrayOf(W * 0.76f + s, H * 0.06f) }
        Gesture.PEEKABOO -> if ((t % 1.8f) < 1.1f) floatArrayOf(W * 0.33f, H * 0.44f) to floatArrayOf(W * 0.67f, H * 0.44f)
                            else floatArrayOf(W * 0.13f, H * 0.36f) to floatArrayOf(W * 0.87f, H * 0.36f)
        Gesture.SELF_HUG -> { val s = sin(t * 2.5f) * W * 0.01f; floatArrayOf(W * 0.36f + s, H * 0.82f) to floatArrayOf(W * 0.64f + s, H * 0.82f) }
        Gesture.ROCK, Gesture.PAPER, Gesture.SCISSORS ->              // "rock, paper..." shaking three times, then the hand
            null to floatArrayOf(W * 0.86f, H * (0.76f - (if (t < 1.2f) 0.08f * abs(sin(t * PI.toFloat() / 0.4f)) else 0f)))
        Gesture.NONE -> null to null
    }

    /* the hand's shape for the gesture now (left: her left hand, screen left) */
    private fun handShape(g: Gesture, t: Float, left: Boolean): Hand = when (g) {
        Gesture.THUMBS_UP -> if (left) Hand.MITTEN else Hand.THUMB
        Gesture.NAMASTE -> Hand.PALM
        Gesture.SALUTE -> Hand.FLAT
        Gesture.HIGH_FIVE, Gesture.JAZZ_HANDS, Gesture.STRETCH, Gesture.BYE -> Hand.OPEN
        Gesture.WAVE -> Hand.OPEN
        Gesture.PEEKABOO -> if ((t % 1.8f) < 1.1f) Hand.MITTEN else Hand.OPEN
        Gesture.FIST_PUMP, Gesture.CHIN_THINK -> Hand.FIST
        Gesture.ROCK -> Hand.FIST
        Gesture.PAPER -> if (t < 1.2f) Hand.FIST else Hand.OPEN
        Gesture.SCISSORS -> if (t < 1.2f) Hand.FIST else Hand.SCISSORS
        else -> Hand.MITTEN
    }

    private fun drawArms(c: Canvas, now: Long) {
        if (armL < 0.01f && armR < 0.01f) return
        val t = (now - gestureAt) / 1000f
        val (hl, hr) = hands(gesture, t)
        if (hl != null) lastHandL = hl
        if (hr != null) lastHandR = hr
        val col = eyeColor(look)
        val big = when (gesture) { Gesture.HIDE -> 2.3f; Gesture.PEEKABOO -> if ((t % 1.8f) < 1.1f) 2.3f else 1.1f; Gesture.FACEPALM -> 1.7f
            Gesture.HIGH_FIVE -> 1.5f; Gesture.ROCK, Gesture.PAPER, Gesture.SCISSORS -> 1.3f; else -> 1f }
        arm(c, W * 0.04f, H * 1.08f, W * 0.07f, H * 1.25f, lastHandL, armL, col, big, handShape(gesture, t, true), t)
        arm(c, W * 0.96f, H * 1.08f, W * 0.93f, H * 1.25f, lastHandR, armR, col, big, handShape(gesture, t, false), t)
        if (gesture == Gesture.HEART_HANDS && armL > 0.8f) {
            fill.color = Colors.PINK; heart(path, W * 0.5f, H * 0.1f, W * 0.04f); c.drawPath(path, fill)
        }
        if (gesture == Gesture.HIGH_FIVE && armR > 0.8f && (t % 1.05f) < 0.25f) {          // a little "clap!" burst
            stroke.color = Colors.YELLOW; stroke.strokeWidth = H * 0.012f
            for (k in 0..4) { val a = -PI.toFloat() / 2 + (k - 2) * 0.5f; val x = lastHandR[0] - W * 0.05f; val y = lastHandR[1]
                c.drawLine(x + cos(a) * W * 0.06f, y + sin(a) * W * 0.06f, x + cos(a) * W * 0.085f, y + sin(a) * W * 0.085f, stroke) }
        }
    }

    private fun arm(c: Canvas, sx: Float, sy: Float, restX: Float, restY: Float, hand: FloatArray, out: Float, col: Int, big: Float,
                    shape: Hand = Hand.MITTEN, t: Float = 0f) {
        if (out < 0.01f) return
        val e = out * out * (3 - 2 * out)
        val hx = restX + (hand[0] - restX) * e; val hy = restY + (hand[1] - restY) * e
        val r = H * 0.055f * big
        val side = if (sx < W / 2) 1f else -1f                     // towards the middle of the screen
        fill.color = col; fill.alpha = (255 * e).toInt()
        when (shape) {
            Hand.THUMB -> { thumbsUp(c, hx, hy, r / big * big, side, col, e); return }
            Hand.MITTEN -> {                                          // a floating mitten, its thumb to the middle
                rect.set(hx - r, hy - r * 1.1f, hx + r, hy + r * 1.1f)
                c.drawRoundRect(rect, r, r, fill)
                c.drawCircle(hx + side * r * 0.95f, hy + r * 0.15f, r * 0.42f, fill)
            }
            Hand.FIST -> {
                rect.set(hx - r * 1.05f, hy - r * 0.8f, hx + r * 1.05f, hy + r * 0.8f)
                c.drawRoundRect(rect, r * 0.6f, r * 0.6f, fill)
                curls(c, hx, hy, r, side, e)
            }
            Hand.OPEN -> {                                            // a palm, four fingers up and a thumb
                c.drawCircle(hx, hy + r * 0.2f, r * 0.85f, fill)
                val fw = r * 0.36f; val fl = r * 0.95f
                for (k in 0..3) {
                    val a = (-24f + k * 16f) * (PI.toFloat() / 180f)
                    val bx = hx + (k - 1.5f) * r * 0.42f; val by = hy - r * 0.3f
                    val len = fl * (if (k == 0 || k == 3) 0.82f else 1f)
                    c.save(); c.rotate(a * 180f / PI.toFloat(), bx, by)
                    rect.set(bx - fw / 2, by - len, bx + fw / 2, by + fw / 2); c.drawRoundRect(rect, fw / 2, fw / 2, fill)
                    c.restore()
                }
                c.save(); c.rotate(side * 55f, hx + side * r * 0.6f, hy + r * 0.3f)
                rect.set(hx + side * r * 0.6f - fw / 2, hy + r * 0.3f - fl * 0.75f, hx + side * r * 0.6f + fw / 2, hy + r * 0.3f + fw / 2)
                c.drawRoundRect(rect, fw / 2, fw / 2, fill)
                c.restore()
            }
            Hand.PALM -> {                                            // namaste: a tall flat palm, tilted to the other
                c.save(); c.rotate(-side * 8f, hx, hy)
                rect.set(hx - r * 0.42f, hy - r * 1.35f, hx + r * 0.42f, hy + r * 0.9f)
                c.drawRoundRect(rect, r * 0.42f, r * 0.42f, fill)
                c.restore()
            }
            Hand.FLAT -> {                                            // a salute: flat, sideways, at her brow
                c.save(); c.rotate(-18f * side, hx, hy)
                rect.set(hx - r * 1.4f, hy - r * 0.38f, hx + r * 1.4f, hy + r * 0.38f)
                c.drawRoundRect(rect, r * 0.38f, r * 0.38f, fill)
                c.restore()
            }
            Hand.SCISSORS -> {                                        // a fist with two fingers sideways, snipping
                rect.set(hx - r, hy - r * 0.75f, hx + r, hy + r * 0.75f)
                c.drawRoundRect(rect, r * 0.6f, r * 0.6f, fill)
                val open = 10f + 9f * abs(sin(t * 6f)); val fw = r * 0.38f; val fl = r * 1.6f
                for (s in intArrayOf(-1, 1)) {
                    val bx = hx + side * r * 0.6f; val by = hy - r * 0.2f + s * r * 0.15f
                    c.save(); c.rotate(s * open, bx, by)
                    if (side > 0) rect.set(bx, by - fw / 2, bx + fl, by + fw / 2) else rect.set(bx - fl, by - fw / 2, bx, by + fw / 2)
                    c.drawRoundRect(rect, fw / 2, fw / 2, fill)
                    c.restore()
                }
                curls(c, hx - side * r * 0.2f, hy + r * 0.15f, r * 0.8f, side, e)
            }
        }
        fill.alpha = 255
    }

    /* curled fingers drawn on a fist */
    private fun curls(c: Canvas, hx: Float, hy: Float, r: Float, side: Float, e: Float) {
        stroke.color = 0xFF000000.toInt(); stroke.strokeWidth = r * 0.13f; stroke.alpha = (255 * e).toInt()
        for (k in 0..2) { val y = hy - r * 0.3f + k * r * 0.38f; c.drawLine(hx - side * r * 0.85f, y, hx + side * r * 0.2f, y, stroke) }
        stroke.alpha = 255
    }
    /* a thumbs up that cannot be mistaken for a rude finger: a wide fist with three curled fingers drawn on it, and
     * a short, fat thumb on its inner edge (side: 1 thumb to the right, -1 to the left) */
    private fun thumbsUp(c: Canvas, hx: Float, hy: Float, r: Float, side: Float, col: Int, e: Float) {
        fill.color = col; fill.alpha = (255 * e).toInt()
        rect.set(hx - r * 1.1f, hy - r * 0.8f, hx + r * 1.1f, hy + r * 0.8f)
        c.drawRoundRect(rect, r * 0.6f, r * 0.6f, fill)
        val tw = r * 0.75f; val tx = hx + side * (r * 1.1f - tw * 0.55f)
        rect.set(tx - tw / 2, hy - r * 1.75f, tx + tw / 2, hy - r * 0.3f)
        c.save(); c.rotate(side * 12f, tx, hy - r * 0.5f)
        c.drawRoundRect(rect, tw / 2, tw / 2, fill)
        c.restore()
        stroke.color = 0xFF000000.toInt(); stroke.strokeWidth = r * 0.13f; stroke.alpha = (255 * e).toInt()
        for (k in 0..2) {
            val y = hy - r * 0.3f + k * r * 0.42f
            c.drawLine(hx - side * r * 0.95f, y, hx + side * r * 0.25f, y, stroke)
        }
        stroke.alpha = 255; fill.alpha = 255
    }

    // ---------------------------------------------------------------- the voice side (MainActivity forwards Bus here)

    fun onVoice(s: VoiceState) {
        val was = voice
        voice = s
        val now = SystemClock.uptimeMillis()
        lastTouch = now
        when (s) {
            VoiceState.LISTENING -> { heardText = ""; sayText = ""; showText = ""; textUntil = 0; show("listening", 15000) }
            VoiceState.THINKING -> show("thinking", 20000)
            VoiceState.IDLE -> if (was == VoiceState.LISTENING || was == VoiceState.THINKING || exprName == "listening" || exprName == "thinking") setBase(now)
            else -> {}
        }
    }

    fun onLevel(l: Float) { level = l }

    /* a conversation's words as they come in */
    fun onWords(heard: String?, say: String?) {
        val now = SystemClock.uptimeMillis()
        if (heard != null) { heardText = heard; sayText = ""; showText = "" }
        if (say != null) sayText = say
        textUntil = now + (8000L + sayText.length * 60L).coerceAtMost(30000L)
        lastTouch = now
    }

    fun onFace(emotion: String, gesture: String) {
        val g = Gesture.values().firstOrNull { it.name.equals(gesture, ignoreCase = true) }
        if (g == Gesture.ROCK || g == Gesture.PAPER || g == Gesture.SCISSORS) { show(emotion, 6000); gesture(g, 6000); return }
        val e = emotion.lowercase().trim().let { Expressions.ALIASES[it] ?: it }
        show(e, 15000, if (g == Gesture.NONE) null else g)
    }

    fun onReply(r: Reply) {
        val now = SystemClock.uptimeMillis()
        heardText = r.heard; sayText = r.say; showText = r.show
        val len = r.say.length + r.show.length
        textUntil = now + (6000L + len * 70L).coerceAtMost(30000L)
        val g = Gesture.values().firstOrNull { it.name.equals(r.gesture, ignoreCase = true) }
        show(r.emotion, (4000L + r.say.length * 80L).coerceAtMost(15000L), if (g == Gesture.NONE) null else g)
    }

    fun onTalking(on: Boolean) { talking = on; if (on) lastTouch = SystemClock.uptimeMillis() }

    fun onTimers(items: List<Clockwork.Item>) { timers = items }

    fun onRing(lbl: String?) {
        ringLabel = lbl
        if (lbl != null) { clockOn = false; lastTouch = SystemClock.uptimeMillis(); show("excited", 60000, Gesture.CHEER) }
        else setBase(SystemClock.uptimeMillis())
    }

    fun onProblem(text: String, emotion: String) {
        val now = SystemClock.uptimeMillis()
        if (text.isNotEmpty()) { heardText = ""; sayText = text; showText = ""; textUntil = now + 6000 }
        show(emotion, 2500)
    }

    fun onTrain(t: TrainView) {
        val now = SystemClock.uptimeMillis()
        lastTouch = now
        if (t.phase == "off") { train = null; setBase(now, force = true); return }
        train = t
        when (t.phase) {
            "intro" -> show("hello", 4000)
            "say" -> show("listening", 60000)
            "got" -> { show("joy", 700); }
            "again" -> show("confused", 1500)
            "talk" -> show("curious", 20000)
            "thinking" -> show("thinking", 30000)
            "done" -> show("excited", 5000, Gesture.CHEER)
        }
    }

    /* training: dots for the takes so far, what to do now, and a way out */
    private fun drawTrain(c: Canvas, t: TrainView, now: Long) {
        val col = eyeColor(look)
        val r = W * 0.008f; val gap = W * 0.03f
        for (i in 0 until t.total) {
            val x = W / 2 + (i - (t.total - 1) / 2f) * gap
            fill.color = if (i < t.done) col else 0xFF30353D.toInt()
            c.drawCircle(x, H * 0.06f, r * (if (i == t.done && t.phase == "say" && (now / 400) % 2 == 0L) 1.5f else 1f), fill)
        }
        if (t.text.isNotEmpty()) {
            val l = layout(t.text, H * 0.062f, (W * 0.88f).toInt(), 0xFFF2F4F7.toInt(), 255, 2, true)
            c.save(); c.translate(W * 0.06f, H * 0.72f); l.draw(c); c.restore()
        }
        label.textSize = H * 0.042f
        val w = label.measureText("Stop")
        stopRect.set(W - w - W * 0.06f, H * 0.04f, W - W * 0.02f, H * 0.12f)
        c.drawText("Stop", W - w - W * 0.04f, H * 0.1f, label)
    }

    /* every app on the Echo: the launcher that came with LineageOS, as a screen of its own (AT stays the home screen;
     * Home, or "hey AT, go home", comes back) */
    private fun openApps() {
        val i = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
            .setPackage("com.android.launcher3").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(i) } catch (e: Exception) { android.util.Log.w("AT", "launcher", e) }
    }

    /* three taps in the top right corner */
    private fun drawMenu(c: Canvas) {
        fill.color = 0xD8080D14.toInt(); c.drawRect(0f, 0f, W, H, fill)
        val bw = W * 0.42f; val bh = H * 0.102f
        for (i in menuItems.indices) {
            val y = H * (0.045f + 0.132f * i)
            menuRects[i].set(W / 2 - bw / 2, y, W / 2 + bw / 2, y + bh)
            fill.color = if (i < 4) 0xFF15384A.toInt() else 0xFF22262D.toInt()
            c.drawRoundRect(menuRects[i], bh / 2, bh / 2, fill)
            text.color = if (i < 4) Colors.CYAN else 0xFFF2F4F7.toInt(); text.textSize = H * 0.045f; text.alpha = 255
            c.drawText(menuItems[i], W / 2, y + bh * 0.66f, text)
        }
    }

    /* what to fix, bottom left, while she cannot listen */
    private fun statusLine(): String? = when (voice) {
        VoiceState.NO_PERMISSION -> "Microphone not allowed"
        VoiceState.NO_MODEL -> "Wake word model missing"
        VoiceState.NO_KEY -> "Gemini key not set"
        else -> null
    }

    private fun layout(s: String, size: Float, width: Int, color: Int, alpha: Int, maxLines: Int, center: Boolean, medium: Boolean = false, spacingMult: Float = 1.15f): android.text.StaticLayout {
        tp.textSize = size; tp.color = color; tp.alpha = alpha; tp.typeface = if (medium) typefaceMedium else typefaceBody
        return android.text.StaticLayout.Builder.obtain(s, 0, s.length, tp, width.coerceAtLeast(16))
            .setAlignment(if (center) android.text.Layout.Alignment.ALIGN_CENTER else android.text.Layout.Alignment.ALIGN_NORMAL)
            .setMaxLines(maxLines).setEllipsize(android.text.TextUtils.TruncateAt.END).setLineSpacing(0f, spacingMult).build()
    }

    /* Structured dark frosted panel on the right for long replies, or clean centered subtitle when short. */
    private fun drawWords(c: Canvas, a: Float) {
        val al = (255 * a).toInt()
        wordsCloseRect.setEmpty()
        val isPanel = showText.isNotEmpty() || sayText.length > 140
        if (isPanel) {
            rect.set(W * 0.415f, H * 0.045f, W * 0.975f, H * 0.86f)
            fill.color = 0xEC0C141F.toInt(); fill.alpha = (0xEC * a).toInt()
            c.drawRoundRect(rect, H * 0.04f, H * 0.04f, fill); fill.alpha = 255
            stroke.color = 0xFF56D4EC.toInt(); stroke.alpha = (95 * a).toInt(); stroke.strokeWidth = H * 0.0035f
            c.drawRoundRect(rect, H * 0.04f, H * 0.04f, stroke); stroke.alpha = 255

            val x = W * 0.445f; val w = (W * 0.50f).toInt()
            var y = H * 0.07f

            // Top header bar: AT badge + close button
            val cs = H * 0.058f
            wordsCloseRect.set(W * 0.958f - cs, H * 0.062f, W * 0.958f, H * 0.062f + cs)
            fill.color = 0x38FFFFFF; fill.alpha = (65 * a).toInt(); c.drawOval(wordsCloseRect, fill); fill.alpha = al
            text.textAlign = Paint.Align.CENTER; text.color = 0xFFEAF2F8.toInt(); text.textSize = H * 0.038f
            c.drawText("\u00D7", wordsCloseRect.centerX(), wordsCloseRect.centerY() + text.textSize * 0.34f, text); text.alpha = 255

            val tag = layout("AT", H * 0.034f, (W * 0.14f).toInt(), 0xFF66E8FF.toInt(), al, 1, false, medium = true)
            c.save(); c.translate(x, y); tag.draw(c); c.restore()
            y += tag.height + H * 0.012f

            if (heardText.isNotEmpty()) {
                val hl = layout("\u201C$heardText\u201D", H * 0.034f, (w - cs.toInt() - 12).coerceAtLeast(100), 0xFF94AABF.toInt(), al, 2, false)
                c.save(); c.translate(x, y); hl.draw(c); c.restore()
                y += hl.height + H * 0.018f
            }
            // Subtle divider line
            stroke.color = 0xFF233446.toInt(); stroke.alpha = (190 * a).toInt(); stroke.strokeWidth = H * 0.0025f
            c.drawLine(x, y, W * 0.955f, y, stroke); stroke.alpha = 255
            y += H * 0.022f

            if (sayText.isNotEmpty()) {
                val sz = when { sayText.length > 300 -> H * 0.036f; sayText.length > 180 -> H * 0.041f; else -> H * 0.046f }
                val limitY = if (showText.isNotEmpty()) H * 0.60f else H * 0.83f
                val maxL = ((limitY - y) / (sz * 1.24f)).toInt().coerceIn(2, 9)
                val sl = layout(sayText, sz, w, 0xFFF2F6FA.toInt(), al, maxL, false, spacingMult = 1.24f)
                c.save(); c.translate(x, y); sl.draw(c); c.restore()
                y += sl.height + H * 0.022f
            }
            if (showText.isNotEmpty() && y < H * 0.81f) {
                val lines = ((H * 0.835f - y) / (H * 0.040f * 1.22f)).toInt().coerceAtLeast(1)
                val xl = layout(showText, H * 0.040f, w, 0xFF6CE8FF.toInt(), al, lines, false, spacingMult = 1.22f)
                c.save(); c.translate(x, y); xl.draw(c); c.restore()
            }
        } else {
            val w = (W * 0.9f).toInt(); val x = W * 0.05f
            var y = H * 0.68f
            if (heardText.isNotEmpty()) {
                val l = layout(heardText, H * 0.040f, w, 0xFF94A8BF.toInt(), al, 1, true)
                c.save(); c.translate(x, y); l.draw(c); c.restore(); y += l.height + H * 0.015f
            }
            if (sayText.isNotEmpty()) {
                val l = layout(sayText, H * 0.062f, w, 0xFFF4F7FB.toInt(), al, 2, true, medium = true)
                c.save(); c.translate(x, y); l.draw(c); c.restore()
            }
        }
    }

    /* while she listens: five little bars under her face that move with your voice */
    private fun drawEars(c: Canvas, now: Long) {
        fill.color = eyeColor(look)
        val bw = W * 0.012f; val gap = W * 0.022f; val base = H * 0.93f
        for (i in 0..4) {
            val wob = 0.4f + 0.6f * abs(sin(now / 140f + i * 1.3f))
            val h = H * (0.02f + 0.09f * level * wob)
            val x = W / 2 + (i - 2) * gap
            rect.set(x - bw / 2, base - h, x + bw / 2, base)
            c.drawRoundRect(rect, bw / 2, bw / 2, fill)
        }
    }

    /* the running timers, alarms, and reminders as sleek top-left frosted pill chips (tappable to open Clock Hub) */
    private fun drawTimers(c: Canvas) {
        timerBadgeRects.clear()
        if (timers.isEmpty() || ringLabel != null || card != null || menuOpen || callPickerOpen || incomingCaller != null) return
        val now = System.currentTimeMillis()
        val h24 = DateFormat.is24HourFormat(context)
        val x = W * 0.02f
        val bh = H * 0.068f
        var y = if (!npRect.isEmpty) npRect.bottom + H * 0.028f else H * 0.035f
        for (it in timers.take(3)) {
            val accent = when {
                it.timer && it.paused -> 0xFFFFB020.toInt()
                it.timer -> Colors.CYAN
                it.alarm -> 0xFFFFC857.toInt()
                else -> 0xFFC084FC.toInt()
            }
            val txt = when {
                it.timer -> {
                    val left = ((if (it.paused) it.pausedLeft else it.at - now) / 1000).coerceAtLeast(0)
                    val tm = if (left >= 3600) "%d:%02d:%02d".format(left / 3600, left / 60 % 60, left % 60) else "%d:%02d".format(left / 60, left % 60)
                    if (it.paused) "$tm (paused)" else tm
                }
                it.alarm -> "\u23F0 " + DateFormat.format(if (h24) "HH:mm" else "h:mm a", it.at).toString()
                else -> {
                    val shortLbl = if (it.label.length > 10) it.label.take(9) + "\u2026" else it.label
                    "\uD83D\uDD14 " + DateFormat.format(if (h24) "HH:mm" else "h:mm a", it.at).toString() + " \u00B7 $shortLbl"
                }
            }
            label.typeface = typefaceMedium
            label.textSize = H * 0.036f
            val tw = label.measureText(txt)
            val padL = H * 0.058f; val padR = H * 0.028f
            val pw = (padL + tw + padR).coerceAtMost(W * 0.28f)
            val r = RectF(x, y, x + pw, y + bh)
            val targetTab = if (it.timer) 1 else if (it.alarm) 0 else 3
            timerBadgeRects += r to targetTab

            fill.color = 0xD4101622.toInt(); c.drawRoundRect(r, bh / 2f, bh / 2f, fill)
            stroke.color = accent; stroke.alpha = 150; stroke.strokeWidth = H * 0.003f; c.drawRoundRect(r, bh / 2f, bh / 2f, stroke); stroke.alpha = 255
            fill.color = accent; c.drawCircle(x + bh * 0.42f, r.centerY(), bh * 0.14f, fill)
            label.color = 0xFFF2F4F7.toInt()
            c.drawText(txt, x + padL, r.centerY() + label.textSize * 0.35f, label)
            y += bh + H * 0.018f
        }
        label.typeface = Typeface.DEFAULT
        label.color = 0xFF8A9199.toInt()
    }

    /* ringing: its name, the time, and two big buttons: Snooze and Stop (a touch anywhere else stops it too) */
    private fun drawRing(c: Canvas, lbl: String, now: Long) {
        text.color = 0xFFF2F4F7.toInt(); text.alpha = if ((now / 500) % 2 == 0L) 255 else 170
        text.textSize = H * 0.07f
        c.drawText("\u23F0 " + lbl, W / 2, H * 0.1f, text)
        text.alpha = 255
        val bw = W * 0.3f; val bh = H * 0.15f; val y = H * 0.8f
        snoozeRect.set(W * 0.17f, y, W * 0.17f + bw, y + bh); ringStopRect.set(W * 0.53f, y, W * 0.53f + bw, y + bh)
        fill.color = 0xFF22262D.toInt(); c.drawRoundRect(snoozeRect, bh / 2, bh / 2, fill)
        fill.color = Colors.CYAN; c.drawRoundRect(ringStopRect, bh / 2, bh / 2, fill)
        text.textSize = H * 0.06f
        text.color = 0xFFF2F4F7.toInt(); c.drawText("Snooze", snoozeRect.centerX(), snoozeRect.centerY() + text.textSize * 0.35f, text)
        text.color = 0xFF000000.toInt(); c.drawText("Stop", ringStopRect.centerX(), ringStopRect.centerY() + text.textSize * 0.35f, text)
        text.color = 0xFFF2F4F7.toInt()
    }

    /* the card beside her face: interactive frosted Smart Cards, pictures, lists, weather */
    private fun drawCard(c: Canvas, k: Card, a: Float) {
        val al = (255 * a).toInt()
        cardHitRects.clear()
        cardCloseRect.setEmpty()
        if (!Bus.camera) {
            rect.set(W * 0.415f, H * 0.045f, W * 0.975f, H * 0.83f)
            fill.color = 0xDC111924.toInt(); fill.alpha = (0xDC * a).toInt()
            c.drawRoundRect(rect, H * 0.04f, H * 0.04f, fill); fill.alpha = 255
            stroke.color = 0xFF66D8EE.toInt(); stroke.alpha = (95 * a).toInt(); stroke.strokeWidth = H * 0.0035f
            c.drawRoundRect(rect, H * 0.04f, H * 0.04f, stroke); stroke.alpha = 255
        }
        val x = W * 0.44f; val w = W * 0.51f; var y = H * 0.075f
        val sk = k.smart
        if (sk != null && !Bus.camera) {
            // Frosted top-right dismiss button
            val cs = H * 0.064f
            cardCloseRect.set(W * 0.958f - cs, H * 0.065f, W * 0.958f, H * 0.065f + cs)
            fill.color = 0x44FFFFFF; fill.alpha = (75 * a).toInt()
            c.drawOval(cardCloseRect, fill); fill.alpha = al
            text.textAlign = Paint.Align.CENTER; text.color = 0xFFE8EEF5.toInt(); text.textSize = H * 0.042f
            c.drawText("\u00D7", cardCloseRect.centerX(), cardCloseRect.centerY() + text.textSize * 0.34f, text)
            text.alpha = 255
            if (k.title.isNotEmpty()) {
                val l = layout(k.title, H * 0.048f, (w - cs * 1.3f).toInt(), 0xFF66E8FF.toInt(), al, 1, false, medium = true)
                c.save(); c.translate(x, y); l.draw(c); c.restore(); y += l.height + H * 0.02f
            }
            drawSmartCard(c, sk, x, y, w, al, a)
            return
        }
        val img = k.image
        if (img != null) {
            val maxH = H * (if (k.body.isEmpty()) 0.64f else 0.50f)
            val s = minOf(w / img.width, maxH / img.height)
            val iw = img.width * s; val ih = img.height * s
            val ix = x + (w - iw) / 2
            rect.set(ix, y, ix + iw, y + ih)
            if (cardShaderFor !== img) { cardShaderFor = img; cardShader = android.graphics.BitmapShader(img, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP) }
            cardMatrix.setScale(s, s); cardMatrix.postTranslate(ix, y); cardShader!!.setLocalMatrix(cardMatrix)
            imgPaint.shader = cardShader; imgPaint.alpha = al
            c.drawRoundRect(rect, H * 0.028f, H * 0.028f, imgPaint)
            y += ih + H * 0.025f
        } else if (Bus.camera) {
            y += H * 0.78f + H * 0.03f
        }
        if (k.title.isNotEmpty()) {
            val l = layout(k.title, H * 0.052f, w.toInt(), Colors.CYAN, al, 1, img != null || Bus.camera, medium = true)
            c.save(); c.translate(x, y); l.draw(c); c.restore(); y += l.height + H * 0.015f
        }
        if (k.body.isNotEmpty()) {
            val size = if (img != null) H * 0.038f else H * 0.046f
            val limitY = if (Bus.camera) H * 0.96f else H * 0.80f
            val lines = ((limitY - y) / (size * 1.18f)).toInt().coerceAtLeast(1)
            val l = layout(k.body, size, w.toInt(), 0xFFEDF2F7.toInt(), al, lines, img != null)
            c.save(); c.translate(x, y); l.draw(c); c.restore()
        }
    }

    private fun drawSmartCard(c: Canvas, sk: SmartKind, x: Float, y0: Float, w: Float, al: Int, a: Float) {
        val bot = H * 0.80f
        when (sk) {
            is SmartKind.Checklist -> {
                if (sk.items.isEmpty()) {
                    val l = layout("All clear \u2713", H * 0.046f, w.toInt(), 0xFFA2B3C2.toInt(), al, 1, false)
                    c.save(); c.translate(x, y0 + H * 0.04f); l.draw(c); c.restore()
                    return
                }
                val rh = H * 0.105f; val gap = H * 0.018f
                var y = y0
                for (item in sk.items.take(5)) {
                    if (y + rh > bot) break
                    val r = RectF(x, y, x + w, y + rh)
                    fill.color = 0x55243242.toInt(); fill.alpha = (165 * a).toInt()
                    c.drawRoundRect(r, H * 0.022f, H * 0.022f, fill); fill.alpha = 255
                    stroke.color = 0xFF56D4EC.toInt(); stroke.alpha = (160 * a).toInt(); stroke.strokeWidth = H * 0.003f
                    val cb = H * 0.036f
                    c.drawCircle(x + H * 0.038f, r.centerY(), cb / 2f, stroke); stroke.alpha = 255
                    val l = layout(item, H * 0.040f, (w - H * 0.09f).toInt(), 0xFFF2F6FA.toInt(), al, 1, false)
                    c.save(); c.translate(x + H * 0.075f, r.centerY() - l.height / 2f); l.draw(c); c.restore()
                    cardHitRects += r to {
                        Notes.remove(context, sk.listName, item)
                        val updated = Notes.items(context, sk.listName)
                        card = Card(Notes.title(sk.listName), smart = SmartKind.Checklist(sk.listName, updated))
                        cardUntil = SystemClock.uptimeMillis() + 30_000L
                    }
                    y += rh + gap
                }
            }
            is SmartKind.HomeControls -> {
                val cols = 2
                val gap = W * 0.016f
                val tw = (w - gap) / cols
                val th = H * 0.17f
                sk.devices.take(6).forEachIndexed { idx, dev ->
                    val col = idx % cols; val row = idx / cols
                    val rx = x + col * (tw + gap); val ry = y0 + row * (th + gap * 1.4f)
                    if (ry + th > bot) return@forEachIndexed
                    val r = RectF(rx, ry, rx + tw, ry + th)
                    val isOn = dev.state.equals("on", true) || dev.state.equals("cool", true) || dev.state.equals("heat", true)
                    fill.color = if (isOn) 0x881A4B5C.toInt() else 0x66222D38.toInt()
                    fill.alpha = ((if (isOn) 210 else 170) * a).toInt()
                    c.drawRoundRect(r, H * 0.025f, H * 0.025f, fill); fill.alpha = 255
                    stroke.color = if (isOn) 0xFF5CEBFF.toInt() else 0xFF4A5D6E.toInt()
                    stroke.alpha = (160 * a).toInt(); stroke.strokeWidth = H * 0.003f
                    c.drawRoundRect(r, H * 0.025f, H * 0.025f, stroke); stroke.alpha = 255
                    val nameL = layout(dev.name, H * 0.036f, (tw - H * 0.03f).toInt(), 0xFFF2F6FA.toInt(), al, 1, false, medium = true)
                    c.save(); c.translate(rx + H * 0.018f, ry + H * 0.02f); nameL.draw(c); c.restore()
                    val stTxt = dev.state.uppercase()
                    val stL = layout(stTxt, H * 0.032f, (tw - H * 0.03f).toInt(), if (isOn) 0xFF6CF4FF.toInt() else 0xFF94A6B8.toInt(), al, 1, false)
                    c.save(); c.translate(rx + H * 0.018f, ry + th - stL.height - H * 0.018f); stL.draw(c); c.restore()
                    cardHitRects += r to {
                        val flipped = if (isOn) "off" else "on"
                        val newList = sk.devices.mapIndexed { kIdx, d0 -> if (kIdx == idx) d0.copy(state = flipped) else d0 }
                        card = Card("Smart Home", smart = SmartKind.HomeControls(newList))
                        cardUntil = SystemClock.uptimeMillis() + 30_000L
                        Thread { SmartHome.control(context, dev.entityId, "toggle") }.start()
                    }
                }
            }
            is SmartKind.Weather -> {
                modernClockPaint.textAlign = Paint.Align.LEFT
                modernClockPaint.textSize = H * 0.14f
                modernClockPaint.color = 0xFFF4F7FA.toInt(); modernClockPaint.alpha = al
                c.drawText("${sk.nowTemp}\u00B0C", x, y0 + H * 0.12f, modernClockPaint)
                modernClockPaint.alpha = 255
                val sub = layout("${sk.nowSky.replaceFirstChar { it.uppercase() }} \u00B7 ${sk.place}", H * 0.044f, (w * 0.62f).toInt(), 0xFFA4B8C8.toInt(), al, 2, false)
                c.save(); c.translate(x + w * 0.36f, y0 + H * 0.025f); sub.draw(c); c.restore()

                val py = y0 + H * 0.21f
                val pills = listOf("Low ${sk.lowC}\u00B0 / High ${sk.highC}\u00B0", "Rain ${sk.rainPct}%", "Wind ${sk.windKmh} km/h")
                val pw = (w - W * 0.02f) / 3f; val ph = H * 0.105f
                pills.forEachIndexed { idx, txt ->
                    val px = x + idx * (pw + W * 0.01f)
                    rect.set(px, py, px + pw, py + ph)
                    fill.color = 0x5522303F.toInt(); fill.alpha = (180 * a).toInt()
                    c.drawRoundRect(rect, H * 0.02f, H * 0.02f, fill); fill.alpha = 255
                    val pl = layout(txt, H * 0.032f, (pw - H * 0.015f).toInt(), 0xFFEAF2F8.toInt(), al, 1, true)
                    c.save(); c.translate(px + H * 0.008f, rect.centerY() - pl.height / 2f); pl.draw(c); c.restore()
                }
                if (sk.summaryLine.isNotEmpty()) {
                    val sumL = layout(sk.summaryLine, H * 0.038f, w.toInt(), 0xFFC5D2DE.toInt(), al, 3, false)
                    c.save(); c.translate(x, py + ph + H * 0.03f); sumL.draw(c); c.restore()
                }
            }
            is SmartKind.Quiz -> {
                val qL = layout(sk.question, H * 0.044f, w.toInt(), 0xFFF4F7FA.toInt(), al, 3, false, medium = true)
                c.save(); c.translate(x, y0); qL.draw(c); c.restore()
                var y = y0 + qL.height + H * 0.03f
                val bh = H * 0.10f; val gap = H * 0.016f
                val tags = listOf("A", "B", "C", "D")
                sk.options.take(4).forEachIndexed { idx, opt ->
                    if (y + bh > bot) return@forEachIndexed
                    val r = RectF(x, y, x + w, y + bh)
                    val bgCol = when {
                        sk.pickedIdx < 0 -> 0x66223040.toInt()
                        idx == sk.answerIdx -> 0xAA1F6B4B.toInt()
                        idx == sk.pickedIdx -> 0xAA782834.toInt()
                        else -> 0x441B2530.toInt()
                    }
                    fill.color = bgCol; fill.alpha = (210 * a).toInt()
                    c.drawRoundRect(r, H * 0.022f, H * 0.022f, fill); fill.alpha = 255
                    val ol = layout("${tags[idx]}. $opt", H * 0.038f, (w - H * 0.03f).toInt(), 0xFFF2F6FA.toInt(), al, 1, false)
                    c.save(); c.translate(x + H * 0.02f, r.centerY() - ol.height / 2f); ol.draw(c); c.restore()
                    if (sk.pickedIdx < 0) {
                        cardHitRects += r to {
                            card = Card("Quiz", smart = sk.copy(pickedIdx = idx))
                            cardUntil = SystemClock.uptimeMillis() + 25_000L
                        }
                    }
                    y += bh + gap
                }
            }
            is SmartKind.GameMenu -> {
                val choices = listOf(
                    Triple("tic_tac_toe", "Tic-Tac-Toe", "Classic 3\u00D73 vs AT"),
                    Triple("connect_4", "Connect-4 Mini", "Drop 4 in a row"),
                    Triple("memory_match", "Memory Match", "Find 6 symbol pairs"),
                    Triple("simon_pulse", "Simon Pulse", "Repeat the glow pattern")
                )
                val cols = 2; val gap = W * 0.018f
                val tw = (w - gap) / cols; val th = H * 0.27f
                choices.forEachIndexed { idx, (key, titleTxt, subTxt) ->
                    val col = idx % cols; val row = idx / cols
                    val rx = x + col * (tw + gap); val ry = y0 + row * (th + gap)
                    val r = RectF(rx, ry, rx + tw, ry + th)
                    fill.color = 0x701B2938.toInt(); fill.alpha = (195 * a).toInt()
                    c.drawRoundRect(r, H * 0.028f, H * 0.028f, fill); fill.alpha = 255
                    stroke.color = 0xFF56D4EC.toInt(); stroke.alpha = (140 * a).toInt(); stroke.strokeWidth = H * 0.003f
                    c.drawRoundRect(r, H * 0.028f, H * 0.028f, stroke); stroke.alpha = 255
                    val tl = layout(titleTxt, H * 0.044f, (tw - H * 0.03f).toInt(), 0xFFF2F6FA.toInt(), al, 1, false, medium = true)
                    val sl = layout(subTxt, H * 0.032f, (tw - H * 0.03f).toInt(), 0xFF98AEC2.toInt(), al, 2, false)
                    c.save(); c.translate(rx + H * 0.02f, ry + H * 0.028f); tl.draw(c); c.restore()
                    c.save(); c.translate(rx + H * 0.02f, ry + H * 0.095f); sl.draw(c); c.restore()
                    cardHitRects += r to { openGame(key) }
                }
            }
            is SmartKind.Game -> drawGameCard(c, sk.state, x, y0, w, bot, al, a)
        }
    }

    private fun setGame(title: String, g: GameState) {
        gameGen++
        card = Card(title, smart = SmartKind.Game(g), holdMs = 120_000L)
        cardUntil = SystemClock.uptimeMillis() + 120_000L
        lastTouch = SystemClock.uptimeMillis()
    }

    fun openGame(name: String) {
        val k = name.lowercase().trim().replace(' ', '_').replace('-', '_')
        when {
            "menu" in k -> {
                gameGen++
                card = Card("Games", smart = SmartKind.GameMenu, holdMs = 60_000L)
                cardUntil = SystemClock.uptimeMillis() + 60_000L
            }
            "connect" in k || "four" in k || "4" in k -> { setGame("Connect-4 Mini", GameState.Connect4()); show("happy", 1500) }
            "memory" in k || "match" in k || "pair" in k -> { setGame("Memory Match", GameState.MemoryMatch()); show("curious", 1500) }
            "simon" in k || "pulse" in k -> {
                val sg = GameState.SimonPulse(sequence = listOf((0..3).random()), showStep = 0)
                setGame("Simon Pulse", sg)
                val tok = gameGen
                postDelayed({ if (tok == gameGen) stepSimonPlayback(tok) }, 450L)
            }
            else -> { setGame("Tic-Tac-Toe", GameState.TicTacToe()); show("happy", 1500) }
        }
    }

    fun makeGameMove(move: String) {
        val cur = (card?.smart as? SmartKind.Game)?.state ?: return
        when (cur) {
            is GameState.TicTacToe -> {
                val idx = GameState.TicTacToe.parseVoiceCell(move) ?: return
                val next = cur.humanMove(idx) ?: return
                applyTicTacToeHuman(next)
            }
            is GameState.Connect4 -> {
                val col = Regex("[1-6]").find(move)?.value?.toIntOrNull()?.minus(1) ?: return
                val next = cur.humanDrop(col) ?: return
                applyConnect4Human(next)
            }
            else -> {}
        }
    }

    private fun applyTicTacToeHuman(next: GameState.TicTacToe) {
        setGame("Tic-Tac-Toe", next)
        val tok = gameGen
        when {
            next.winner == 1 -> show("excited", 2200, Gesture.CHEER)
            next.winner == 3 -> show("curious", 1800)
            next.waitingAt -> {
                show("thinking", 1200)
                postDelayed({
                    if (tok != gameGen) return@postDelayed
                    val cur = (card?.smart as? SmartKind.Game)?.state as? GameState.TicTacToe ?: return@postDelayed
                    val ai = cur.aiMove()
                    setGame("Tic-Tac-Toe", ai)
                    Sfx.play("pop")
                    when (ai.winner) {
                        2 -> show("smug", 2200, Gesture.THUMBS_UP)
                        3 -> show("relieved", 1800)
                        else -> show("happy", 1200)
                    }
                }, 420L)
            }
        }
    }

    private fun applyConnect4Human(next: GameState.Connect4) {
        setGame("Connect-4 Mini", next)
        val tok = gameGen
        when {
            next.winner == 1 -> show("excited", 2200, Gesture.CHEER)
            next.winner == 3 -> show("curious", 1800)
            next.waitingAt -> {
                show("thinking", 1200)
                postDelayed({
                    if (tok != gameGen) return@postDelayed
                    val cur = (card?.smart as? SmartKind.Game)?.state as? GameState.Connect4 ?: return@postDelayed
                    val ai = cur.aiDrop()
                    setGame("Connect-4 Mini", ai)
                    Sfx.play("pop")
                    when (ai.winner) {
                        2 -> show("smug", 2200, Gesture.THUMBS_UP)
                        3 -> show("relieved", 1800)
                        else -> show("happy", 1200)
                    }
                }, 380L)
            }
        }
    }

    private fun stepSimonPlayback(tok: Int) {
        if (tok != gameGen) return
        val g = (card?.smart as? SmartKind.Game)?.state as? GameState.SimonPulse ?: return
        if (g.gameOver || g.showStep < 0) return
        if (g.showStep >= g.sequence.size) {
            setGame("Simon Pulse", g.copy(showStep = -1, activePad = -1))
            return
        }
        val pad = g.sequence[g.showStep]
        setGame("Simon Pulse", g.copy(activePad = pad))
        val tokOn = gameGen
        Sfx.play("pop")
        postDelayed({
            if (tokOn != gameGen) return@postDelayed
            val nowG = (card?.smart as? SmartKind.Game)?.state as? GameState.SimonPulse ?: return@postDelayed
            if (nowG.showStep < 0) return@postDelayed
            setGame("Simon Pulse", nowG.copy(activePad = -1, showStep = nowG.showStep + 1))
            val tokNext = gameGen
            postDelayed({ stepSimonPlayback(tokNext) }, 180L)
        }, 300L)
    }

    private fun drawGameCard(c: Canvas, g: GameState, x: Float, y0: Float, w: Float, bot: Float, al: Int, a: Float) {
        when (g) {
            is GameState.TicTacToe -> {
                val gs = minOf(H * 0.50f, bot - y0 - H * 0.02f)
                val gx = x; val gy = y0 + H * 0.01f
                val cs = gs / 3f
                // Grid board background & lines
                rect.set(gx, gy, gx + gs, gy + gs)
                fill.color = 0x551B2735.toInt(); fill.alpha = (180 * a).toInt()
                c.drawRoundRect(rect, H * 0.026f, H * 0.026f, fill); fill.alpha = 255
                stroke.color = 0xFF3E556B.toInt(); stroke.alpha = (200 * a).toInt(); stroke.strokeWidth = H * 0.004f
                for (k in 1..2) {
                    c.drawLine(gx + k * cs, gy + cs * 0.08f, gx + k * cs, gy + gs - cs * 0.08f, stroke)
                    c.drawLine(gx + cs * 0.08f, gy + k * cs, gx + gs - cs * 0.08f, gy + k * cs, stroke)
                }
                stroke.alpha = 255
                for (idx in 0..8) {
                    val row = idx / 3; val col = idx % 3
                    val cx = gx + (col + 0.5f) * cs; val cy = gy + (row + 0.5f) * cs
                    val cellRect = RectF(gx + col * cs, gy + row * cs, gx + (col + 1) * cs, gy + (row + 1) * cs)
                    val v = g.board[idx]
                    val inWin = idx in g.winLine
                    if (v == 1) {
                        stroke.color = if (inWin) 0xFFFFFFFF.toInt() else 0xFF5CEBFF.toInt()
                        stroke.strokeWidth = cs * 0.11f; stroke.alpha = al
                        val d = cs * 0.24f
                        c.drawLine(cx - d, cy - d, cx + d, cy + d, stroke)
                        c.drawLine(cx - d, cy + d, cx + d, cy - d, stroke)
                    } else if (v == 2) {
                        stroke.color = if (inWin) 0xFFFFFFFF.toInt() else 0xFFFF9F5A.toInt()
                        stroke.strokeWidth = cs * 0.11f; stroke.alpha = al
                        c.drawCircle(cx, cy, cs * 0.26f, stroke)
                    } else if (g.winner == 0 && !g.waitingAt) {
                        cardHitRects += cellRect to {
                            g.humanMove(idx)?.let { applyTicTacToeHuman(it) }
                        }
                    }
                }
                if (g.winLine.size == 3) {
                    val s0 = g.winLine.first(); val s2 = g.winLine.last()
                    stroke.color = 0xFF6CF4FF.toInt(); stroke.strokeWidth = H * 0.008f; stroke.alpha = al
                    c.drawLine(gx + (s0 % 3 + 0.5f) * cs, gy + (s0 / 3 + 0.5f) * cs, gx + (s2 % 3 + 0.5f) * cs, gy + (s2 / 3 + 0.5f) * cs, stroke)
                }
                stroke.alpha = 255

                // Right column inside card: status, score, difficulty toggle, Rematch
                val rx = gx + gs + W * 0.025f; val rw = (x + w - rx).coerceAtLeast(W * 0.12f)
                val status = when {
                    g.winner == 1 -> "You won!"
                    g.winner == 2 -> "AT won!"
                    g.winner == 3 -> "Draw!"
                    g.waitingAt -> "AT thinking..."
                    else -> "Your turn (X)"
                }
                val stCol = when (g.winner) { 1 -> 0xFF64F4A8.toInt(); 2 -> 0xFFFF9F5A.toInt(); else -> 0xFFF2F6FA.toInt() }
                val sl = layout(status, H * 0.042f, rw.toInt(), stCol, al, 2, false, medium = true)
                c.save(); c.translate(rx, gy + H * 0.01f); sl.draw(c); c.restore()

                val scTxt = "You ${g.scoreYou}  \u00B7  Draw ${g.scoreDraw}\nAT ${g.scoreAt}"
                val scl = layout(scTxt, H * 0.034f, rw.toInt(), 0xFF9FB4C8.toInt(), al, 2, false)
                c.save(); c.translate(rx, gy + H * 0.11f); scl.draw(c); c.restore()

                val bh = H * 0.088f
                val modeR = RectF(rx, gy + gs - bh * 2.25f, rx + rw, gy + gs - bh * 1.25f)
                fill.color = 0x66243242.toInt(); fill.alpha = (190 * a).toInt()
                c.drawRoundRect(modeR, bh / 2f, bh / 2f, fill); fill.alpha = 255
                val ml = layout(if (g.smartMode) "AI: Smart" else "AI: Easy", H * 0.034f, rw.toInt(), 0xFFEAF2F8.toInt(), al, 1, true)
                c.save(); c.translate(rx, modeR.centerY() - ml.height / 2f); ml.draw(c); c.restore()
                cardHitRects += modeR to { setGame("Tic-Tac-Toe", g.copy(smartMode = !g.smartMode)) }

                val remR = RectF(rx, gy + gs - bh, rx + rw, gy + gs)
                fill.color = 0xAA174D61.toInt(); fill.alpha = (220 * a).toInt()
                c.drawRoundRect(remR, bh / 2f, bh / 2f, fill); fill.alpha = 255
                val rl = layout("Rematch", H * 0.036f, rw.toInt(), 0xFF70F4FF.toInt(), al, 1, true, medium = true)
                c.save(); c.translate(rx, remR.centerY() - rl.height / 2f); rl.draw(c); c.restore()
                cardHitRects += remR to { setGame("Tic-Tac-Toe", g.resetBoard()) }
            }
            is GameState.Connect4 -> {
                val bw = minOf(w * 0.62f, H * 0.56f)
                val cell = bw / g.cols
                val bh = cell * g.rows
                val bx0 = x; val by0 = y0 + H * 0.01f
                rect.set(bx0, by0, bx0 + bw, by0 + bh)
                fill.color = 0x881A293A.toInt(); fill.alpha = (200 * a).toInt()
                c.drawRoundRect(rect, H * 0.025f, H * 0.025f, fill); fill.alpha = 255
                for (col in 0 until g.cols) {
                    val colRect = RectF(bx0 + col * cell, by0, bx0 + (col + 1) * cell, by0 + bh)
                    if (g.winner == 0 && !g.waitingAt && g.dropRow(col) >= 0) {
                        cardHitRects += colRect to { g.humanDrop(col)?.let { applyConnect4Human(it) } }
                    }
                    for (row in 0 until g.rows) {
                        val idx = row * g.cols + col
                        val cx = bx0 + (col + 0.5f) * cell; val cy = by0 + (row + 0.5f) * cell
                        val v = g.board[idx]
                        fill.color = when (v) { 1 -> 0xFF5CEBFF.toInt(); 2 -> 0xFFFF9F5A.toInt(); else -> 0xFF0B111A.toInt() }
                        fill.alpha = al
                        c.drawCircle(cx, cy, cell * 0.36f, fill)
                        if (idx in g.winCells) {
                            stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = H * 0.005f; stroke.alpha = al
                            c.drawCircle(cx, cy, cell * 0.41f, stroke)
                        }
                    }
                }
                fill.alpha = 255; stroke.alpha = 255
                val rx = bx0 + bw + W * 0.022f; val rw = (x + w - rx).coerceAtLeast(W * 0.12f)
                val status = when {
                    g.winner == 1 -> "You got 4!"
                    g.winner == 2 -> "AT got 4!"
                    g.winner == 3 -> "Board full!"
                    g.waitingAt -> "AT thinking..."
                    else -> "Tap a column"
                }
                val sl = layout(status, H * 0.040f, rw.toInt(), 0xFFF2F6FA.toInt(), al, 2, false, medium = true)
                c.save(); c.translate(rx, by0); sl.draw(c); c.restore()
                val scl = layout("You ${g.scoreYou}  \u00B7  AT ${g.scoreAt}", H * 0.034f, rw.toInt(), 0xFF9FB4C8.toInt(), al, 1, false)
                c.save(); c.translate(rx, by0 + H * 0.11f); scl.draw(c); c.restore()
                val btnH = H * 0.09f
                val remR = RectF(rx, by0 + bh - btnH, rx + rw, by0 + bh)
                fill.color = 0xAA174D61.toInt(); fill.alpha = (220 * a).toInt()
                c.drawRoundRect(remR, btnH / 2f, btnH / 2f, fill); fill.alpha = 255
                val rl = layout("New Game", H * 0.034f, rw.toInt(), 0xFF70F4FF.toInt(), al, 1, true, medium = true)
                c.save(); c.translate(rx, remR.centerY() - rl.height / 2f); rl.draw(c); c.restore()
                cardHitRects += remR to { setGame("Connect-4 Mini", g.resetBoard()) }
            }
            is GameState.MemoryMatch -> {
                val topTxt = if (g.completed) "Solved in ${g.moves} moves!" else "Moves: ${g.moves}" + (if (g.bestMoves > 0) "  \u00B7  Best: ${g.bestMoves}" else "")
                val tl = layout(topTxt, H * 0.038f, (w * 0.68f).toInt(), if (g.completed) 0xFF64F4A8.toInt() else 0xFFA4B8C8.toInt(), al, 1, false, medium = true)
                c.save(); c.translate(x, y0); tl.draw(c); c.restore()
                val rH = H * 0.072f
                val resetR = RectF(x + w * 0.72f, y0 - H * 0.005f, x + w, y0 + rH)
                fill.color = 0x77174D61.toInt(); fill.alpha = (200 * a).toInt()
                c.drawRoundRect(resetR, rH / 2f, rH / 2f, fill); fill.alpha = 255
                val rl = layout("Reset", H * 0.032f, resetR.width().toInt(), 0xFF70F4FF.toInt(), al, 1, true)
                c.save(); c.translate(resetR.left, resetR.centerY() - rl.height / 2f); rl.draw(c); c.restore()
                cardHitRects += resetR to { setGame("Memory Match", g.reset()) }

                val cols = 4; val rows = 3; val gap = W * 0.012f
                val gy = y0 + H * 0.095f
                val cw = (w - gap * (cols - 1)) / cols
                val ch = ((bot - gy - gap * (rows - 1)) / rows).coerceAtMost(H * 0.16f)
                for (i in g.cards.indices) {
                    val row = i / cols; val col = i % cols
                    val rx = x + col * (cw + gap); val ry = gy + row * (ch + gap)
                    val tile = RectF(rx, ry, rx + cw, ry + ch)
                    val up = i in g.matched || i in g.flipped
                    fill.color = when { i in g.matched -> 0x88164A52.toInt(); up -> 0xAA25384B.toInt(); else -> 0x661C2634.toInt() }
                    fill.alpha = (210 * a).toInt(); c.drawRoundRect(tile, H * 0.02f, H * 0.02f, fill); fill.alpha = 255
                    if (up) {
                        drawMemorySymbol(c, g.cards[i], tile.centerX(), tile.centerY(), minOf(cw, ch) * 0.28f, al)
                    } else {
                        fill.color = 0x5556D4EC; c.drawCircle(tile.centerX(), tile.centerY(), H * 0.012f, fill)
                        if (!g.locked) {
                            cardHitRects += tile to {
                                val (nxt, miss) = g.tap(i)
                                setGame("Memory Match", nxt)
                                val tok = gameGen
                                if (nxt.completed) show("excited", 2200, Gesture.CHEER)
                                if (miss) postDelayed({
                                    if (tok != gameGen) return@postDelayed
                                    val c0 = (card?.smart as? SmartKind.Game)?.state as? GameState.MemoryMatch ?: return@postDelayed
                                    setGame("Memory Match", c0.clearMismatch())
                                }, 650L)
                            }
                        }
                    }
                }
            }
            is GameState.SimonPulse -> {
                val msg = when {
                    g.gameOver -> "Oops! Streak: ${g.streak}  \u00B7  Best: ${g.bestStreak}"
                    g.showStep >= 0 -> "Watch pattern (${g.sequence.size})..."
                    else -> "Your turn!  Streak: ${g.streak}"
                }
                val ml = layout(msg, H * 0.038f, (w * 0.70f).toInt(), if (g.gameOver) 0xFFFF8888.toInt() else 0xFFF2F6FA.toInt(), al, 1, false, medium = true)
                c.save(); c.translate(x, y0); ml.draw(c); c.restore()
                val rH = H * 0.072f
                val resR = RectF(x + w * 0.72f, y0 - H * 0.005f, x + w, y0 + rH)
                fill.color = 0x88174D61.toInt(); fill.alpha = (210 * a).toInt()
                c.drawRoundRect(resR, rH / 2f, rH / 2f, fill); fill.alpha = 255
                val rl = layout(if (g.gameOver) "Retry" else "Restart", H * 0.032f, resR.width().toInt(), 0xFF70F4FF.toInt(), al, 1, true)
                c.save(); c.translate(resR.left, resR.centerY() - rl.height / 2f); rl.draw(c); c.restore()
                cardHitRects += resR to {
                    setGame("Simon Pulse", g.restart())
                    val tok = gameGen
                    postDelayed({ stepSimonPlayback(tok) }, 400L)
                }

                val padCols = intArrayOf(0xFF38E8FF.toInt(), 0xFF34E89E.toInt(), 0xFFFFB84D.toInt(), 0xFFA97CFF.toInt())
                val gap = W * 0.02f; val py0 = y0 + H * 0.105f
                val pw = (w - gap) / 2f; val ph = (bot - py0 - gap) / 2f
                for (p in 0..3) {
                    val col = p % 2; val row = p / 2
                    val r = RectF(x + col * (pw + gap), py0 + row * (ph + gap), x + col * (pw + gap) + pw, py0 + row * (ph + gap) + ph)
                    val lit = g.activePad == p
                    fill.color = padCols[p]
                    fill.alpha = ((if (lit) 235 else 75) * a).toInt()
                    c.drawRoundRect(r, H * 0.032f, H * 0.032f, fill)
                    stroke.color = padCols[p]; stroke.alpha = ((if (lit) 255 else 155) * a).toInt(); stroke.strokeWidth = H * 0.004f
                    c.drawRoundRect(r, H * 0.032f, H * 0.032f, stroke)
                    if (!g.gameOver && g.showStep < 0) {
                        cardHitRects += r to {
                            val (nxt, nextRound) = g.tapPad(p)
                            setGame("Simon Pulse", nxt.copy(activePad = p))
                            val tok = gameGen
                            postDelayed({
                                if (tok != gameGen) return@postDelayed
                                val nowG = (card?.smart as? SmartKind.Game)?.state as? GameState.SimonPulse ?: return@postDelayed
                                if (nowG.activePad == p && nowG.showStep < 0) setGame("Simon Pulse", nowG.copy(activePad = -1))
                            }, 180L)
                            if (nxt.gameOver) show("shocked", 1500)
                            else if (nextRound) {
                                show("happy", 1000)
                                val tok2 = gameGen
                                postDelayed({ stepSimonPlayback(tok2) }, 550L)
                            }
                        }
                    }
                }
                fill.alpha = 255; stroke.alpha = 255
            }
        }
    }

    private fun drawMemorySymbol(c: Canvas, id: Int, cx: Float, cy: Float, r: Float, al: Int) {
        val cols = intArrayOf(0xFF5CEBFF.toInt(), 0xFF64F4A8.toInt(), 0xFFFFD166.toInt(), 0xFFFF7EB6.toInt(), 0xFFB892FF.toInt(), 0xFFFF9F5A.toInt())
        val col = cols[id % cols.size]
        fill.color = col; fill.alpha = al
        stroke.color = col; stroke.alpha = al; stroke.strokeWidth = r * 0.28f
        when (id % 6) {
            0 -> c.drawCircle(cx, cy, r * 0.85f, stroke)
            1 -> { path.reset(); path.moveTo(cx, cy - r); path.lineTo(cx + r, cy); path.lineTo(cx, cy + r); path.lineTo(cx - r, cy); path.close(); c.drawPath(path, fill) }
            2 -> { star(path, cx, cy, r, r * 0.45f, 0f); c.drawPath(path, fill) }
            3 -> { path.reset(); path.moveTo(cx, cy - r * 0.9f); path.lineTo(cx + r * 0.9f, cy + r * 0.8f); path.lineTo(cx - r * 0.9f, cy + r * 0.8f); path.close(); c.drawPath(path, fill) }
            4 -> { c.drawLine(cx - r * 0.85f, cy, cx + r * 0.85f, cy, stroke); c.drawLine(cx, cy - r * 0.85f, cx, cy + r * 0.85f, stroke) }
            else -> { rect.set(cx - r * 0.8f, cy - r * 0.8f, cx + r * 0.8f, cy + r * 0.8f); c.drawRoundRect(rect, r * 0.22f, r * 0.22f, stroke) }
        }
        fill.alpha = 255; stroke.alpha = 255
    }

    /* while a card is up: subtle caption cleanly above the robot at top-left so it never covers face or body */
    private fun drawWordsUnder(c: Canvas, a: Float) {
        if (sayText.isEmpty() && heardText.isEmpty()) return
        val al = (255 * a).toInt(); val w = (W * 0.36f).toInt(); val x = W * 0.025f
        var y = if (!npRect.isEmpty) npRect.bottom + H * 0.02f else H * 0.045f
        if (y > H * 0.28f) return
        if (heardText.isNotEmpty()) {
            val l = layout("\u201C$heardText\u201D", H * 0.032f, w, 0xFF94AABF.toInt(), al, 1, true)
            c.save(); c.translate(x, y); l.draw(c); c.restore(); y += l.height + H * 0.008f
        }
        if (sayText.isNotEmpty() && y < H * 0.32f) {
            val l = layout(sayText, H * 0.036f, w, 0xFFF2F6FA.toInt(), al, 2, true, medium = true)
            c.save(); c.translate(x, y); l.draw(c); c.restore()
        }
    }

    /* the camera is on: a small red dot and "Looking", clear of the bottom-left Talk pill */
    private fun drawCamera(c: Canvas, now: Long) {
        val dotY = if (talkBtnRect.isEmpty) H * 0.93f else H * 0.79f
        fill.color = Colors.RED; fill.alpha = if ((now / 600) % 2 == 0L) 255 else 120
        c.drawCircle(W * 0.03f, dotY, H * 0.018f, fill); fill.alpha = 255
        label.textSize = H * 0.04f; label.color = 0xFFC9CED6.toInt()
        c.drawText("Looking", W * 0.055f, dotY + H * 0.015f, label); label.color = 0xFF8A9199.toInt()
    }

    fun onCard(k: Card?) {
        val now = SystemClock.uptimeMillis()
        gameGen++
        card = k; cardUntil = now + (k?.holdMs ?: 0L); lastTouch = now
    }

    fun onIncomingCall(caller: String?, video: Boolean = false) {
        incomingCaller = caller
        incomingVideo = video
        if (caller != null) { callPickerOpen = false; activity?.stop(); activityRequested = false; show("excited", 4000) }
        invalidate()
    }

    /* Always-visible bottom-left Talk pill on the home screen (touch-to-listen trigger). */
    private fun drawTalkPill(c: Canvas, now: Long) {
        val h = if (modernTheme) H * 0.114f else H * 0.098f
        val w = W * (if (modernTheme) 0.106f else 0.135f)
        val left = W * (if (modernTheme) 0.036f else 0.025f)
        val top = H * (if (modernTheme) 0.942f else 0.955f) - h
        talkBtnRect.set(left, top, left + w, top + h)
        if (modernTheme) {
            fill.color = 0x46010306; rect.set(left, top + H * 0.009f, left + w, top + h + H * 0.013f); c.drawRoundRect(rect, h / 2, h / 2, fill)
        }
        val listening = voice == VoiceState.LISTENING
        val muted = voice == VoiceState.MUTED
        fill.color = when {
            listening -> 0xCC164A5C.toInt()
            muted -> 0xC82E181D.toInt()
            modernTheme -> 0x9424313D.toInt()
            else -> 0xD8141A26.toInt()
        }
        c.drawRoundRect(talkBtnRect, h / 2, h / 2, fill)
        stroke.color = when {
            listening -> Colors.CYAN
            muted -> Colors.RED
            modernTheme -> 0x648CA3B5
            else -> Colors.CYAN
        }
        if (listening) stroke.alpha = (160 + 95 * abs(sin(now / 260f))).toInt()
        stroke.strokeWidth = H * (if (listening) 0.006f else if (modernTheme) 0.0028f else 0.005f)
        c.drawRoundRect(talkBtnRect, h / 2, h / 2, stroke)
        stroke.alpha = 255
        if (modernTheme) {
            val ir = h * 0.19f; val iy = talkBtnRect.centerY()
            val lbl = when { listening -> "Hear"; muted -> "Mute"; voice == VoiceState.THINKING -> "Think"; else -> "Talk" }
            text.textSize = H * 0.041f
            val tw = text.measureText(lbl)
            val gap = ir * 0.85f
            val startX = talkBtnRect.centerX() - (ir * 1.4f + gap + tw) / 2f
            val ix = startX + ir * 0.7f
            stroke.color = 0xFFEAF2F8.toInt(); stroke.strokeWidth = H * 0.0042f
            rect.set(ix - ir * 0.42f, iy - ir * 0.85f, ix + ir * 0.42f, iy + ir * 0.22f)
            c.drawRoundRect(rect, ir * 0.42f, ir * 0.42f, stroke)
            rect.set(ix - ir * 0.72f, iy - ir * 0.35f, ix + ir * 0.72f, iy + ir * 0.55f)
            c.drawArc(rect, 0f, 180f, false, stroke)
            c.drawLine(ix, iy + ir * 0.55f, ix, iy + ir * 0.92f, stroke)
            c.drawLine(ix - ir * 0.42f, iy + ir * 0.92f, ix + ir * 0.42f, iy + ir * 0.92f, stroke)
            text.textAlign = Paint.Align.LEFT; text.color = 0xFFF2F6FA.toInt(); text.alpha = 255
            c.drawText(lbl, ix + ir * 0.7f + gap, iy + text.textSize * 0.35f, text)
            text.textAlign = Paint.Align.CENTER
        } else {
            text.textAlign = Paint.Align.CENTER; text.color = 0xFFFFFFFF.toInt(); text.textSize = H * 0.042f; text.alpha = 255
            val lbl = when { listening -> "\uD83C\uDF99 Hear"; muted -> "\uD83D\uDD07 Mute"; voice == VoiceState.THINKING -> "\u25CF Think"; else -> "\uD83C\uDF99 Talk" }
            c.drawText(lbl, talkBtnRect.centerX(), talkBtnRect.centerY() + text.textSize * 0.36f, text)
        }
    }

    /* Call pill: sits cleanly next to Talk (bottom-left) in Modern Studio, or bottom-right in Kids mode. */
    private fun drawCallPill(c: Canvas) {
        val h = if (modernTheme) H * 0.114f else H * 0.098f
        val w = W * (if (modernTheme) 0.106f else 0.125f)
        val left = if (modernTheme) talkBtnRect.right + W * 0.016f else W * 0.98f - w
        val top = H * (if (modernTheme) 0.942f else 0.955f) - h
        callBtnRect.set(left, top, left + w, top + h)
        if (modernTheme) {
            fill.color = 0x46010306; rect.set(left, top + H * 0.009f, left + w, top + h + H * 0.013f); c.drawRoundRect(rect, h / 2, h / 2, fill)
        }
        fill.color = if (modernTheme) 0x9424313D.toInt() else 0xD8141A26.toInt(); c.drawRoundRect(callBtnRect, h / 2, h / 2, fill)
        stroke.color = if (modernTheme) 0x648CA3B5 else Colors.CYAN
        stroke.strokeWidth = H * (if (modernTheme) 0.0028f else 0.005f)
        c.drawRoundRect(callBtnRect, h / 2, h / 2, stroke)
        if (modernTheme) {
            val ir = h * 0.19f; val iy = callBtnRect.centerY()
            text.textSize = H * 0.041f
            val tw = text.measureText("Call")
            val gap = ir * 0.85f
            val startX = callBtnRect.centerX() - (ir * 1.4f + gap + tw) / 2f
            val ix = startX + ir * 0.7f
            stroke.color = 0xFFEAF2F8.toInt(); stroke.strokeWidth = H * 0.0045f
            path.reset()
            path.moveTo(ix - ir * 0.65f, iy - ir * 0.55f)
            path.quadTo(ix - ir * 0.72f, iy + ir * 0.65f, ix + ir * 0.62f, iy + ir * 0.65f)
            c.drawPath(path, stroke)
            fill.color = 0xFFEAF2F8.toInt()
            c.drawCircle(ix - ir * 0.52f, iy - ir * 0.48f, ir * 0.22f, fill)
            c.drawCircle(ix + ir * 0.55f, iy + ir * 0.56f, ir * 0.22f, fill)
            text.textAlign = Paint.Align.LEFT; text.color = 0xFFF2F6FA.toInt(); text.alpha = 255
            c.drawText("Call", ix + ir * 0.7f + gap, iy + text.textSize * 0.35f, text)
            text.textAlign = Paint.Align.CENTER
        } else {
            text.textAlign = Paint.Align.CENTER; text.color = 0xFFFFFFFF.toInt(); text.textSize = H * 0.044f; text.alpha = 255
            c.drawText("\uD83D\uDCDE Call", callBtnRect.centerX(), callBtnRect.centerY() + text.textSize * 0.36f, text)
        }
    }

    /* Theme-adaptive Settings gear pill: bottom-right in Modern Studio, right beside Call in Kids Storybook. */
    private fun drawSettingsPill(c: Canvas) {
        val h = if (modernTheme) H * 0.114f else H * 0.098f
        val left = if (modernTheme) W * 0.964f - h else callBtnRect.left - W * 0.014f - h
        val top = H * (if (modernTheme) 0.942f else 0.955f) - h
        settingsBtnRect.set(left, top, left + h, top + h)
        if (modernTheme) {
            fill.color = 0x46010306; rect.set(left, top + H * 0.009f, left + h, top + h + H * 0.013f); c.drawRoundRect(rect, h / 2, h / 2, fill)
        }
        fill.color = if (modernTheme) 0x9424313D.toInt() else 0xD8141A26.toInt()
        c.drawRoundRect(settingsBtnRect, h / 2, h / 2, fill)
        stroke.color = if (modernTheme) 0x648CA3B5 else Colors.CYAN
        stroke.strokeWidth = H * (if (modernTheme) 0.0028f else 0.005f)
        c.drawRoundRect(settingsBtnRect, h / 2, h / 2, stroke)

        val cx = settingsBtnRect.centerX()
        val cy = settingsBtnRect.centerY()
        val gr = h * 0.22f
        val gearCol = if (modernTheme) 0xFFEAF2F8.toInt() else 0xFFFFFFFF.toInt()
        stroke.color = gearCol
        stroke.strokeWidth = H * 0.0052f
        c.drawCircle(cx, cy, gr * 0.62f, stroke)
        for (i in 0 until 8) {
            val a = i * (PI / 4.0)
            val ca = cos(a).toFloat(); val sa = sin(a).toFloat()
            c.drawLine(cx + ca * gr * 0.66f, cy + sa * gr * 0.66f, cx + ca * gr * 1.02f, cy + sa * gr * 1.02f, stroke)
        }
    }

    /* Quick Contact Picker card when tapping the Call button. */
    private fun drawCallPicker(c: Canvas) {
        fill.color = 0xBB000000.toInt(); c.drawRect(0f, 0f, W, H, fill)
        val cw = W * 0.64f; val ch = H * 0.78f
        val cl = (W - cw) / 2; val ct = (H - ch) / 2
        rect.set(cl, ct, cl + cw, ct + ch)
        fill.color = 0xFF161A22.toInt(); c.drawRoundRect(rect, H * 0.04f, H * 0.04f, fill)
        stroke.color = 0xFF2BE4FF.toInt(); stroke.strokeWidth = H * 0.004f; c.drawRoundRect(rect, H * 0.04f, H * 0.04f, stroke)

        text.textAlign = Paint.Align.CENTER; text.color = Colors.CYAN; text.textSize = H * 0.058f; text.alpha = 255
        c.drawText("\uD83D\uDCDE Call Contact", W / 2, ct + H * 0.095f, text)

        callItemRects.clear()
        callAudioRects.clear()
        callVideoRects.clear()
        val shown = callContacts.take(4)
        if (shown.isEmpty()) {
            text.color = 0xFFC9CED6.toInt(); text.textSize = H * 0.044f
            c.drawText("No contacts added yet.", W / 2, ct + ch * 0.42f, text)
            text.color = 0xFF8A9199.toInt(); text.textSize = H * 0.036f
            c.drawText("Tap Settings below to add an iPhone contact.", W / 2, ct + ch * 0.52f, text)
        } else {
            val rowW = cw * 0.86f; val rowL = W / 2 - rowW / 2; val bh = H * 0.115f; val gap = H * 0.022f
            val btnW = rowW * 0.24f; val btnGap = rowW * 0.025f
            var y = ct + H * 0.14f
            for (ctact in shown) {
                val rct = RectF(rowL, y, rowL + rowW, y + bh)
                callItemRects += rct
                fill.color = 0xFF1A2230.toInt(); c.drawRoundRect(rct, bh / 2, bh / 2, fill)
                label.typeface = typefaceMedium; label.textSize = H * 0.046f; label.color = 0xFFF2F4F7.toInt()
                c.drawText(ctact.name, rowL + rowW * 0.05f, rct.centerY() + label.textSize * 0.35f, label)

                val vidR = RectF(rowL + rowW - btnW - rowW * 0.02f, y + bh * 0.12f, rowL + rowW - rowW * 0.02f, y + bh * 0.88f)
                val audR = RectF(vidR.left - btnW - btnGap, vidR.top, vidR.left - btnGap, vidR.bottom)
                callAudioRects += audR
                callVideoRects += vidR
                val ah = audR.height()
                fill.color = 0xFF15384A.toInt(); c.drawRoundRect(audR, ah / 2, ah / 2, fill)
                fill.color = 0xFF1F4B3B.toInt(); c.drawRoundRect(vidR, ah / 2, ah / 2, fill)
                text.textSize = H * 0.036f
                text.color = Colors.CYAN; c.drawText("\uD83D\uDCDE Audio", audR.centerX(), audR.centerY() + text.textSize * 0.35f, text)
                text.color = Colors.GREEN; c.drawText("\uD83D\uDCF9 Video", vidR.centerX(), vidR.centerY() + text.textSize * 0.35f, text)
                y += bh + gap
            }
            label.typeface = Typeface.DEFAULT; label.color = 0xFF8A9199.toInt()
        }
        val fbW = cw * 0.34f; val fbH = H * 0.105f; val fy = ct + ch - fbH - H * 0.04f
        callSettingsRect.set(W / 2 - fbW - cw * 0.04f, fy, W / 2 - cw * 0.04f, fy + fbH)
        callCloseRect.set(W / 2 + cw * 0.04f, fy, W / 2 + cw * 0.04f + fbW, fy + fbH)
        fill.color = 0xFF22262D.toInt(); c.drawRoundRect(callSettingsRect, fbH / 2, fbH / 2, fill); c.drawRoundRect(callCloseRect, fbH / 2, fbH / 2, fill)
        text.color = 0xFFF2F4F7.toInt(); text.textSize = H * 0.042f
        c.drawText("Settings", callSettingsRect.centerX(), callSettingsRect.centerY() + text.textSize * 0.35f, text)
        c.drawText("Close", callCloseRect.centerX(), callCloseRect.centerY() + text.textSize * 0.35f, text)
    }

    /* Full-screen Incoming Call banner with Answer (Video / Audio) / Decline buttons. */
    private fun drawIncomingCall(c: Canvas, caller: String, now: Long) {
        fill.color = 0xCC000000.toInt(); c.drawRect(0f, 0f, W, H, fill)
        val cw = W * 0.74f; val ch = H * 0.62f; val cl = (W - cw) / 2; val ct = (H - ch) / 2
        rect.set(cl, ct, cl + cw, ct + ch)
        fill.color = 0xFF151922.toInt(); c.drawRoundRect(rect, H * 0.05f, H * 0.05f, fill)
        stroke.color = Colors.GREEN; stroke.strokeWidth = H * 0.006f; c.drawRoundRect(rect, H * 0.05f, H * 0.05f, stroke)

        text.textAlign = Paint.Align.CENTER
        text.color = Colors.GREEN; text.alpha = if ((now / 450) % 2 == 0L) 255 else 150; text.textSize = H * 0.052f
        c.drawText(if (incomingVideo) "\uD83D\uDCF9 INCOMING VIDEO CALL" else "\uD83D\uDCDE INCOMING AUDIO CALL", W / 2, ct + H * 0.13f, text)
        text.alpha = 255; text.color = 0xFFFFFFFF.toInt(); text.textSize = H * 0.095f
        c.drawText(caller, W / 2, ct + H * 0.3f, text)

        val bh = H * 0.14f; val by = ct + ch - bh - H * 0.07f
        if (incomingVideo) {
            val bw = cw * 0.27f; val gap = cw * 0.04f
            callAnsRect.set(W / 2 - bw * 1.5f - gap, by, W / 2 - bw * 0.5f - gap, by + bh)
            callAnsAudioRect.set(W / 2 - bw / 2, by, W / 2 + bw / 2, by + bh)
            callDecRect.set(W / 2 + bw * 0.5f + gap, by, W / 2 + bw * 1.5f + gap, by + bh)
            fill.color = 0xFF2EBD6B.toInt(); c.drawRoundRect(callAnsRect, bh / 2, bh / 2, fill)
            fill.color = 0xFF15384A.toInt(); c.drawRoundRect(callAnsAudioRect, bh / 2, bh / 2, fill)
            fill.color = 0xFFE53935.toInt(); c.drawRoundRect(callDecRect, bh / 2, bh / 2, fill)
            text.textSize = H * 0.048f
            text.color = 0xFF000000.toInt(); c.drawText("Video", callAnsRect.centerX(), callAnsRect.centerY() + text.textSize * 0.35f, text)
            text.color = Colors.CYAN; c.drawText("Audio", callAnsAudioRect.centerX(), callAnsAudioRect.centerY() + text.textSize * 0.35f, text)
            text.color = 0xFFFFFFFF.toInt(); c.drawText("Decline", callDecRect.centerX(), callDecRect.centerY() + text.textSize * 0.35f, text)
        } else {
            callAnsAudioRect.setEmpty()
            val bw = cw * 0.38f
            callAnsRect.set(W / 2 - bw - cw * 0.05f, by, W / 2 - cw * 0.05f, by + bh)
            callDecRect.set(W / 2 + cw * 0.05f, by, W / 2 + cw * 0.05f + bw, by + bh)
            fill.color = 0xFF2EBD6B.toInt(); c.drawRoundRect(callAnsRect, bh / 2, bh / 2, fill)
            fill.color = 0xFFE53935.toInt(); c.drawRoundRect(callDecRect, bh / 2, bh / 2, fill)
            text.textSize = H * 0.055f
            text.color = 0xFF000000.toInt(); c.drawText("Answer", callAnsRect.centerX(), callAnsRect.centerY() + text.textSize * 0.35f, text)
            text.color = 0xFFFFFFFF.toInt(); c.drawText("Decline", callDecRect.centerX(), callDecRect.centerY() + text.textSize * 0.35f, text)
        }
    }

    // ---------------------------------------------------------------- the clock

    /* The clock: digits drawn here, not a font. Each digit is seven rounded bars in a cyan-to-blue glow, the bars it
     * does not use faintly there (a modern LED look), a colon that breathes; the date in small capitals under it. At
     * night it is amber and dimmer. */
    private val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private var segShaderFor = 0
    private val SEGS = intArrayOf(0b1110111, 0b0010010, 0b1011101, 0b1011011, 0b0111010, 0b1101011, 0b1101111, 0b1010010, 0b1111111, 0b1111011)

    private fun drawClock(c: Canvas, a: Float, s: Float = 1f, cxp: Float = -1f, y0p: Float = -1f) {
        val cal = Calendar.getInstance()
        val h24 = DateFormat.is24HourFormat(context)
        var hh = cal.get(Calendar.HOUR_OF_DAY); val mm = cal.get(Calendar.MINUTE)
        if (!h24) { hh %= 12; if (hh == 0) hh = 12 }
        val night = Mood.night(cal.get(Calendar.HOUR_OF_DAY))
        val top = if (night) 0xFFFFC46B.toInt() else 0xFF5CF0FF.toInt()
        val bottom = if (night) 0xFFFF7A3D.toInt() else 0xFF3D7BFF.toInt()
        val al = ((if (night) 170 else 255) * a).toInt()

        val dh = H * 0.36f * s; val dw = dh * 0.52f; val gap = dw * 0.38f; val colon = dw * 0.55f
        val y0 = if (y0p >= 0f) y0p else H * 0.42f
        val digits = listOf(hh / 10, hh % 10, mm / 10, mm % 10)
        val showFirst = h24 || hh >= 10
        val total = (if (showFirst) 4 else 3) * dw + (if (showFirst) 2 else 1) * gap + colon + gap
        val ccx = if (cxp >= 0f) cxp else W / 2
        var x = ccx - total / 2
        val key = (top xor bottom) + (y0 * 10).toInt() + (dh * 100).toInt()
        if (segShaderFor != key) {
            segPaint.shader = android.graphics.LinearGradient(0f, y0, 0f, y0 + dh, top, bottom, android.graphics.Shader.TileMode.CLAMP)
            segShaderFor = key
        }
        segPaint.strokeWidth = dw * 0.2f
        for ((i, d) in digits.withIndex()) {
            if (i == 0 && !showFirst) continue
            digit(c, d, x, y0, dw, dh, al)
            x += dw + gap
            if (i == 1) {                                          // the colon, breathing
                val br = 0.45f + 0.55f * abs(sin(SystemClock.uptimeMillis() / 1000f * PI.toFloat()))
                fill.shader = null; fill.color = top; fill.alpha = (al * br).toInt()
                val r = dw * 0.11f
                c.drawCircle(x + colon / 2 - gap / 2, y0 + dh * 0.32f, r, fill)
                c.drawCircle(x + colon / 2 - gap / 2, y0 + dh * 0.68f, r, fill)
                fill.alpha = 255
                x += colon
            }
        }
        if (!h24) {
            label.textSize = H * 0.05f * maxOf(s, 0.6f); label.color = top; label.alpha = al
            c.drawText(if (cal.get(Calendar.AM_PM) == Calendar.AM) "AM" else "PM", x - gap + dw * 0.1f, y0 + dh * 0.25f, label)
            label.color = 0xFF8A9199.toInt(); label.alpha = 255
        }
        val date = DateFormat.format(if (s < 1f) "EEE  d MMM" else "EEEE  \u00B7  d MMMM", cal).toString().uppercase()
        text.color = if (s < 1f) 0xFFE6E2F5.toInt() else if (night) 0xFF8A6A4A.toInt() else 0xFF8A9199.toInt(); text.alpha = (255 * a).toInt()
        text.textSize = H * 0.055f * (if (s < 1f) 0.75f else 1f); text.letterSpacing = 0.18f
        c.drawText(date, ccx, if (s < 1f) y0 + dh + H * 0.055f else H * 0.92f, text)
        text.letterSpacing = 0f; text.alpha = 255
    }

    /* one digit: bars a top, b top left, c top right, d middle, e bottom left, f bottom right, g bottom */
    private fun digit(c: Canvas, d: Int, x: Float, y: Float, w: Float, h: Float, al: Int) {
        val m = SEGS[d]
        val p = segPaint.strokeWidth / 2 + w * 0.04f
        val xl = x + p; val xr = x + w - p; val yt = y + p; val ym = y + h / 2; val yb = y + h - p
        val lines = arrayOf(
            floatArrayOf(xl + p, yt, xr - p, yt), floatArrayOf(xl, yt + p, xl, ym - p), floatArrayOf(xr, yt + p, xr, ym - p),
            floatArrayOf(xl + p, ym, xr - p, ym), floatArrayOf(xl, ym + p, xl, yb - p), floatArrayOf(xr, ym + p, xr, yb - p),
            floatArrayOf(xl + p, yb, xr - p, yb))
        for (s in 0 until 7) {
            val on = (m shr (6 - s)) and 1 == 1
            segPaint.alpha = if (on) al else (al * 0.07f).toInt()
            val q = lines[s]
            c.drawLine(q[0], q[1], q[2], q[3], segPaint)
        }
    }

    // ---------------------------------------------------------------- shapes

    private fun heart(p: Path, x: Float, y: Float, s: Float) {
        p.reset()
        p.moveTo(x, y + s * 0.35f)
        p.cubicTo(x - s * 0.55f, y - s * 0.05f, x - s * 0.35f, y - s * 0.5f, x, y - s * 0.2f)
        p.cubicTo(x + s * 0.35f, y - s * 0.5f, x + s * 0.55f, y - s * 0.05f, x, y + s * 0.35f)
        p.close()
    }

    private fun star(p: Path, x: Float, y: Float, r: Float, ri: Float, rotDeg: Float) {
        p.reset()
        for (i in 0 until 10) {
            val a = (rotDeg / 180f * PI.toFloat()) + i * PI.toFloat() / 5 - PI.toFloat() / 2
            val rr = if (i % 2 == 0) r else ri
            val px = x + cos(a) * rr; val py = y + sin(a) * rr
            if (i == 0) p.moveTo(px, py) else p.lineTo(px, py)
        }
        p.close()
    }

    private fun drop(p: Path, x: Float, y: Float, s: Float) {
        p.reset()
        p.moveTo(x, y - s * 1.6f)
        p.cubicTo(x + s * 0.2f, y - s * 0.6f, x + s, y - s * 0.2f, x + s, y + s * 0.3f)
        p.cubicTo(x + s, y + s * 0.9f, x - s, y + s * 0.9f, x - s, y + s * 0.3f)
        p.cubicTo(x - s, y - s * 0.2f, x - s * 0.2f, y - s * 0.6f, x, y - s * 1.6f)
        p.close()
    }

    // ---------------------------------------------------------------- touch

    private fun inEye(x: Float, y: Float): Boolean {
        if (buddyMode) return (abs(x - (buddy.eyeCX - buddy.eyeSep)) < buddy.eyeW * 1.6f || abs(x - (buddy.eyeCX + buddy.eyeSep)) < buddy.eyeW * 1.6f) && abs(y - buddy.eyeCY) < buddy.eyeH * 1.6f
        val cy = 0.44f * H; val sep = 0.17f * W
        return (abs(x - (W / 2 - sep)) < 0.1f * W || abs(x - (W / 2 + sep)) < 0.1f * W) && abs(y - cy) < 0.24f * H
    }

    private fun hug() { mood.cheer(0.2f); show("love", 3200, Gesture.HEART_HANDS) }

    private fun tap(x: Float, y: Float, now: Long) {
        if (menuOpen) {
            menuOpen = false
            when (menuRects.indexOfFirst { it.contains(x, y) }) {
                0 -> openGame("menu")
                1 -> context.startActivity(android.content.Intent(context, SettingsActivity::class.java))
                2 -> openApps()
                3 -> context.packageManager.getLaunchIntentForPackage("com.android.vending")?.let {
                    context.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                4 -> VoiceService.instance?.startTraining()
                5 -> startDemo()
            }
            return
        }
        if (train != null) { if (stopRect.contains(x, y)) VoiceService.instance?.cancelTraining(); return }
        if (incomingCaller != null) {
            when {
                callAnsRect.contains(x, y) -> CallManager.answerIncoming(context, video = incomingVideo)
                !callAnsAudioRect.isEmpty && callAnsAudioRect.contains(x, y) -> CallManager.answerIncoming(context, video = false)
                callDecRect.contains(x, y) -> CallManager.declineIncoming()
            }
            return
        }
        if (callPickerOpen) {
            val aIdx = callAudioRects.indexOfFirst { it.contains(x, y) }
            val vIdx = callVideoRects.indexOfFirst { it.contains(x, y) }
            val rIdx = callItemRects.indexOfFirst { it.contains(x, y) }
            when {
                vIdx >= 0 && vIdx < callContacts.size -> { callPickerOpen = false; CallManager.startOutgoing(context, callContacts[vIdx], video = true) }
                aIdx >= 0 && aIdx < callContacts.size -> { callPickerOpen = false; CallManager.startOutgoing(context, callContacts[aIdx], video = false) }
                rIdx >= 0 && rIdx < callContacts.size -> { callPickerOpen = false; CallManager.startOutgoing(context, callContacts[rIdx], video = false) }
                callSettingsRect.contains(x, y) -> { callPickerOpen = false; context.startActivity(android.content.Intent(context, SettingsActivity::class.java).putExtra("tab", 3)) }
                else -> callPickerOpen = false
            }
            return
        }
        if (!talkBtnRect.isEmpty && talkBtnRect.contains(x, y)) {
            Sfx.play("pop")
            activity?.let { if (!it.done) it.stop() }
            activityRequested = false
            VoiceService.instance?.listen()
            return
        }
        if (!callBtnRect.isEmpty && callBtnRect.contains(x, y)) {
            Sfx.play("pop")
            callContacts = CallBook.contacts(context)
            callPickerOpen = true
            return
        }
        if (!settingsBtnRect.isEmpty && settingsBtnRect.contains(x, y)) {
            Sfx.play("pop")
            menuOpen = true
            return
        }
        if (nowPlayingTap(x, y)) return
        timerBadgeRects.firstOrNull { it.first.contains(x, y) }?.let { (_, tab) ->
            Sfx.play("pop")
            context.startActivity(android.content.Intent(context, ClockActivity::class.java).putExtra("tab", tab))
            return
        }
        if (buddyMode && place == World.Place.YARD && signRect.contains(x, y)) {
            Sfx.play("pop")
            context.startActivity(android.content.Intent(context, ClockActivity::class.java).putExtra("tab", 0))
            return
        }
        if (buddyMode && activity?.let { !it.done && it.onTap(x, y, stage) } == true) return
        if (buddyMode && activity == null && place == World.Place.ROOM && ringLabel == null) {
            if (x in W * World.CLOSET_L..W * World.CLOSET_R && y in H * World.CLOSET_TOP..H * 0.9f) { startActivity("costume"); return }
            if (x in W * World.TV_L..W * World.TV_R && y in H * World.TV_T..H * World.TV_B) { startActivity("tv"); return }
            if (hypot(x - W * 0.66f, y - H * 0.2f) < H * 0.1f) {
                Sfx.play("pop")
                context.startActivity(android.content.Intent(context, ClockActivity::class.java).putExtra("tab", 0))
                return
            }
        }
        // quick taps on her body: calm friendly response in Modern mode; Kids mode can topple
        if (onBody(x, y) && ringLabel == null && !modernTheme) {
            bodyTaps.addLast(now); while (bodyTaps.isNotEmpty() && now - bodyTaps.first() > 900) bodyTaps.removeFirst()
            if (bodyTaps.size in 2..3 && fallAt == 0L && !flying && !dragging) { bodyTaps.clear(); textUntil = 0; fallOver(now); return }
        }
        activity?.let { a -> if (!a.done) { a.stop(); activityRequested = false; show(if (a is Sleep) "sleepy" else "surprised", 900); postDelayed({ show("hello", 2400) }, 900); return } }
        if (demo) { demo = false; setBase(now, force = true); return }
        if (ringLabel != null) {
            if (snoozeRect.contains(x, y)) { Clockwork.snooze(context); show("sleepy", 2000) }
            else { Clockwork.stopRinging(); show("relieved", 1500) }
            return
        }
        if (!wordsCloseRect.isEmpty && wordsCloseRect.contains(x, y)) { textUntil = 0; Sfx.play("pop"); return }
        if (card != null && card?.smart != null && !Bus.camera && x > W * 0.415f) {
            if (cardCloseRect.contains(x, y)) { card = null; gameGen++; Sfx.play("pop"); return }
            cardHitRects.firstOrNull { it.first.contains(x, y) }?.let { (_, act) -> Sfx.play("pop"); act(); return }
            return
        }
        if ((card != null || Bus.camera) && x > W * 0.42f) { card = null; gameGen++; if (Bus.camera) VoiceService.instance?.stopCamera(); return }      // a tap on the card puts it away
        if (talking) { VoiceService.instance?.stopTalking(); return }
        if (now < textUntil) { textUntil = 0; return }    // a tap clears the words
        if (buddyMode) {
            val r = buddy.radius
            when {
                hypot(x - buddy.antennaX, y - buddy.antennaY) < r * 0.3f -> { buddy.boing(); Sfx.play("boing"); show("surprised", 900); postDelayed({ show("giggle", 1200) }, 900); return }
                hypot(x - (buddy.centerX - r * 0.68f), y - (buddy.centerY - r * 0.74f)) < r * 0.32f ||
                    hypot(x - (buddy.centerX + r * 0.68f), y - (buddy.centerY - r * 0.74f)) < r * 0.32f -> { target.earTwitch = 1f; pose.earTwitch = 1f; show("giggle", 1300); return }
                hypot(x - buddy.centerX, y - (buddy.centerY + r * 0.58f)) < r * 0.25f -> { mood.cheer(0.1f); show("laugh", 1600); return }
                onBody(x, y) -> {}
            }
        }
        tapTimes.addLast(now)
        while (tapTimes.isNotEmpty() && now - tapTimes.first() > 1600) tapTimes.removeFirst()
        val quick = tapTimes.size >= 2 && now - tapTimes.elementAt(tapTimes.size - 2) < 320
        when {
            tapTimes.size >= 5 -> { mood.annoy(0.35f); show("angry"); tapTimes.clear() }
            inEye(x, y) -> {
                mood.annoy(0.15f)
                show(if (mood.annoyance > 0.6f) "angry" else if (mood.annoyance > 0.3f) "annoyed" else "surprised", 1400)
            }
            quick -> { mood.cheer(0.1f); show("excited", 2000) }
            else -> { mood.cheer(0.06f); show("joy", 1400) }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val wasClock = clock > 0.5f
                lastTouch = now
                Clockwork.acknowledge()                        // (a reminder is not said again: she was seen)
                Bus.reminderActiveUntil = 0L
                downAt = now; downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                moved = 0f; reversals = 0; lastDir = 0; longFired = false
                downOnBody = !modernTheme && onBody(e.x, e.y) && fallAt == 0L && !flying
                lastMoveAt = now; moveVX = 0f; moveVY = 0f
                if (wasClock) {
                    longFired = true
                    if (e.y in H * 0.36f..H * 0.86f) {
                        Sfx.play("pop")
                        context.startActivity(android.content.Intent(context, ClockActivity::class.java).putExtra("tab", 0))
                    } else show("hello", 2400)
                    return true
                }   // woken: a wave, or opens Clock Hub when tapping clock digits
                postDelayed(longPress, 700)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - lastX; val dy = e.y - lastY
                moved += hypot(dx, dy)
                if (abs(dx) > 8) {
                    val dir = if (dx > 0) 1 else -1
                    if (lastDir != 0 && dir != lastDir) reversals++
                    lastDir = dir
                }
                val mdt = ((now - lastMoveAt).coerceAtLeast(1)).toFloat()
                moveVX = moveVX * 0.6f + 0.4f * dx / mdt * 1000f; moveVY = moveVY * 0.6f + 0.4f * dy / mdt * 1000f; lastMoveAt = now
                lastX = e.x; lastY = e.y
                if (moved > 30) removeCallbacks(longPress)
                if (!dragging && downOnBody && reversals < 2 && hypot(e.x - downX, e.y - downY) > buddy.radius * 0.6f && now - downAt < 600) {
                    dragging = true; activity?.stop(); show("surprised", 60_000)
                }
                if (dragging) { dragX = e.x.coerceIn(buddyR(), W - buddyR()); dragY = e.y }
                lastTouch = now
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                lastTouch = now
                if (dragging) {                              // let go: she drops (or flies, if flicked)
                    dragging = false; flying = true
                    flyJump = pose.jump; flyFrom = flyJump
                    flyVX = (moveVX / buddyR()).coerceIn(-8f, 8f); flyVY = (-moveVY / buddyR()).coerceIn(-6f, 8f)
                    show("shocked", 2000)
                    return true
                }
                if (longFired) return true
                val dur = now - downAt
                when {
                    reversals >= 4 -> { mood.cheer(0.12f); show("laugh") }
                    moved > 150 -> { mood.cheer(0.15f); show("pet") }
                    moved < 30 && dur < 450 -> tap(e.x, e.y, now)
                }
            }
            MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
        return true
    }
}
