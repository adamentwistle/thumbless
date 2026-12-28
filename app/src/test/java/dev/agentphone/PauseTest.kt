package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseTest {
    @Test fun aFinishedCommandGoesSooner() {
        for (text in listOf("Turn on the torch.", "What did I miss?", "Set a 5 minute timer.")) assertTrue(text, Pause.after(text) < 1000)
    }

    @Test fun aMessageGetsLongerToThink() {
        val message = Pause.after("Tell Sam I'm running late.")
        assertTrue(message > Pause.after("Turn on the torch.") && message < Pause.LONGEST)
    }

    @Test fun trailingOffWaitsLongest() {
        for (text in listOf("Tell Sam I'm running late and.", "Text Sam that", "Open the", "Turn on the torch,", "Set a timer for...")) assertTrue(text, Pause.after(text) > Pause.LONGEST)
    }

    @Test fun whenInDoubtNothingChanges() {
        for (text in listOf("", "Torch.", "turn on the torch")) assertEquals(text, Pause.LONGEST, Pause.after(text))
    }
}
