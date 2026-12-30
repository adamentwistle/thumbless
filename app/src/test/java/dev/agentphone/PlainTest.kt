package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlainTest {
    private fun same(expected: Plain, vararg said: String) = said.forEach { assertEquals(it, expected, Plain.read(it)) }

    @Test fun plainCommandsNeedNoModel() {
        same(Plain.Torch(true), "Turn on the torch.", "torch on", "Turn the flashlight on, please", "Can you turn on my flashlight?")
        same(Plain.Torch(false), "Turn off the torch now", "Switch the torch off")
        same(Plain.Switch("dark_theme", true), "Turn on the dark theme", "Turn dark mode on")
        same(Plain.Switch("wifi", false), "Turn off Wi-Fi", "Turn the wifi off", "switch off my wi fi")
        same(Plain.Switch("do_not_disturb", true), "Turn on do not disturb")
        same(Plain.Media("pause"), "Pause", "Pause the music.")
        same(Plain.Media("play"), "Resume the podcast", "Play")
        same(Plain.Media("next"), "Next song", "Skip this track", "Play the next song")
        same(Plain.Media("previous"), "Previous track")
        same(Plain.Screenshot, "Take a screenshot")
        same(Plain.Home, "Go home", "Go to the home screen")
        same(Plain.Battery, "How much battery do I have left?", "What's my battery?")
        same(Plain.App("whatsapp"), "Open WhatsApp.", "Please open WhatsApp for me")
    }

    @Test fun volume() {
        same(Plain.Volume("up"), "Volume up", "Turn the volume up", "Turn up the volume")
        same(Plain.Volume("down"), "Turn down the volume")
        same(Plain.Volume("30"), "Turn the volume down to 30 percent", "Set the volume to 30%", "Set volume to thirty per cent", "Volume 30")
        same(Plain.Volume("mute"), "Mute the volume")
        for (other in listOf("Set the volume to 130", "Set the volume to loud", "Mute the family group", "Turn the ringer volume up", "Mute")) assertNull(other, Plain.read(other))
    }

    @Test fun timers() {
        same(Plain.Timer(300), "Set a 5 minute timer", "Set a timer for five minutes", "Start a five-minute timer", "Timer for 5 mins", "Set me a timer for 5 minutes please")
        same(Plain.Timer(5400), "Set a timer for 1 hour and 30 minutes", "Set a timer for an hour and a half")
        same(Plain.Timer(1800), "Set a timer for half an hour", "Set a half hour timer")
        same(Plain.Timer(45), "Set a forty five second timer")
        same(Plain.Timer(3600), "Set a timer for an hour")
        for (other in listOf("Set a timer", "Set a timer for the pasta", "Set a timer for 5 minutes called pasta", "Set a timer for 0 minutes", "Set a 48 hour timer",
            "Set a timer for 5 minutes and 10 minutes", "Set a pasta timer", "Set a timer for 5", "Set two 5 minute timers", "Stop the timer")) assertNull(other, Plain.read(other))
    }

    /** Half understanding a command is worse than taking a second over it. */
    @Test fun anythingMoreGoesToTheModel() {
        for (other in listOf(
            "Turn on the torch and open WhatsApp", "Don't turn on the torch", "Turn on the lights", "Turn off Wi-Fi calling", "Turn on dark mode at 7", "Turn on dark mode in WhatsApp",
            "Is the torch on", "Turn it off", "Turn off the alarm", "Pause my routines", "Play Bohemian Rhapsody", "Skip breakfast tomorrow", "Text Sam to turn off the torch",
            "Every day at 9 turn on do not disturb", "What did I miss?", "Go home and tell Sam", "",
        )) assertNull(other, Plain.read(other))
    }

    /** Undo is said as a command, so each has to be understood again and put back exactly what was there. */
    @Test fun undoingAVolumeLandsOnTheSameStep() {
        for (most in listOf(7, 15, 25, 30)) for (step in 0..most) {
            val undo = Plain.read(Undo.volume(step, most)) as Plain.Volume
            assertEquals("$step of $most", step, Direct.level(undo.level, 3, most))
        }
    }

    @Test fun undoingASwitchIsUnderstood() {
        for (page in listOf("wifi", "bluetooth", "airplane_mode", "dark_theme", "night_light", "do_not_disturb", "battery_saver", "location"))
            assertEquals(Plain.Switch(page, false), Plain.read(Undo.switch(page, on = true)))
        assertEquals(Plain.Torch(false), Plain.read(Undo.torch(on = true)))
    }

    @Test fun saysHowLong() {
        assertEquals("1 hour 30 minute", Plain.length(5400))
        assertEquals("45 second", Plain.length(45))
    }

    @Test fun namesOfAppsCompareAsTheySound() {
        assertEquals(Plain.words("WhatsApp"), (Plain.read("Open WhatsApp!") as Plain.App).name)
        assertEquals("disney+", Plain.words("Disney+"))
        assertEquals("booking.com", Plain.words("Booking.com"))
    }
}
