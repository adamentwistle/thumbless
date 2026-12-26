package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RoutineTest {
    private val london = ZoneId.of("Europe/London")
    private fun at(day: Int, hour: Int, minute: Int = 0, month: Int = 1) = ZonedDateTime.of(2027, month, day, hour, minute, 0, 0, london) // 4 January 2027 is a Monday.
    private fun ZonedDateTime.millis() = toInstant().toEpochMilli()
    private val weekdays = (1..5).toSet()
    private val five = Routine(1, Routine.Kind.CATCH_UP, weekdays, 0, 17 * 60, since = at(1, 12).millis())
    private val reply = Routine(2, Routine.Kind.REPLY, weekdays, 0, 9 * 60, 17 * 60, "Back at 6", "Sam Lee", since = at(1, 12).millis())

    @Test fun nextSkipsTheWeekend() {
        assertEquals(at(4, 17), five.next(at(4, 16, 59)))
        assertEquals(at(5, 17), five.next(at(4, 17)))
        assertEquals(at(11, 17), five.next(at(8, 17, 1)))
        assertNull(five.copy(on = false).next(at(4, 9)))
    }

    @Test fun keepsClockTimeWhenTheClocksChange() {
        val daily = five.copy(days = (1..7).toSet())
        assertEquals(17, daily.next(at(27, 18, month = 3))!!.hour)
        assertEquals(at(28, 17, month = 3), daily.next(at(27, 18, month = 3)))
    }

    @Test fun dueOnceAndNotTooLate() {
        assertFalse(five.due(at(4, 16, 59)))
        assertTrue(five.due(at(4, 17)))
        assertTrue(five.due(at(4, 17, 29)))
        assertFalse(five.due(at(4, 17, 30)))
        assertFalse(five.copy(last = at(4, 17).plusSeconds(1).millis()).due(at(4, 17, 5)))
        assertFalse(five.due(at(9, 17)))
        // Made or switched on just after its time: that one is not owed.
        assertFalse(five.copy(since = at(4, 17, 5).millis()).due(at(4, 17, 6)))
    }

    @Test fun repliesOnlyInItsHours() {
        assertFalse(reply.mayReply(at(4, 8, 59)))
        assertTrue(reply.mayReply(at(4, 9)))
        assertFalse(reply.mayReply(at(4, 17)))
        assertFalse(reply.mayReply(at(9, 12)))
        assertFalse(reply.copy(on = false).mayReply(at(4, 9)))
    }

    @Test fun repliesOnceInTwelveHours() {
        val sent = reply.copy(last = at(4, 9).millis())
        assertFalse(sent.mayReply(at(4, 16, 59)))
        assertTrue(sent.mayReply(at(5, 9)))
    }

    @Test fun overnightBelongsToTheDayItStarts() {
        val night = reply.copy(days = setOf(5), from = 22 * 60, until = 7 * 60)
        assertTrue(night.mayReply(at(8, 23)))
        assertTrue(night.mayReply(at(9, 6, 59)))
        assertFalse(night.mayReply(at(9, 7)))
        assertFalse(night.mayReply(at(8, 6)))
        assertFalse(night.mayReply(at(9, 23)))
    }

    @Test fun repeatingRepliesEnd() {
        val ends = reply.copy(ends = at(4, 12).millis())
        assertTrue(ends.mayReply(at(4, 11, 59)))
        assertFalse(ends.mayReply(at(4, 12)))
    }

    @Test fun onceMeansOnce() {
        val now = at(4, 10)
        val once = five.copy(days = emptySet(), date = Routine.dateFor(17 * 60, -1, now), since = now.millis())
        assertEquals(at(4, 17), once.next(now))
        assertTrue(once.due(at(4, 17, 1)))
        assertNull(once.next(at(4, 17, 1)))
        assertFalse(once.due(at(5, 17, 1)))
        assertFalse(once.copy(last = at(4, 17).plusSeconds(2).millis()).live(at(4, 17, 1)))
        assertFalse(once.stale(at(5, 9)))
        assertTrue(once.stale(at(6, 9)))
        assertEquals(at(5, 9), five.copy(days = emptySet(), from = 9 * 60, date = Routine.dateFor(9 * 60, -1, now)).next(now))
        val window = reply.copy(days = emptySet(), date = Routine.dateFor(9 * 60, 17 * 60, now))
        assertTrue(window.mayReply(at(4, 12)))
        assertFalse(window.mayReply(at(5, 12)))
    }

    @Test fun onlyTheWholeNameInAPrivateChat() {
        fun wrote(chat: String, sender: String = chat, app: String = "WhatsApp") = Message(1, "k", app, chat, sender, "hi", 0, false)
        assertTrue(Routines.fits(reply, wrote("sam lee")))
        assertFalse(Routines.fits(reply, wrote("Sam")))
        assertFalse(Routines.fits(reply, wrote("Sam Lee-Jones")))
        assertFalse(Routines.fits(reply, wrote("Football", "Sam Lee")))
        assertFalse(Routines.fits(reply.copy(app = "Slack"), wrote("Sam Lee")))
    }

    @Test fun anAutomaticReplyIsNotTheUserAnswering() {
        val inbox = Inbox()
        inbox.add("k", "WhatsApp", "Sam", "Sam", "Dinner?", 1, false)
        inbox.markAutomatic("k", "Back at 6")
        inbox.add("k", "WhatsApp", "Sam", "you", "Back at 6", 2, true)
        assertEquals(listOf("Dinner?"), inbox.missed().map { it.text })
        assertTrue("automatic reply" in CatchUp.describe(inbox.gather(null) { true }))
        inbox.add("k", "WhatsApp", "Sam", "you", "Yes!", 3, true)
        assertTrue(inbox.missed().isEmpty())
    }

    @Test fun savesAndReads() {
        assertEquals(reply.copy(ends = 5, last = 6, note = "n", aloud = true), Routine.from(reply.copy(ends = 5, last = 6, note = "n", aloud = true).toJson()))
        assertEquals("Every weekday, 09:00 to 17:00: if Sam Lee writes, reply “Back at 6”", reply.describe())
        assertEquals("Every Monday, Wednesday and Friday at 17:00: catch me up", five.copy(days = setOf(5, 1, 3)).describe())
        assertEquals(17 * 60 + 5, Routine.minutes("17:05"))
        assertNull(Routine.minutes("25:00"))
        assertNull(Routine.minutes("5pm"))
    }
}
