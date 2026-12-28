package dev.agentphone

/**
 * Commands so plain that no model is needed to understand them, such as "turn on the torch". The whole sentence has to
 * fit, word for word. Anything more, less or different is null, and goes to the model as before.
 */
sealed interface Plain {
    data class Torch(val on: Boolean) : Plain
    data class Timer(val seconds: Int) : Plain
    /** [level] is what [Direct.level] takes: a percentage, up, down or mute. */
    data class Volume(val level: String) : Plain
    /** play, pause, next or previous. */
    data class Media(val key: String) : Plain
    /** One of the phone's own switches, by its page in [Direct.PAGES]. */
    data class Switch(val page: String, val on: Boolean) : Plain
    /** [name] is only a guess until it turns out to be exactly what one installed app is called. */
    data class App(val name: String) : Plain
    data object Screenshot : Plain
    data object Home : Plain
    data object Battery : Plain

    companion object {
        private val SMALL = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split(" ")
        private val TENS = mapOf("twenty" to 20, "thirty" to 30, "forty" to 40, "fifty" to 50, "sixty" to 60, "seventy" to 70, "eighty" to 80, "ninety" to 90)

        private val SWITCHES = mapOf(
            "wifi" to "wifi", "bluetooth" to "bluetooth", "airplane mode" to "airplane_mode", "aeroplane mode" to "airplane_mode", "flight mode" to "airplane_mode",
            "dark theme" to "dark_theme", "dark mode" to "dark_theme", "night light" to "night_light", "do not disturb" to "do_not_disturb",
            "battery saver" to "battery_saver", "location" to "location",
        )

        /** What a switch is called when saying how it is now. */
        fun nameOf(page: String) = when (page) { "wifi" -> "Wi-Fi"; else -> page.replace('_', ' ').replaceFirstChar(Char::uppercase) }

        /** The same words however they were typed or heard. Also used on the names of apps, to compare them. */
        fun words(text: String) = text.lowercase().replace('’', '\'').replace(Regex("\\bwi[- ]fi\\b"), "wifi").replace(Regex("(?<=\\d) ?%"), " percent").replace(Regex("\\bper cent\\b"), "percent")
            .replace(Regex("[,!?]|\\.(?=\\s|$)"), " ").replace(Regex("\\s+"), " ").trim()

        private val BEFORE = Regex("^((please|can you|could you|would you|will you) )+")
        private val AFTER = Regex("( (please|for me|now|thanks|thank you))+$")

        fun read(command: String): Plain? {
            val said = words(command).replace(BEFORE, "").replace(AFTER, "")
            return turned(said) ?: timer(said) ?: volume(said) ?: when {
                Regex("pause( (the |my )?(music|song|video|podcast|playback))?").matches(said) -> Media("pause")
                Regex("(resume|unpause|play)( (the |my )?(music|song|video|podcast|playback))|resume|unpause|play").matches(said) -> Media("play")
                Regex("((play |go to |skip to )?(the )?next|skip( (this|the))?) (song|track)|skip").matches(said) -> Media("next")
                Regex("(play |go to |go back to )?(the )?previous (song|track)").matches(said) -> Media("previous")
                Regex("(take|grab) a screenshot").matches(said) -> Screenshot
                Regex("go (to (the |my )?)?home( ?screen)?").matches(said) -> Home
                Regex("(how much (battery|charge) (do i have|is|have i got)( left)?|what('s| is) (my|the) battery( level| percentage)?|how('s| is) my battery|battery level)").matches(said) -> Battery
                else -> Regex("(open|launch)( up)? (.{2,40})").matchEntire(said)?.let { App(it.groupValues[3]) }
            }
        }

        /** "Turn on the torch", "switch dark mode off", "torch off". */
        private fun turned(said: String): Plain? {
            val first = Regex("(turn|switch|put) (on|off) (?:the |my )?(.+)").matchEntire(said)?.groupValues?.let { it[2] to it[3] }
            val (way, what) = first ?: Regex("(?:(?:turn|switch|put) )?(?:the |my )?(.+) (on|off)").matchEntire(said)?.groupValues?.let { it[2] to it[1] } ?: return null
            val on = way == "on"
            if (what in setOf("torch", "flashlight", "flash light")) return Torch(on)
            return SWITCHES[what]?.let { Switch(it, on) }
        }

        private fun volume(said: String): Plain? {
            val word = "(?:the |my )?(?:media )?volume"
            Regex("(?:turn |put )?$word (up|down)|(?:turn|put) (up|down) $word").matchEntire(said)?.let { return Volume(it.groupValues.drop(1).first(String::isNotEmpty)) }
            if (Regex("mute $word").matches(said)) return Volume("mute")
            val percent = Regex("(?:(?:set|turn|put|change) )?$word (?:up |down )?(?:to |at )?(.+?)( percent)?").matchEntire(said)?.let { number(it.groupValues[1]) }
            return percent?.takeIf { it in 0..100 }?.let { Volume("$it") }
        }

        private fun timer(said: String): Plain? {
            val length = Regex("(?:(?:set|start) )?(?:me )?(?:a |an )?timer (?:for |of )?(.+)").matchEntire(said)?.groupValues?.get(1)
                ?: Regex("(?:set|start) (?:me )?(?:a |an )?(.+) timer").matchEntire(said)?.groupValues?.get(1) ?: return null
            return seconds(length)?.takeIf { it in 1..86_400 }?.let(::Timer)
        }

        /** How long "1 hour and 20 minutes" or "half an hour" is, or null if any of it is something else. */
        fun seconds(length: String): Int? {
            when (length) {
                "half an hour", "half hour" -> return 1800
                "an hour and a half", "one and a half hours", "hour and a half" -> return 5400
                "a minute and a half" -> return 90
            }
            var left = length.replace('-', ' ')
            var total = 0
            var last = Int.MAX_VALUE
            while (left.isNotEmpty()) {
                val part = Regex("^(.+?) ?(hour|hr|minute|min|second|sec)s?(?: (?:and )?|$)").find(left) ?: return null
                val unit = when (part.groupValues[2]) { "hour", "hr" -> 3600; "minute", "min" -> 60; else -> 1 }
                val count = if (part.groupValues[1] in setOf("a", "an")) 1 else number(part.groupValues[1]) ?: return null
                // "Five minutes and ten minutes" is not one length of time.
                if (unit >= last || count > 1440 * 60) return null
                last = unit
                total += count * unit
                left = left.substring(part.range.last + 1)
            }
            return total.takeIf { it > 0 }
        }

        /** A whole number in digits or in words, up to 99 in words. */
        private fun number(text: String): Int? {
            if (Regex("\\d{1,5}").matches(text)) return text.toInt()
            if (text == "a hundred" || text == "one hundred") return 100
            SMALL.indexOf(text).let { if (it >= 0) return it }
            TENS[text]?.let { return it }
            val parts = text.split(' ', '-')
            val ones = SMALL.indexOf(parts.getOrNull(1).orEmpty())
            return if (parts.size == 2 && ones in 1..9) TENS[parts[0]]?.plus(ones) else null
        }

        /** 5400 as "1 hour 30 minute", to go in front of "timer". */
        fun length(seconds: Int): String = listOf(seconds / 3600 to "hour", seconds / 60 % 60 to "minute", seconds % 60 to "second")
            .filter { it.first > 0 }.joinToString(" ") { "${it.first} ${it.second}" }
    }
}

/** What to say to put things back as they were. Each is a command that [Plain.read] understands. */
object Undo {
    fun torch(on: Boolean) = "Turn ${if (on) "off" else "on"} the torch"
    fun switch(page: String, on: Boolean) = "Turn ${if (on) "off" else "on"} ${Plain.nameOf(page).let { if (it == "Wi-Fi" || it == "Bluetooth") it else it.lowercase() }}"
    fun volume(step: Int, most: Int) = "Set the volume to ${Math.round(step * 100f / most)}%"
}
