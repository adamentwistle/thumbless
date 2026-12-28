package dev.agentphone

/**
 * Decides which taps need the user's OK. This runs in code, not in the prompt, so text on
 * screen that tricks the model still can't make it send or buy something silently.
 */
object Safety {
    private val risky = Regex(
        "\\b(send|reply|post|publish|tweet|share now|pay|buy|purchase|order|checkout|check out|book|" +
            "subscribe|transfer|donate|delete|remove|erase|uninstall|reset|block|call|dial|video call|voice call|" +
            "confirm|submit|install|sign out|log out|allow|grant)\\b",
        RegexOption.IGNORE_CASE,
    )

    // View ids are the only clue on icon buttons with no label, e.g. com.whatsapp:id/send.
    private val riskyId = Regex("(^|_)(send|pay|buy|delete|purchase|submit)(_|$)", RegexOption.IGNORE_CASE)

    // A browser's address bar is always full, and nothing in it gets sent to anyone. Only those known by their exact
    // names, since a field in a page or another app can call itself anything.
    private val addressBars = setOf(
        "com.android.chrome:id/url_bar", "com.chrome.beta:id/url_bar", "com.brave.browser:id/url_bar", "com.microsoft.emmx:id/url_bar", "com.vivaldi.browser:id/url_bar",
        "com.sec.android.app.sbrowser:id/location_bar_edit_text", "com.opera.browser:id/url_field", "com.duckduckgo.mobile.android:id/omnibarTextInput",
        "org.mozilla.firefox:id/mozac_browser_toolbar_url_view", "org.mozilla.firefox:id/mozac_browser_toolbar_edit_url_view",
    )

    fun addressBar(viewId: String?) = viewId in addressBars

    /** Buttons that sit beside a text box without sending what is in it. */
    private val harmless = Regex("\\b(clear|close|cancel|back|search|emoji|emoticon|emotive|sticker|gif|attach|gallery|camera|shortcuts|expand|collapse|language|voice search)\\b", RegexOption.IGNORE_CASE)

    /**
     * Whether a button is next to a text box that has something in it, on the side where Send goes. Its name can't be
     * trusted: Google Messages turns "record a voice message" into Send as you type, and is slow to say so.
     */
    fun sitsWhereSendDoes(label: String, button: Box, filledFields: List<Box>): Boolean {
        if (button.size == 0L || harmless.containsMatchIn(label)) return false
        return filledFields.any { field ->
            val middle = (button.top + button.bottom) / 2
            val near = field.height + button.height
            middle in (field.top - button.height / 2)..(field.bottom + near) && button.left >= (field.left + field.right) / 2 &&
                button.width <= field.width && button.width < button.height * 5
        }
    }

    /** Turning something down changes nothing. Only whole names, so “Cancel subscription” isn't one. */
    private val refusing = Regex("(don['’]?t allow|deny|cancel|not now|no,? thanks|dismiss|close)", RegexOption.IGNORE_CASE)

    fun isRisky(label: String, viewId: String?): Boolean {
        if (refusing.matches(label.trim())) return false
        val id = viewId?.substringAfterLast('/') ?: ""
        // A long label is content (a message, an article), not the name of a button.
        return riskyId.containsMatchIn(id) || (label.length <= 40 && risky.containsMatchIn(label))
    }
}
