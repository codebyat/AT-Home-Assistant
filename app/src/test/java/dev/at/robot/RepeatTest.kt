package dev.at.robot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/* Live's repeat check: a turn nobody asked for is dropped when it says again what she just said */
class RepeatTest {
    @Test fun sameAnswerAgain() {
        assertTrue(Live.repeats("Playing Kesariya on YouTube Music", "Okay! Playing Kesariya on YouTube Music for you now. Enjoy!"))
        assertTrue(Live.repeats("Theek hai, main ruk jaati", "Theek hai, main ruk jaati hoon."))
        assertTrue(Live.repeats("ठीक है, म्यूज़िक बंद", "ठीक है, म्यूज़िक बंद कर दिया।"))
    }

    @Test fun somethingNew() {
        assertFalse(Live.repeats("Your timer is set for five minutes", "Playing Kesariya on YouTube Music for you now."))
        assertFalse(Live.repeats("Done!", "Playing Kesariya for you now."))           // too short to call a repeat
        assertFalse(Live.repeats("Anything else you want to hear?", ""))
    }
}
