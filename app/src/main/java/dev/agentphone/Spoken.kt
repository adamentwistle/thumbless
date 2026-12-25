package dev.agentphone

/** What the user said to a yes/no question. */
sealed interface Spoken {
    data object Yes : Spoken
    data object No : Spoken

    /** Neither: usually a change, such as "say half past instead". */
    data class Other(val words: String) : Spoken

    companion object {
        private val YES = setOf("yes", "yes please", "yeah", "yep", "yup", "sure", "ok", "okay", "go ahead", "do it", "yes do it", "send it", "yes send it", "send", "press it", "that's right", "yes that's right", "confirm", "go for it", "yes go ahead", "sounds good", "that's fine", "perfect")
        private val NO = setOf("no", "nope", "no thanks", "no thank you", "don't", "do not", "no don't", "don't send it", "don't do it", "no don't send it", "stop", "cancel", "never mind", "nevermind", "leave it", "forget it", "no stop", "no cancel", "wait", "not yet")

        /** Only a plain yes counts as yes. "Yes but change the time" must not send anything. */
        fun read(text: String): Spoken {
            val plain = text.lowercase().replace('’', '\'').replace(Regex("[^a-z' ]"), " ").trim().replace(Regex("\\s+"), " ").removeSuffix(" thumbless")
            return when {
                plain in YES -> Yes
                // "No, make it seven" is a change, but a couple of words starting with no can only mean stop.
                plain in NO || (plain.startsWith("no ") && plain.count { it == ' ' } == 1) -> No
                else -> Other(text.trim())
            }
        }
    }
}
