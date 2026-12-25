package dev.agentphone

import org.junit.Assert.assertEquals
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

    @Test fun staysQuietOtherwise() {
        assertTrue(find("Turn on the dark theme at home").isEmpty())
        assertTrue(People.matches("Text Sam", emptyList()).isEmpty())
    }
}
