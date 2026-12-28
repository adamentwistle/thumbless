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

    @Test fun knowsWhetherAMessageLanded() {
        val said = "I'm running late"
        val bubble = "$said (You said  $said 11:32 PM .)"
        assertTrue(Sent.landed(said, "", listOf("Sam Lee", bubble), before = 0))
        assertTrue(Sent.landed(said, "", listOf(bubble, bubble), before = 1))
        assertFalse("that one was there before", Sent.landed(said, "", listOf(bubble), before = 1))
        assertFalse("still in the box", Sent.landed(said, said, listOf(said), before = 0))
        assertFalse("nowhere", Sent.landed(said, "", listOf("Sam Lee"), before = 0))
        assertFalse("on its way", Sent.landed(said, "", listOf("$said (Sending outgoing message)"), before = 0))
        assertFalse("waiting", Sent.landed(said, "", listOf(said, "Pending"), before = 0))
        assertFalse("went wrong", Sent.landed(said, "", listOf(said, "Not sent. Tap to retry"), before = 0))
        assertTrue("its own words don't count against it", Sent.landed("The payment failed again", "", listOf("The payment failed again"), before = 0))
    }

    @Test fun turningSomethingDownIsSafe() {
        assertFalse(Safety.isRisky("Don’t allow", null))
        assertFalse(Safety.isRisky("Deny", null))
        assertTrue(Safety.isRisky("Allow", null))
        assertTrue(Safety.isRisky("Cancel order", null))
    }

    @Test fun anAddressBarIsNotSomethingTyped() {
        assertTrue(Safety.addressBar("com.android.chrome:id/url_bar"))
        assertTrue(Safety.addressBar("com.sec.android.app.sbrowser:id/location_bar_edit_text"))
        assertFalse(Safety.addressBar("com.whatsapp:id/entry"))
        assertFalse(Safety.addressBar("com.shop:id/delivery_address"))
        assertFalse(Safety.addressBar("url")) // A field in a web page.
        assertFalse(Safety.addressBar("com.shop:id/url_bar"))
        assertFalse(Safety.addressBar(null))
    }

    @Test fun onlyAWholeLinkToTheSamePageCounts() {
        assertTrue(Links.whole("https://www.bbc.co.uk/news/articles/c1", "bbc.co.uk/news/articles/c1"))
        assertTrue(Links.whole("https://example.com/", "example.com"))
        assertFalse(Links.whole("example.com", "example.com"))
        assertFalse(Links.whole("https://evil.test/example.com", "example.com"))
        assertFalse(Links.whole("Search or type web address", "example.com"))
        assertFalse(Links.whole("https://example.com/ and more", "example.com"))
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
