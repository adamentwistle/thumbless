package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Test

class SentencesTest {
    @Test fun splitsForSpeaking() {
        assertEquals(listOf("I sent the otter link to Nadia.", "I'll tell you when she replies."), LocalVoice.sentences("I sent the otter link to Nadia. I'll tell you when she replies."))
        assertEquals(listOf("Done. I sent the message to Nadia just now."), LocalVoice.sentences("Done. I sent the message to Nadia just now."))
        assertEquals(listOf("Version 2.5 is at en.wikipedia.org today."), LocalVoice.sentences("Version 2.5 is at en.wikipedia.org today."))
        assertEquals(emptyList<String>(), LocalVoice.sentences("  "))
    }
}
