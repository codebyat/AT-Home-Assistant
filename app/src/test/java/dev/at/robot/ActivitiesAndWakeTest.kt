package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivitiesAndWakeTest {
    @Test fun matchesAllActivityNamesAndCostumes() {
        for (name in Activity.NAMES) {
            assertNotNull("Activity.resolve failed for $name", Activity.resolve(name))
        }
        assertEquals("spiderman", Activity.resolve("spiderman"))
        assertEquals("spiderman", Activity.resolve("spider-man"))
        assertEquals("spiderman", Activity.resolve("spider man costume"))
        assertEquals("batman", Activity.resolve("put on batman"))
        assertEquals("superman", Activity.resolve("superman"))
        assertEquals("tv", Activity.resolve("watch tv"))
        assertEquals("sleep", Activity.resolve("go to sleep"))
        assertEquals("football", Activity.resolve("play football"))
        assertNull(Activity.resolve("unknown xyz"))
    }

    @Test fun recognizesWakeWordVariants() {
        assertTrue(VoiceService.isWake("hey a t"))
        assertTrue(VoiceService.isWake("hey eighty what time is it"))
        assertTrue(VoiceService.isWake("hey a tea"))
        assertTrue(VoiceService.isWake("okay eighty"))
        assertTrue(VoiceService.isWake("hi a t"))
        assertFalse(VoiceService.isWake("what time is it"))
        assertFalse(VoiceService.isWake("play a song"))
    }

    @Test fun activityPickAvoidsRecentRepeats() {
        val recent = mutableListOf<String>()
        for (i in 0 until 12) {
            val picked = Activity.pickKey(energy = 0.8f, recent = recent.takeLast(4), hour = 17, windy = false)
            assertFalse("Repeated recent activity '$picked' in ${recent.takeLast(4)}", picked in recent.takeLast(4))
            recent.add(picked)
        }
        // Display names (e.g. "building a block tower") also normalize to canonical keys
        val afterBlocks = Activity.pickKey(energy = 0.8f, recent = listOf("building a block tower"), hour = 13, windy = false)
        assertFalse(afterBlocks == "blocks")
    }
}
