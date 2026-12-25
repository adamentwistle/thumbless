package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptTest {
    private fun hear(vararg partials: String, end: String?) = Transcript().run { partials.forEach(::partial); finish(end) }

    @Test fun keepsWordsFromBeforeAPause() {
        val whole = "open the settings app and tell me which Android version this is"
        assertEquals(whole, hear("open", "open the settings app", "and", "and tell me which", end = "and tell me which Android version this is"))
        assertEquals(whole, hear("open the settings app", "and tell", end = whole))
    }

    @Test fun acceptsCorrectionsWithoutRepeating() {
        assertEquals("text Amy I am late", hear("text", "text a me", "text Amy I am", end = "text Amy I am late"))
        assertEquals("what time is it", hear("what time is it", end = null))
        assertEquals("", hear(end = null))
    }
}
