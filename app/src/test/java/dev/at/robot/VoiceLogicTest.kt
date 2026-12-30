package dev.at.robot

import org.json.JSONArray
import org.json.JSONObject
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

    @Test fun recognizesExpandedWakePhrasesAndRejectsChatterTraps() {
        assertTrue(VoiceService.isWake("hey a t"))
        assertTrue(VoiceService.isWake("hey e t what time is it"))
        assertTrue(VoiceService.isWake("hey et turn on the fan"))
        assertTrue(VoiceService.isWake("hey tee"))
        assertTrue(VoiceService.isWake("okay at set a timer"))
        assertTrue(VoiceService.isWake("hi a tea"))
        assertFalse(VoiceService.isWake("hey it is cold"))
        assertFalse(VoiceService.isWake("hey tea is ready"))
        assertFalse(VoiceService.isWake("hello there"))
        assertFalse(VoiceService.isWake("okay then let us go"))
        assertFalse(VoiceService.isWake("it is hot today"))
        assertFalse(VoiceService.isWake("[unk]"))
    }

    @Test fun followUpModeFollowsSmartAlwaysAndOffPolicies() {
        assertTrue(VoiceService.shouldContinueFollowUp("smart", askedQuestion = true))
        assertFalse(VoiceService.shouldContinueFollowUp("smart", askedQuestion = false))
        assertTrue(VoiceService.shouldContinueFollowUp("always", askedQuestion = false))
        assertFalse(VoiceService.shouldContinueFollowUp("off", askedQuestion = true))
    }

    @Test fun gatesLowConfidenceVoskAndFusesVoiceprintChecks() {
        val good = JSONArray()
            .put(JSONObject().put("word", "hey").put("conf", 0.92))
            .put(JSONObject().put("word", "at").put("conf", 0.85))
        val muddy = JSONArray()
            .put(JSONObject().put("word", "hey").put("conf", 0.80))
            .put(JSONObject().put("word", "at").put("conf", 0.42))
        assertTrue(VoiceService.wakeConfidenceOk(good))
        assertFalse(VoiceService.wakeConfidenceOk(muddy))

        // Voiceprint rejects low-SNR ambient murmur and weak unaligned non-wake bursts
        assertFalse(VoiceService.voiceprintWakeAllowed(score = 0.70f, threshold = 1.0f, burstPeak = 300f, floor = 180f, recentVoskText = ""))
        assertFalse(VoiceService.voiceprintWakeAllowed(score = 0.92f, threshold = 1.0f, burstPeak = 900f, floor = 180f, recentVoskText = ""))
        // High-margin DTW or Vosk wake onset passes when SNR is crisp
        assertTrue(VoiceService.voiceprintWakeAllowed(score = 0.75f, threshold = 1.0f, burstPeak = 900f, floor = 180f, recentVoskText = ""))
        assertTrue(VoiceService.voiceprintWakeAllowed(score = 0.94f, threshold = 1.0f, burstPeak = 900f, floor = 180f, recentVoskText = "hey [unk]"))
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
