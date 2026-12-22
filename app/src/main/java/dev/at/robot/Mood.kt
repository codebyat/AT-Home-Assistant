package dev.at.robot

/* AT's mood: what the way she is treated leaves behind. Each value drifts back to its resting level, so a poke makes
 * her grumpy for a while, not for ever (as Eilik's grumpy faces come more often the more it is annoyed). The face she
 * shows while nothing else happens comes from here. */
class Mood {
    var happiness = 0.6f; private set     // 0..1
    var annoyance = 0f; private set       // 0..1
    var energy = 0.8f; private set        // 0..1, follows the time of day

    fun cheer(by: Float) { happiness = (happiness + by).coerceIn(0f, 1f); annoyance = (annoyance - by * 0.5f).coerceAtLeast(0f) }
    fun annoy(by: Float) { annoyance = (annoyance + by).coerceIn(0f, 1f); happiness = (happiness - by * 0.3f).coerceAtLeast(0f) }

    fun step(dt: Float, hour: Int) {
        happiness += (0.6f - happiness) * (1 - Math.exp(-dt / 90.0).toFloat())       // about a minute and a half
        annoyance += (0f - annoyance) * (1 - Math.exp(-dt / 40.0).toFloat())
        val rest = if (night(hour)) 0.2f else if (hour < 9) 0.9f else 0.75f
        energy += (rest - energy) * (1 - Math.exp(-dt / 300.0).toFloat())
    }

    /* the face for now: nothing asked for, idle that many seconds */
    fun base(hour: Int, idleSec: Float): String = when {
        night(hour) && idleSec > 45 -> "sleeping"
        night(hour) || energy < 0.3f -> "sleepy"
        annoyance > 0.6f -> "sulky"
        annoyance > 0.35f -> "annoyed"
        idleSec > 600 -> "bored"
        happiness > 0.78f -> "content"
        else -> "neutral"
    }

    companion object { fun night(hour: Int) = hour >= 23 || hour < 6 }
}
