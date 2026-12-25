package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeTest {
    private val screen = Box(0, 0, 1080, 2420)

    @Test fun staysOnScreenWhateverTheAppReports() {
        // X's profile page reports a scrolling area that starts far above the screen.
        val odd = listOf(Box(0, -3000, 1080, 900), Box(-1080, 0, 200, 2420), Box(0, 300, 1080, 9000), screen)
        for (area in odd) for (direction in listOf("up", "down", "left", "right")) {
            val s = Swipe.within(area, screen, direction) ?: continue
            assertTrue("$area $direction $s", listOf(s.x1, s.x2).all { it > 0 && it < 1080 } && listOf(s.y1, s.y2).all { it > 0 && it < 2420 })
        }
    }

    @Test fun downMeansTheFingerMovesUp() {
        val s = Swipe.within(screen, screen, "down")!!
        assertTrue(s.y1 > s.y2)
        assertEquals(s.x1, s.x2, 0f)
    }

    @Test fun offScreenAreasAreRefused() {
        assertNull(Swipe.within(Box(0, 3000, 1080, 5000), screen, "down"))
    }
}
