package dev.agentphone

/**
 * Decides which taps need the user's OK. This runs in code, not in the prompt, so text on
 * screen that tricks the model still can't make it send or buy something silently.
 */
object Safety {
    private val risky = Regex(
        "\\b(send|reply|post|publish|tweet|share now|pay|buy|purchase|order|checkout|check out|book|" +
            "subscribe|transfer|donate|delete|remove|erase|uninstall|reset|block|call|video call|voice call|" +
            "confirm|submit|install|sign out|log out|allow|grant)\\b",
        RegexOption.IGNORE_CASE,
    )

    // View ids are the only clue on icon buttons with no label, e.g. com.whatsapp:id/send.
    private val riskyId = Regex("(^|_)(send|pay|buy|delete|purchase|submit)(_|$)", RegexOption.IGNORE_CASE)

    fun isRisky(label: String, viewId: String?): Boolean {
        val id = viewId?.substringAfterLast('/') ?: ""
        // A long label is content (a message, an article), not the name of a button.
        return riskyId.containsMatchIn(id) || (label.length <= 40 && risky.containsMatchIn(label))
    }
}
