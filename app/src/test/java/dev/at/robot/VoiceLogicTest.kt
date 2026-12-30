package dev.at.robot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class VoiceLogicTest {
    @Test fun detectsQuestionsAcrossEnglishAndHinglish() {
        assertTrue(VoiceService.looksLikeQuestion("What time should I set the alarm?"))
        assertTrue(VoiceService.looksLikeQuestion("Would you like me to play music"))
        assertTrue(VoiceService.looksLikeQuestion("Which one should I pick"))
        assertTrue(VoiceService.looksLikeQuestion("Batao kaun sa song chalau"))
        assertTrue(VoiceService.looksLikeQuestion("Kya main timer laga du"))
        assertFalse(VoiceService.looksLikeQuestion("Okay, I set your alarm for 7 AM."))
        assertFalse(VoiceService.looksLikeQuestion("Done."))
        assertFalse(VoiceService.looksLikeQuestion(""))
    }

    @Test fun recognizesExpandedWakePhrasesWithoutFalsePositives() {
        assertTrue(VoiceService.isWake("hey a t"))
        assertTrue(VoiceService.isWake("hey e t what time is it"))
        assertTrue(VoiceService.isWake("hey et turn on the fan"))
        assertTrue(VoiceService.isWake("hey tee"))
        assertTrue(VoiceService.isWake("okay at set a timer"))
        assertTrue(VoiceService.isWake("hi a tea"))
        assertFalse(VoiceService.isWake("hello there"))
        assertFalse(VoiceService.isWake("okay then let us go"))
        assertFalse(VoiceService.isWake("it is hot today"))
        assertFalse(VoiceService.isWake("[unk]"))
    }

    @Test fun highPassFilterAttenuatesLowHumAndKeepsSpeech() {
        val n = 1600
        val hum = ShortArray(n) { i -> (10000.0 * sin(2.0 * PI * 40.0 * i / 16000.0)).toInt().toShort() }
        val voice = ShortArray(n) { i -> (10000.0 * sin(2.0 * PI * 1000.0 * i / 16000.0)).toInt().toShort() }

        fun rms(a: ShortArray): Double {
            var s = 0.0
            for (i in n / 2 until n) s += a[i].toDouble() * a[i]
            return sqrt(s / (n - n / 2))
        }

        VoiceService.HighPassFilter().process(hum)
        VoiceService.HighPassFilter().process(voice)
        assertTrue("40 Hz rumble should drop significantly", rms(hum) < 4000.0)
        assertTrue("1 kHz voice tone should stay clear", rms(voice) > 6500.0)
    }
}
