package dev.agentphone

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class SkyTest {
    @Test fun everyMinuteHasColours() {
        for (minute in 0 until 24 * 60) {
            val sky = Sky.at(LocalTime.of(minute / 60, minute % 60))
            for (colour in listOf(sky.high, sky.mid, sky.deep, sky.side)) assertTrue(colour.all { it in 0f..1f })
        }
    }

    @Test fun nightRunsAcrossMidnight() =
        assertArrayEquals(Sky.at(LocalTime.of(23, 59)).high, Sky.at(LocalTime.MIDNIGHT).high, 0.01f)

    @Test fun summaryReadsNaturally() {
        assertEquals("1 step  ·  9.0 s", Agent.Exchange("x", "y", listOf("Opening Settings"), 9_000).summary)
        assertEquals("1 min 5 s", Agent.Exchange("x", "y", emptyList(), 65_000).summary)
    }
}
