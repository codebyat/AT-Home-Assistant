package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalIntentTest {

    @Test fun matchesDeterministicCommands() {
        assertEquals(LocalIntent.Action.Media("pause"), LocalIntent.match("pause music"))
        assertEquals(LocalIntent.Action.Media("next"), LocalIntent.match("skip song"))
        assertEquals(LocalIntent.Action.Volume(-2), LocalIntent.match("volume up"))
        assertEquals(LocalIntent.Action.Volume(50), LocalIntent.match("set volume to fifty percent"))
        assertEquals(LocalIntent.Action.Brightness(-1), LocalIntent.match("brightness down"))
        assertEquals(LocalIntent.Action.Brightness(-3), LocalIntent.match("auto brightness"))
        assertEquals(LocalIntent.Action.StopRinging, LocalIntent.match("stop alarm"))
        assertEquals(LocalIntent.Action.TellTime, LocalIntent.match("what time is it"))
    }

    @Test fun filtersKidsActivitiesWhenDisabled() {
        assertEquals(LocalIntent.Action.DoActivity("spiderman"), LocalIntent.match("show spiderman costume", allowActivities = true))
        assertEquals(LocalIntent.Action.DoActivity("sleep"), LocalIntent.match("go to sleep", allowActivities = true))
        assertNull(LocalIntent.match("show spiderman costume", allowActivities = false))
        assertNull(LocalIntent.match("go to sleep", allowActivities = false))
    }

    @Test fun rejectsSingleWordAndLowConfidenceMatches() {
        assertNull(LocalIntent.match("sleep", allowActivities = true))
        assertNull(LocalIntent.match("pause", allowActivities = true))
        assertNull(LocalIntent.match("let's play a game", allowActivities = true))
        assertNull(LocalIntent.parseResultJson("""{"result":[{"conf":0.51,"word":"go"},{"conf":0.95,"word":"to"},{"conf":0.95,"word":"sleep"}],"text":"go to sleep"}""", allowActivities = true))
        assertEquals(LocalIntent.Action.DoActivity("sleep"), LocalIntent.parseResultJson("""{"result":[{"conf":0.95,"word":"go"},{"conf":0.95,"word":"to"},{"conf":0.95,"word":"sleep"}],"text":"go to sleep"}""", allowActivities = true))
    }

    @Test fun rejectsUnknownAndPartialSpeech() {
        assertNull(LocalIntent.match(""))
        assertNull(LocalIntent.match("[unk]"))
        assertNull(LocalIntent.match("what time is the cricket match [unk]"))
        assertNull(LocalIntent.match("play some bollywood songs"))
    }

    @Test fun bargeInGrammarMatchesCleanly() {
        assertTrue(LocalIntent.isBargeStop("stop"))
        assertTrue(LocalIntent.isBargeStop("quiet"))
        assertFalse(LocalIntent.isBargeStop("stop [unk]"))
        assertTrue(LocalIntent.isBargeWake("hey eighty"))
        assertFalse(LocalIntent.isBargeWake("hey [unk]"))
    }
}
