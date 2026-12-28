package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectTest {
    @Test fun volumeTakesAPercentageOrADirection() {
        assertEquals(0, Direct.level("0", 5, 15))
        assertEquals(5, Direct.level("30%", 9, 15))
        assertEquals(15, Direct.level("100", 0, 15))
        assertEquals(7, Direct.level("up", 5, 15))
        assertEquals(15, Direct.level("up", 14, 15))
        assertEquals(0, Direct.level("Down", 1, 15))
        assertEquals(0, Direct.level("mute", 9, 15))
    }

    @Test fun aLittleIsNeverSilence() = assertEquals(1, Direct.level("2", 9, 15))

    @Test fun nonsenseIsRefused() {
        for (value in listOf("", "loud", "101", "-5")) assertThrows(ToolError::class.java) { Direct.level(value, 5, 15) }
        assertThrows(ToolError::class.java) { Direct.onOff("maybe") }
    }

    @Test fun findsTheSwitchAPageIsAbout() {
        assertEquals(1, Direct.switchFor("airplane_mode", listOf("Mobile data", "Airplane mode")))
        assertEquals(0, Direct.switchFor("dark_theme", listOf("Use Dark theme")))
        assertEquals(0, Direct.switchFor("dark_theme", listOf(""))) // The only one, and it has no name.
        assertNull(Direct.switchFor("dark_theme", listOf("Bold text"))) // Something else altogether.
        assertEquals(0, Direct.switchFor("wifi", listOf("Wi-Fi", "Wi-Fi calling")))
        assertNull(Direct.switchFor("wifi", listOf("Wi-Fi calling", "Wi-Fi scanning")))
        assertNull(Direct.switchFor("wifi", emptyList()))
    }

    @Test fun knowsWhatASwitchIsAbout() {
        assertEquals("bluetooth", Direct.pageOf("Bluetooth."))
        assertEquals("wifi", Direct.pageOf("Wi-Fi,AndroidWifi"))
        assertEquals("dark_theme", Direct.pageOf("Use dark theme | Off"))
        assertEquals("airplane_mode", Direct.pageOf("Airplane mode"))
        assertEquals("do_not_disturb", Direct.pageOf("Do Not Disturb"))
        assertEquals("battery_saver", Direct.pageOf("Battery Saver"))
        assertEquals("night_light", Direct.pageOf("Night Light"))
        assertEquals("hotspot", Direct.pageOf("Wi-Fi hotspot"))
        for (other in listOf("Quick Share", "Wi-Fi calling", "Bluetooth scanning", "Location history")) assertNull(other, Direct.pageOf(other))
        assertNull(Direct.pageOf("Use Bluetooth when Wi-Fi is off and nothing else is near"))
    }

    @Test fun switches() {
        assertTrue(Direct.onOff("On"))
        assertFalse(Direct.onOff(" off"))
    }
}
