package dev.at.robot

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/* The voiceprint's maths on the PC: ten takes of "Hey A T" (Windows' voice at several speeds, tools/make-test-voices.ps1)
 * must come closer to each other than other phrases come to them, and the match must find "hey AT" at the start of a
 * longer sentence. */
class VoiceprintTest {
    private fun load(name: String): ShortArray {
        val f = File(javaClass.classLoader!!.getResource("voice/$name")!!.toURI())
        val b = f.readBytes()
        return ShortArray((b.size - 44) / 2) { i -> ((b[44 + 2 * i].toInt() and 255) or (b[45 + 2 * i].toInt() shl 8)).toShort() }
    }
    private fun trimmed(s: ShortArray): ShortArray { val (a, b) = Voiceprint.trim(s, 30f); return s.copyOfRange(a, b) }

    @Test fun takesAreCloserThanOtherPhrases() {
        val pos = (0 until 10).map { trimmed(load("pos_$it.wav")) }
        val feats = pos.map { Mfcc.features(it) }
        val p = feats.indices.map { i -> Voiceprint.score(feats[i], feats.filterIndexed { k, _ -> k != i }).first }
        val n = (0 until 8).map { i -> Voiceprint.score(Mfcc.features(trimmed(load("neg_$i.wav"))), feats).first }
        println("takes against the others: " + p.joinToString { "%.2f".format(it) })
        println("other phrases:            " + n.joinToString { "%.2f".format(it) })
        assertTrue("every other phrase is further than the furthest take", n.minOrNull()!! > p.maxOrNull()!!)
    }

    @Test fun findsTheWakeWordAtTheStartOfASentence() {
        val tpl = (0 until 9).map { Mfcc.features(trimmed(load("pos_$it.wav"))) }
        val sentence = trimmed(load("pos_9.wav")) + trimmed(load("neg_2.wav"))   // "hey AT" then "what time is it"
        val (s, end) = Voiceprint.score(Mfcc.features(sentence), tpl)
        val alone = Voiceprint.score(Mfcc.features(trimmed(load("pos_9.wav"))), tpl).first
        val others = (0 until 8).map { i -> Voiceprint.score(Mfcc.features(trimmed(load("neg_$i.wav"))), tpl).first }
        println("in a sentence: %.2f (alone %.2f, other phrases from %.2f), ends at frame %d of %d".format(s, alone, others.minOrNull(), end, Mfcc.frames(sentence.size)))
        assertTrue("in a sentence it matches about as well as alone", s < alone + 3f)
        assertTrue(s < others.minOrNull()!! * 0.6f)
        assertTrue("ends before the rest of the sentence", end * Mfcc.HOP < trimmed(load("pos_9.wav")).size + 4000)
    }
}
