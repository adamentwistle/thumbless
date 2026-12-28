package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PeopleTest {
    private val names = listOf("Sam Lee", "Sam Jones", "Nadia Karim 🌹", "Home", "Mark at Work", "Casey Reed")
    private fun find(command: String) = People.matches(command, names)

    @Test fun showsEveryoneWhoFits() {
        assertEquals(mapOf("sam" to listOf("Sam Jones", "Sam Lee")), find("Text Sam on Messages saying hello"))
        assertEquals(mapOf("sam" to listOf("Sam Jones", "Sam Lee")), find("what's Sam's last message"))
    }

    @Test fun aFullNameSettlesIt() {
        assertEquals(listOf(listOf("Sam Lee")), find("Text Sam Lee hello").values.toList())
        assertEquals(mapOf("nadia" to listOf("Nadia Karim 🌹")), find("tell nadia I'll be home in 10"))
    }

    private fun number(contact: Long, digits: String, mobile: Boolean = false, preferred: Boolean = false) = People.Number(contact, digits, mobile, preferred)

    @Test fun picksTheNumberThatIsPlainlyMeant() {
        assertEquals("07700900123", People.one(listOf(number(1, "07700900123")), "Sam").digits)
        // The same number twice, saved two ways.
        assertEquals("+447700900123", People.one(listOf(number(1, "07700 900123"), number(1, "+447700900123")), "Sam").digits)
        assertEquals("07700900123", People.one(listOf(number(1, "02079460000"), number(1, "07700900123", mobile = true)), "Sam").digits)
        assertEquals("02079460000", People.one(listOf(number(1, "02079460000", preferred = true), number(1, "07700900123", mobile = true)), "Sam").digits)
    }

    @Test fun aNumberSavedTwiceKeepsItsMarks() {
        val found = listOf(number(1, "07700 900123", preferred = true), number(1, "+447700900123"), number(1, "07700900456", mobile = true))
        assertEquals("+447700900123", People.one(found, "Sam").digits)
    }

    @Test fun asksWhichNumberToCall() {
        val home = People.Number(1, "02079460000", mobile = false, preferred = false, kind = "Home")
        val mobile = People.Number(1, "07700900123", mobile = true, preferred = true, kind = "Mobile")
        assertEquals("02079460000", People.toCall(listOf(home, mobile), "Mum", "home").digits)
        assertEquals("02079460000", People.toCall(listOf(home), "Mum", "").digits)
        val second = People.Number(1, "07700900456", mobile = true, preferred = false, kind = "Mobile")
        assertEquals("07700900456", People.toCall(listOf(mobile, second), "Mum", "mobile ending 456").digits)
        assertThrows(ToolError::class.java) { People.toCall(listOf(mobile, second), "Mum", "mobile") }
        for (kind in listOf("", "work")) assertThrows(ToolError::class.java) { People.toCall(listOf(home, mobile), "Mum", kind) }
    }

    @Test fun neverGuessesWhoOrWhichNumber() {
        for (found in listOf(
            emptyList(),
            listOf(number(1, "07700900123"), number(2, "07700900456")),
            listOf(number(1, "07700900123", mobile = true), number(1, "07700900456", mobile = true)),
        )) assertThrows(ToolError::class.java) { People.one(found, "Sam") }
    }

    @Test fun staysQuietOtherwise() {
        assertTrue(find("Turn on the dark theme at home").isEmpty())
        assertTrue(People.matches("Text Sam", emptyList()).isEmpty())
    }
}
