package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class CatchUpTest {
    private val inbox = Inbox()
    private fun add(chat: String, text: String, time: Long, mine: Boolean = false) = inbox.add("key $chat", "WhatsApp", chat, if (mine) "you" else chat, text, time, mine)
    private fun gather(person: String? = null) = inbox.gather(person) { true }

    @Test fun skipsWhatWasSeenOrAnswered() {
        add("Sam", "Dinner at 7?", 1)
        add("Priya", "Call me", 2)
        add("Priya", "Will do", 3, mine = true)
        add("Bob", "Hello", 4)
        inbox.markSeen("key Bob")
        assertEquals(listOf("Dinner at 7?"), inbox.missed().map { it.text })
        add("Priya", "Now please", 5)
        assertEquals(listOf("Priya", "Sam"), gather().map { it.last.chat })
        assertEquals(listOf("Will do", "Now please"), gather().first().messages.map { it.text })
    }

    @Test fun stillInANotificationMeansUnseen() {
        add("Sam", "One", 1)
        inbox.markSeen("key Sam")
        add("Sam", "One", 1) // The app put it up again next to a new one.
        add("Sam", "Two", 2)
        assertEquals(listOf("One", "Two"), inbox.missed().map { it.text })
    }

    @Test fun askingAboutSomeoneIncludesWhatWasSeen() {
        add("Sam", "One", 1)
        add("Bob", "Other", 2)
        inbox.markSeen("key Sam")
        assertEquals(listOf("One"), gather("sam").single().messages.map { it.text })
    }

    @Test fun remembersWhatWasTold() {
        add("Sam", "One", 1)
        assertFalse(gather().single().told)
        inbox.markTold(gather().single().messages.map { it.id })
        assertTrue(gather().single().told)
        add("Sam", "Two", 2)
        assertFalse(gather().single().told)
    }

    @Test fun noticesANewerMessage() {
        val first = add("Sam", "One", 1)!!
        assertFalse(inbox.movedOn(first))
        add("Sam", "ok", 2, mine = true)
        assertFalse(inbox.movedOn(first))
        add("Sam", "Two", 3)
        assertTrue(inbox.movedOn(first))
    }

    @Test fun longChatsAreCut() {
        for (i in 1..30) add("Group", "m$i", i.toLong())
        val chat = gather().single()
        assertEquals(12, chat.messages.size)
        assertEquals(18, chat.leftOut)
        assertEquals("m30", chat.last.text)
    }

    @Test fun hidesCodesOnly() {
        assertEquals("Your code is (number hidden).", CatchUp.safe("Your code is 482913."))
        assertEquals("(number hidden) is your Google verification code", CatchUp.safe("G-482913 is your Google verification code"))
        assertEquals("Use (number hidden) to log in", CatchUp.safe("Use 482 913 to log in"))
        assertEquals("Table for 8 at 19:30, call 01632 960123", CatchUp.safe("Table for 8 at 19:30, call 01632 960123"))
        add("Bank", "Your passcode: 9981", 1)
        assertFalse("9981" in CatchUp.describe(gather(), ZoneOffset.UTC))
    }
}
