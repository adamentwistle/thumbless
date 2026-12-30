package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Test

class TookTest {
    @Test fun `shows tenths up to ten seconds, then whole seconds, then minutes`() {
        val expected = mapOf(
            0L to "under a second", 49L to "under a second", 50L to "0.1 s", 659L to "0.7 s", 999L to "1.0 s", 6_240L to "6.2 s",
            9_949L to "9.9 s", 9_950L to "10 s", 27_400L to "27 s", 59_499L to "59 s", 59_500L to "1 min 0 s", 150_000L to "2 min 30 s",
        )
        expected.forEach { (ms, words) -> assertEquals("$ms ms", words, took(ms)) }
    }
}
