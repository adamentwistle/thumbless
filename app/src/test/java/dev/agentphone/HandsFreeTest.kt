package dev.agentphone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsFreeTest {
    @Test fun onlyAPlainYesSends() {
        for (yes in listOf("Yes.", "Yeah!", "Okay, go ahead".substringAfter(", "), "Send it.", "Yes, send it.")) assertEquals(yes, Spoken.Yes, Spoken.read(yes))
        for (no in listOf("No.", "Don’t.", "No, don't send it.", "Cancel", "No doubt.")) assertEquals(no, Spoken.No, Spoken.read(no))
        for (other in listOf("Yes, but say half past.", "No, make it seven.", "Yes I told Sam that yesterday", "sending", "", "Maybe")) {
            assertTrue(other, Spoken.read(other) is Spoken.Other)
        }
    }

    @Test fun dropsTheRestOfTheWakePhrase() {
        for (said in listOf("Hey Thumbless, open it", "Okay, thumbless open it", "Hey, Thumbalus. Open it", "Hey Tumblrus open it", "Hay Dumblus, open it", "Hey thumb less open it", "Humblest open it", "Okay, Thumbilus, open it")) {
            assertEquals(said, "Open it", Wake.trim(said))
        }
        for (said in listOf("Text Sam", "Hey Sam is what I want to write", "Number seven is my favourite", "Tumble dryer timer for an hour", "Okay remember the milk", "Thumbs up to the last message")) {
            assertEquals(said, Wake.trim(said))
        }
        assertEquals("", Wake.trim("Hey Thumbless."))
    }

    @Test fun listensOnlyWhenAsked() {
        val screen = Wake.Companion.When.SCREEN; val charging = Wake.Companion.When.CHARGING
        assertTrue(Wake.shouldListen(screen, screenOn = true, charging = false))
        assertFalse(Wake.shouldListen(screen, screenOn = false, charging = true))
        assertTrue(Wake.shouldListen(charging, screenOn = false, charging = true))
        assertFalse(Wake.shouldListen(charging, screenOn = false, charging = false))
        assertTrue(Wake.shouldListen(Wake.Companion.When.ALWAYS, screenOn = false, charging = false))
    }

    @Test fun tellsASwitchFromTheRowBesideIt() {
        val row = Targets.Candidate("Dark theme | Will never turn on", "", editable = false, clickable = true)
        val switch = Targets.Candidate("Dark theme", "", editable = false, clickable = true, switch = true)
        val same = Targets.Candidate("Dark theme", "", editable = false, clickable = true)
        assertEquals(1, Targets.pick(listOf(same, switch), "Dark theme", "", field = false, last = true))
        assertEquals(0, Targets.pick(listOf(same, switch), "Dark theme", "", field = false, last = false))
        assertEquals(1, Targets.pick(listOf(row, switch), "Dark theme", "", field = false, last = true))
        assertNull(Targets.pick(listOf(same, same), "Dark theme", "", field = false, last = true))
    }

    @Test fun rememberFailures() {
        val route = Route("a", "b", "c", listOf(Step("press"), Step("press")), fails = 2)
        assertEquals(2, Route.from(route.toJson()).fails)
        assertEquals(0, Route.from(JSONObject(route.copy(fails = 0).toJson().toString())).fails)
    }
}

class SendingTest {
    private val field = Box(130, 2140, 880, 2260)

    @Test fun aButtonBesideFilledTextIsSendWhateverItIsCalled() {
        assertTrue(Safety.sitsWhereSendDoes("Show record a voice message screen", Box(912, 2170, 1058, 2316), listOf(field)))
        assertTrue(Safety.sitsWhereSendDoes("", Box(900, 2140, 1020, 2260), listOf(field)))
        assertFalse(Safety.sitsWhereSendDoes("Show attach emoji and stickers screen", Box(790, 2150, 870, 2250), listOf(field)))
        assertFalse("nothing typed", Safety.sitsWhereSendDoes("Voice message", Box(912, 2170, 1058, 2316), emptyList()))
        assertFalse("a chat far above", Safety.sitsWhereSendDoes("Sam Lee", Box(0, 600, 1080, 760), listOf(field)))
        assertFalse("search result under a search box", Safety.sitsWhereSendDoes("Sam Lee", Box(0, 420, 1080, 600), listOf(Box(100, 260, 1000, 400))))
    }

    private fun steps(vararg s: Pair<String, String>) = s.map { Step(it.first, it.second) }

    @Test fun aShortcutNeverMakesTheLastPressAfterTyping() {
        val send = steps("open_app" to "Messages", "type" to "To", "tap" to "Sam", "type" to "Text message", "tap" to "Record a voice message")
        assertFalse(Route.leaveToModel(send, 2))
        assertTrue(Route.leaveToModel(send, 4))
        assertFalse(Route.leaveToModel(steps("open_app" to "Settings", "tap" to "Display"), 1))
    }

    @Test fun aFinalPressStaysMarked() {
        val route = Route("a", "b", "c", steps("tap" to "Post", "tap" to "Home")).marking(setOf("post"))
        assertTrue(Route.leaveToModel(Route.from(route.toJson()).steps, 0))
        assertFalse(Route.leaveToModel(route.steps, 1))
    }
}
