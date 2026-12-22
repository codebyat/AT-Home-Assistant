package dev.at.robot

/* What AT's face looks like at one moment. Every expression is one of these; the face blends from one to the next, so
 * the same few parts give hundreds of looks (the way Anki built Vector's eyes). Sizes are fractions of the eye's own
 * size, looks are fractions of the screen. */

enum class EyeShape { NORMAL, HAPPY_ARC, CLOSED, LINE, HEART, STAR, SPIRAL, CROSS, SHADES }
enum class Mouth { NONE, SMILE, GRIN, O, FROWN, FLAT, WAVY, TONGUE, CAT }
enum class Effect { NONE, HEARTS, TEARS, SWEAT, ZZZ, QUESTION, EXCLAIM, ANGER, STARS, NOTES, STEAM, IDEA, CONFETTI, SHINE }
enum class Motion { NONE, ROLL, DART, SHAKE, BOUNCE, TALK, FLOAT }
enum class Gesture {
    NONE, WAVE, CHEER, SHRUG, CLAP, HEART_HANDS, THUMBS_UP, FACEPALM, DANCE, HIDE,
    NAMASTE, SALUTE, HIGH_FIVE, JAZZ_HANDS, FIST_PUMP, HEAD_SCRATCH, CHIN_THINK, STRETCH, PEEKABOO, SELF_HUG, BYE,
    ROCK, PAPER, SCISSORS;
    /* only her right hand (screen right) comes out */
    val oneHand get() = this in setOf(WAVE, THUMBS_UP, FACEPALM, SALUTE, HIGH_FIVE, FIST_PUMP, HEAD_SCRATCH, CHIN_THINK, ROCK, PAPER, SCISSORS)
}
/* the shape of a hand: a mitten (rounded, a thumb), a fist, open (four fingers and a thumb), a flat palm (namaste),
 * flat and sideways (a salute), scissors (two fingers sideways), a thumbs up */
enum class Hand { MITTEN, FIST, OPEN, PALM, FLAT, SCISSORS, THUMB }

object Colors {
    const val CYAN = 0xFF2BE4FF.toInt()
    const val PINK = 0xFFFF6FB5.toInt()
    const val YELLOW = 0xFFFFE04C.toInt()
    const val ORANGE = 0xFFFFB04C.toInt()
    const val RED = 0xFFFF4F4F.toInt()
    const val SADBLUE = 0xFF6EA8FF.toInt()
    const val GREEN = 0xFF9BE36E.toInt()
    const val WHITE = 0xFFE8FCFF.toInt()
    const val BLUSH = 0xFFFF5C93.toInt()
}

data class Look(
    val w: Float = 1f, val h: Float = 1f,            // the eyes' width and height
    val round: Float = 0.42f,                          // 0 square .. 1 fully round corners
    val sizeL: Float = 1f, val sizeR: Float = 1f,    // one eye bigger than the other: curious
    val lidL: Float = 0f, val lidR: Float = 0f,      // upper lids, 0 open .. 1 closed
    val tilt: Float = 0f,                              // brows: + angry (inner corners down), - sad (outer down)
    val lidBottom: Float = 0f,                         // cheeks pushing the eyes up: smiling eyes
    val lookX: Float = 0f, val lookY: Float = 0f,    // where the eyes look (- left / up)
    val mouthOpen: Float = 0f, val mouthW: Float = 1f,
    val blush: Float = 0f,
    val color: Int = Colors.CYAN, val bright: Float = 1f,
    val shape: EyeShape = EyeShape.NORMAL, val shapeR: EyeShape? = null,   // shapeR: the right eye's, for a wink
    val mouth: Mouth = Mouth.NONE,
    val effect: Effect = Effect.NONE,
    val motion: Motion = Motion.NONE,
) {
    fun rightShape() = shapeR ?: shape
}

fun mixColor(a: Int, b: Int, t: Float): Int {
    fun ch(s: Int) = (((a shr s) and 255) + (((b shr s) and 255) - ((a shr s) and 255)) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
}

fun lerpLook(a: Look, b: Look, t: Float): Look {
    fun f(x: Float, y: Float) = x + (y - x) * t
    val late = t >= 0.5f
    return Look(
        w = f(a.w, b.w), h = f(a.h, b.h), round = f(a.round, b.round),
        sizeL = f(a.sizeL, b.sizeL), sizeR = f(a.sizeR, b.sizeR),
        lidL = f(a.lidL, b.lidL), lidR = f(a.lidR, b.lidR), tilt = f(a.tilt, b.tilt), lidBottom = f(a.lidBottom, b.lidBottom),
        lookX = f(a.lookX, b.lookX), lookY = f(a.lookY, b.lookY),
        mouthOpen = f(a.mouthOpen, b.mouthOpen), mouthW = f(a.mouthW, b.mouthW),
        blush = f(a.blush, b.blush), color = mixColor(a.color, b.color, t), bright = f(a.bright, b.bright),
        shape = if (late) b.shape else a.shape, shapeR = if (late) b.shapeR else a.shapeR,
        mouth = if (late) b.mouth else a.mouth, effect = if (late) b.effect else a.effect,
        motion = if (late) b.motion else a.motion,
    )
}
