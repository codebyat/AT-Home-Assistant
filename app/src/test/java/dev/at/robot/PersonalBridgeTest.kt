package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalBridgeTest {
    @Test fun parsesAppsScriptAndHaCalendars() {
        val scriptJson = """{"events":[{"title":"Dentist","time":"Today 16:00"},{"title":"Team Sync","time":"Tomorrow 10:00"}]}"""
        val a = PersonalBridge.parseAgendaJson(scriptJson, "Google Calendar")
        assertEquals(2, a.size)
        assertEquals("Dentist", a[0].title)
        assertEquals("Today 16:00", a[0].whenText)

        val haJson = """[{"summary":"Flight to Delhi","start":{"dateTime":"2026-12-22T09:30:00+05:30"}}]"""
        val b = PersonalBridge.parseAgendaJson(haJson, "HA Calendar")
        assertEquals(1, b.size)
        assertEquals("Flight to Delhi", b[0].title)
        assertEquals("2026-12-22 09:30", b[0].whenText)
    }

    @Test fun ignoresMalformedJsonCleanly() {
        assertTrue(PersonalBridge.parseAgendaJson("bad json").isEmpty())
        assertTrue(PersonalBridge.parseAgendaJson("").isEmpty())
    }
}
