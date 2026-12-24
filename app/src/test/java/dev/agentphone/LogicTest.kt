package dev.agentphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    @Test fun sendButtonsNeedApproval() {
        assertTrue(Safety.isRisky("Send", null))
        assertTrue(Safety.isRisky("", "com.whatsapp:id/send"))
        assertTrue(Safety.isRisky("Pay now", null))
        assertTrue(Safety.isRisky("DELETE", null))
    }

    @Test fun ordinaryTapsDoNot() {
        assertFalse(Safety.isRisky("Copy link", null))
        assertFalse(Safety.isRisky("Share", null))
        assertFalse(Safety.isRisky("Sender settings", "com.app:id/sender_row"))
        assertFalse(Safety.isRisky("Amy | Can you send me the address when you get a minute please?", null))
    }

    private val apps = listOf(
        "WhatsApp Business" to "com.whatsapp.w4b",
        "WhatsApp" to "com.whatsapp",
        "Google Chrome" to "com.android.chrome",
    )

    @Test fun findsAppsByName() {
        assertEquals("com.whatsapp", AppMatcher.find("whatsapp", apps))
        assertEquals("com.whatsapp", AppMatcher.find("whats", apps))
        assertEquals("com.android.chrome", AppMatcher.find("Chrome", apps))
        assertNull(AppMatcher.find("Signal", apps))
        assertNull(AppMatcher.find("  ", apps))
    }
}
