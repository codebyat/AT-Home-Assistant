package dev.at.robot

import dev.at.robot.Colors.CYAN
import dev.at.robot.Colors.GREEN
import dev.at.robot.Colors.ORANGE
import dev.at.robot.Colors.PINK
import dev.at.robot.Colors.RED
import dev.at.robot.Colors.SADBLUE
import dev.at.robot.Colors.WHITE
import dev.at.robot.Colors.YELLOW
import dev.at.robot.EyeShape.*
import dev.at.robot.Mouth.*

/* AT's expressions: a look, the gesture that goes with it, and how long it is held before AT goes back to her mood's
 * own face. The names are what the brain (later) and adb ("--es expr <name>") ask for. */
data class Expr(val look: Look, val gesture: Gesture = Gesture.NONE, val holdMs: Long = 2500)

object Expressions {
    val all: LinkedHashMap<String, Expr> = linkedMapOf(
        // calm
        "neutral" to Expr(Look()),
        "content" to Expr(Look(lidBottom = 0.18f, mouth = SMILE, mouthOpen = 0.3f, mouthW = 0.8f)),
        "listening" to Expr(Look(w = 1.05f, h = 1.12f, lookY = -0.02f), holdMs = 6000),
        "speaking" to Expr(Look(lidBottom = 0.15f, mouth = O, motion = Motion.TALK), holdMs = 4000),
        // happy
        "happy" to Expr(Look(lidBottom = 0.35f, mouth = SMILE, mouthOpen = 0.6f, blush = 0.3f)),
        "hello" to Expr(Look(lidBottom = 0.3f, mouth = SMILE, mouthOpen = 0.7f, blush = 0.3f), Gesture.WAVE, 2600),
        "joy" to Expr(Look(shape = HAPPY_ARC, mouth = GRIN, mouthOpen = 0.7f, blush = 0.5f, motion = Motion.BOUNCE), holdMs = 1500),
        "laugh" to Expr(Look(shape = HAPPY_ARC, mouth = GRIN, mouthOpen = 1f, blush = 0.6f, motion = Motion.SHAKE), Gesture.CLAP, 2200),
        "love" to Expr(Look(shape = HEART, color = PINK, mouth = SMILE, mouthOpen = 0.6f, blush = 0.8f, effect = Effect.HEARTS), Gesture.HEART_HANDS, 3000),
        "pet" to Expr(Look(shape = CLOSED, blush = 0.9f, mouth = CAT, mouthOpen = 0.5f, effect = Effect.HEARTS), holdMs = 2600),
        "shy" to Expr(Look(lidBottom = 0.3f, h = 0.85f, lookX = -0.06f, lookY = 0.05f, blush = 1f, mouth = SMILE, mouthOpen = 0.25f, mouthW = 0.6f), Gesture.HIDE, 2600),
        "proud" to Expr(Look(lidL = 0.3f, lidR = 0.3f, lidBottom = 0.25f, lookY = -0.04f, mouth = SMILE, mouthOpen = 0.5f), Gesture.THUMBS_UP),
        "relieved" to Expr(Look(shape = CLOSED, mouth = SMILE, mouthOpen = 0.4f, effect = Effect.SWEAT)),
        "excited" to Expr(Look(shape = STAR, color = YELLOW, mouth = GRIN, mouthOpen = 0.9f, motion = Motion.BOUNCE, effect = Effect.STARS), Gesture.CHEER),
        "wink" to Expr(Look(lidBottom = 0.25f, shapeR = HAPPY_ARC, mouth = SMILE, mouthOpen = 0.6f), holdMs = 1600),
        "cool" to Expr(Look(shape = SHADES, mouth = SMILE, mouthOpen = 0.4f, mouthW = 0.7f), Gesture.THUMBS_UP),
        "humming" to Expr(Look(shape = CLOSED, lidBottom = 0.25f, mouth = O, mouthOpen = 0.25f, effect = Effect.NOTES, motion = Motion.FLOAT), holdMs = 3000),
        "dancing" to Expr(Look(shape = HAPPY_ARC, mouth = GRIN, mouthOpen = 0.7f, effect = Effect.NOTES, motion = Motion.BOUNCE), Gesture.DANCE, 4000),
        // mind
        "curious" to Expr(Look(sizeL = 1.15f, sizeR = 0.85f, lidR = 0.2f, lookX = 0.05f, lookY = -0.03f, mouth = O, mouthOpen = 0.25f)),
        "thinking" to Expr(Look(lidL = 0.25f, lidR = 0.25f, lookX = 0.07f, lookY = -0.08f, mouth = FLAT, mouthW = 0.6f, motion = Motion.DART), holdMs = 3500),
        "confused" to Expr(Look(sizeL = 1.1f, sizeR = 0.8f, lidR = 0.35f, lookX = 0.03f, mouth = WAVY, effect = Effect.QUESTION, color = ORANGE), Gesture.SHRUG),
        "idea" to Expr(Look(w = 1.05f, h = 1.1f, lookY = -0.06f, mouth = O, mouthOpen = 0.4f, effect = Effect.IDEA, color = YELLOW)),
        "focused" to Expr(Look(lidL = 0.35f, lidR = 0.35f, lidBottom = 0.15f, mouth = FLAT, mouthW = 0.5f)),
        // surprise
        "surprised" to Expr(Look(w = 1.1f, h = 1.15f, round = 0.9f, mouth = O, mouthOpen = 0.6f, effect = Effect.EXCLAIM), holdMs = 1800),
        "shocked" to Expr(Look(w = 0.75f, h = 0.8f, round = 1f, mouth = O, mouthOpen = 1f, color = WHITE, motion = Motion.SHAKE), holdMs = 1800),
        "amazed" to Expr(Look(shape = STAR, mouth = O, mouthOpen = 0.7f, effect = Effect.STARS)),
        // sad and scared
        "sad" to Expr(Look(lidL = 0.3f, lidR = 0.3f, tilt = -0.8f, lookY = 0.06f, mouth = FROWN, mouthOpen = 0.5f, color = SADBLUE), holdMs = 3000),
        "crying" to Expr(Look(lidL = 0.35f, lidR = 0.35f, tilt = -0.9f, lidBottom = 0.2f, mouth = WAVY, color = SADBLUE, effect = Effect.TEARS, motion = Motion.SHAKE), holdMs = 3500),
        "scared" to Expr(Look(w = 0.9f, h = 1.1f, tilt = -0.5f, mouth = WAVY, effect = Effect.SWEAT, motion = Motion.SHAKE), Gesture.HIDE, 2600),
        "nervous" to Expr(Look(lidBottom = 0.2f, tilt = -0.4f, lookX = -0.04f, mouth = WAVY, effect = Effect.SWEAT)),
        "lonely" to Expr(Look(lidL = 0.35f, lidR = 0.35f, tilt = -0.6f, lookX = -0.05f, lookY = 0.1f, mouth = FLAT, mouthW = 0.5f, color = SADBLUE, bright = 0.7f), holdMs = 4000),
        // grumpy
        "annoyed" to Expr(Look(lidL = 0.45f, lidR = 0.45f, tilt = 0.25f, mouth = FLAT, mouthW = 0.7f), holdMs = 1800),
        "angry" to Expr(Look(lidL = 0.3f, lidR = 0.3f, tilt = 1f, mouth = FROWN, mouthOpen = 0.7f, color = RED, effect = Effect.ANGER, motion = Motion.SHAKE), holdMs = 2600),
        "sulky" to Expr(Look(lidL = 0.4f, lidR = 0.4f, tilt = 0.4f, lookX = -0.09f, lookY = 0.04f, mouth = FROWN, mouthOpen = 0.3f, effect = Effect.STEAM), holdMs = 4000),
        "eyeroll" to Expr(Look(lidL = 0.3f, lidR = 0.3f, mouth = FLAT, mouthW = 0.6f, motion = Motion.ROLL), Gesture.FACEPALM, 2000),
        // silly
        "silly" to Expr(Look(sizeL = 1.1f, sizeR = 0.8f, mouth = TONGUE, mouthOpen = 0.7f, motion = Motion.BOUNCE)),
        "mischievous" to Expr(Look(lidL = 0.4f, lidR = 0.4f, tilt = 0.35f, lidBottom = 0.3f, lookX = 0.06f, mouth = SMILE, mouthOpen = 0.5f, mouthW = 0.7f)),
        "dizzy" to Expr(Look(shape = SPIRAL, mouth = WAVY, motion = Motion.FLOAT), holdMs = 3000),
        "ko" to Expr(Look(shape = CROSS, mouth = WAVY, motion = Motion.FLOAT), holdMs = 2500),
        // tired
        "sleepy" to Expr(Look(lidL = 0.55f, lidR = 0.55f, lidBottom = 0.15f, lookY = 0.05f, mouth = FLAT, mouthW = 0.5f, bright = 0.7f), holdMs = 4000),
        "yawn" to Expr(Look(lidL = 0.6f, lidR = 0.6f, mouth = O, mouthOpen = 1f, bright = 0.8f), holdMs = 1800),
        "sleeping" to Expr(Look(shape = LINE, effect = Effect.ZZZ, bright = 0.45f, motion = Motion.FLOAT), holdMs = 10000),
        "sick" to Expr(Look(lidL = 0.4f, lidR = 0.45f, tilt = -0.3f, color = GREEN, mouth = WAVY, effect = Effect.SWEAT, motion = Motion.FLOAT), holdMs = 3000),
        // more (v0.7)
        "giggle" to Expr(Look(shape = HAPPY_ARC, lidBottom = 0.2f, mouth = GRIN, mouthOpen = 0.6f, blush = 0.6f, motion = Motion.SHAKE), Gesture.CLAP, 1800),
        "embarrassed" to Expr(Look(lidBottom = 0.35f, h = 0.8f, lookX = -0.07f, lookY = 0.06f, blush = 1f, mouth = WAVY, mouthW = 0.6f, effect = Effect.SWEAT), Gesture.HIDE, 2600),
        "smug" to Expr(Look(lidL = 0.42f, lidR = 0.42f, lidBottom = 0.3f, lookX = 0.05f, mouth = SMILE, mouthOpen = 0.35f, mouthW = 0.6f), holdMs = 2200),
        "grateful" to Expr(Look(shape = HAPPY_ARC, mouth = SMILE, mouthOpen = 0.5f, blush = 0.6f, effect = Effect.HEARTS), Gesture.NAMASTE, 3000),
        "starstruck" to Expr(Look(shape = STAR, color = YELLOW, w = 1.1f, h = 1.1f, mouth = O, mouthOpen = 0.8f, effect = Effect.SHINE, motion = Motion.BOUNCE), Gesture.JAZZ_HANDS, 2600),
        "party" to Expr(Look(shape = STAR, color = PINK, mouth = GRIN, mouthOpen = 1f, effect = Effect.CONFETTI, motion = Motion.BOUNCE), Gesture.DANCE, 4000),
        "suspicious" to Expr(Look(lidL = 0.5f, lidR = 0.2f, tilt = 0.3f, lookX = 0.09f, mouth = FLAT, mouthW = 0.5f), holdMs = 2400),
        "determined" to Expr(Look(lidL = 0.3f, lidR = 0.3f, tilt = 0.5f, lookY = -0.02f, mouth = FLAT, mouthW = 0.7f, bright = 1.1f), Gesture.FIST_PUMP, 2400),
        "wow" to Expr(Look(w = 1.15f, h = 1.2f, round = 0.8f, mouth = O, mouthOpen = 0.9f, effect = Effect.SHINE), holdMs = 1800),
        "touched" to Expr(Look(shape = HAPPY_ARC, tilt = -0.3f, mouth = SMILE, mouthOpen = 0.4f, blush = 0.6f, color = PINK, effect = Effect.TEARS), Gesture.SELF_HUG, 3000),
        "pleading" to Expr(Look(w = 1.12f, h = 1.2f, round = 0.85f, tilt = -0.6f, lookY = -0.05f, mouth = FROWN, mouthOpen = 0.25f, mouthW = 0.5f, effect = Effect.SHINE), holdMs = 2600),
        "worried" to Expr(Look(tilt = -0.7f, lidBottom = 0.1f, lookY = 0.03f, mouth = WAVY, mouthW = 0.7f, color = SADBLUE, effect = Effect.SWEAT), Gesture.CHIN_THINK, 2600),
        "sassy" to Expr(Look(lidL = 0.35f, lidR = 0.35f, lookX = 0.09f, lookY = -0.07f, mouth = SMILE, mouthOpen = 0.3f, mouthW = 0.5f, motion = Motion.ROLL), holdMs = 2000),
        "hungry" to Expr(Look(w = 1.05f, h = 1.1f, lookY = 0.05f, mouth = TONGUE, mouthOpen = 0.8f, effect = Effect.SWEAT), holdMs = 2200),
        "sigh" to Expr(Look(shape = CLOSED, tilt = -0.2f, mouth = O, mouthOpen = 0.3f, mouthW = 0.5f, bright = 0.8f, motion = Motion.FLOAT), Gesture.SHRUG, 2000),
        "sneeze" to Expr(Look(shape = CLOSED, tilt = 0.4f, mouth = O, mouthOpen = 1f, effect = Effect.EXCLAIM, motion = Motion.SHAKE), holdMs = 1400),
        "hiccup" to Expr(Look(w = 1.05f, h = 1.1f, round = 0.9f, mouth = O, mouthOpen = 0.35f, effect = Effect.EXCLAIM, motion = Motion.BOUNCE), holdMs = 1400),
        "namaste" to Expr(Look(shape = HAPPY_ARC, lidBottom = 0.2f, mouth = SMILE, mouthOpen = 0.5f, blush = 0.3f), Gesture.NAMASTE, 2800),
        "salute" to Expr(Look(lidL = 0.15f, lidR = 0.15f, tilt = 0.2f, mouth = SMILE, mouthOpen = 0.3f, mouthW = 0.6f), Gesture.SALUTE, 2400),
        "bored" to Expr(Look(lidL = 0.5f, lidR = 0.5f, lookX = 0.08f, lookY = 0.05f, mouth = FLAT, mouthW = 0.5f), holdMs = 3000),
    )

    /* names the model sometimes uses for one of hers */
    val ALIASES = mapOf("calm" to "content", "calmness" to "content", "peaceful" to "content", "cheerful" to "happy", "glad" to "happy",
        "playful" to "silly", "affectionate" to "love", "loving" to "love", "tired" to "sleepy", "interested" to "curious",
        "apologetic" to "nervous", "sorry" to "sad", "anxious" to "worried", "frustrated" to "annoyed", "impressed" to "amazed",
        "thankful" to "grateful", "greeting" to "namaste", "welcoming" to "hello", "upset" to "sad", "fun" to "joy", "laughing" to "laugh")

    fun get(name: String): Expr = all[name] ?: all.getValue("neutral")
    val names: List<String> get() = all.keys.toList()
    @Suppress("unused") val defaultColor = CYAN
}
