package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SmartHomeTest {
    private val sample = listOf(
        SmartHome.DeviceState("light.bedroom_main", "light", "Bedroom Main Light", "off"),
        SmartHome.DeviceState("light.hall_strip", "light", "Living Room Strip", "on"),
        SmartHome.DeviceState("fan.bedroom_ceiling", "fan", "Bedroom Ceiling Fan", "off"),
        SmartHome.DeviceState("switch.bathroom_geyser", "switch", "Bathroom Geyser", "off"),
        SmartHome.DeviceState("climate.master_ac", "climate", "Master AC", "cool"),
    )

    @Test fun resolvesEnglishAndHinglishAliases() {
        assertEquals("fan.bedroom_ceiling", SmartHome.resolveEntity("bedroom pankha", sample)?.entityId)
        assertEquals("light.bedroom_main", SmartHome.resolveEntity("bedroom batti", sample)?.entityId)
        assertEquals("light.hall_strip", SmartHome.resolveEntity("hall light", sample)?.entityId)
        assertEquals("switch.bathroom_geyser", SmartHome.resolveEntity("geyser", sample)?.entityId)
        assertEquals("climate.master_ac", SmartHome.resolveEntity("ac", sample)?.entityId)
    }

    @Test fun returnsNullForUnknownDevices() {
        assertNull(SmartHome.resolveEntity("", sample))
        assertNull(SmartHome.resolveEntity("garage door", sample))
    }
}
