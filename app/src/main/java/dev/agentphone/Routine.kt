package dev.agentphone

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Something to do later without being asked again.
 *
 * @property days ISO weekdays, 1 for Monday. Empty means once, on [date].
 * @property from Minutes after midnight: when it happens, or when a reply routine starts watching.
 * @property until When a reply routine stops watching. Earlier than [from] means the next morning.
 * @property what The command to offer, or the exact words to reply with.
 * @property since When it was last switched on. Nothing from before then counts.
 * @property last When it last did something.
 */
data class Routine(
    val id: Int, val kind: Kind, val days: Set<Int>, val date: Long, val from: Int, val until: Int = -1,
    val what: String = "", val person: String = "", val app: String = "",
    val on: Boolean = true, val aloud: Boolean = false, val since: Long = 0, val ends: Long = 0, val last: Long = 0, val note: String = "",
) {
    enum class Kind { CATCH_UP, COMMAND, REPLY }

    private fun on(day: LocalDate) = if (days.isEmpty()) day.toEpochDay() == date else day.dayOfWeek.value in days

    private fun at(day: LocalDate, minutes: Int, now: ZonedDateTime) = day.atTime(minutes / 60, minutes % 60).atZone(now.zone)

    fun live(now: ZonedDateTime) = on && (ends == 0L || now.toInstant().toEpochMilli() < ends) && !over(now)

    /** A one-off whose time has gone. */
    fun over(now: ZonedDateTime): Boolean {
        if (days.isNotEmpty()) return false
        if (kind != Kind.REPLY && last > since) return true
        val day = LocalDate.ofEpochDay(date)
        val end = if (kind == Kind.REPLY) windowEnd(day, now) else at(day, from, now).plusMinutes(LATE)
        return !now.isBefore(end)
    }

    /** A one-off from before yesterday, which nobody needs to see any more. */
    fun stale(now: ZonedDateTime) = days.isEmpty() && date < now.toLocalDate().toEpochDay() - 1

    private fun windowEnd(day: LocalDate, now: ZonedDateTime) = at(if (until > from) day else day.plusDays(1), until, now)

    /** When it next happens, for the kinds that go by the clock. */
    fun next(now: ZonedDateTime): ZonedDateTime? {
        if (kind == Kind.REPLY || !live(now)) return null
        val first = if (days.isEmpty()) LocalDate.ofEpochDay(date) else now.toLocalDate()
        return (0L..7L).map { first.plusDays(it) }.filter(::on).map { at(it, from, now) }.firstOrNull { it.isAfter(now) }
    }

    /** Whether its time has come and it hasn't been done yet. Too late, such as after the phone was off, and it is skipped. */
    fun due(now: ZonedDateTime): Boolean {
        if (kind == Kind.REPLY || !live(now)) return false
        val done = maxOf(since, last)
        return listOf(now.toLocalDate(), now.toLocalDate().minusDays(1)).filter(::on).map { at(it, from, now) }
            .any { !it.isAfter(now) && it.plusMinutes(LATE).isAfter(now) && it.toInstant().toEpochMilli() > done }
    }

    /** Whether a reply may go out now. */
    fun mayReply(now: ZonedDateTime): Boolean {
        if (kind != Kind.REPLY || !live(now)) return false
        if (last != 0L && now.toInstant().toEpochMilli() - last < REST) return false
        return listOf(now.toLocalDate(), now.toLocalDate().minusDays(1)).filter(::on)
            .any { !now.isBefore(at(it, from, now)) && now.isBefore(windowEnd(it, now)) }
    }

    /** The user's own words are in it, so it reads as a sentence they can check. */
    fun describe(): String {
        val hours = if (kind == Kind.REPLY) ", ${clock(from)} to ${clock(until)}" else " at ${clock(from)}"
        return when (kind) {
            Kind.CATCH_UP -> "${whenText()}$hours: catch me up"
            Kind.COMMAND -> "${whenText()}$hours: offer to “$what”"
            Kind.REPLY -> "${whenText()}$hours: if $person writes${if (app.isEmpty()) "" else " on $app"}, reply “$what”"
        }
    }

    fun whenText(): String = when (days) {
        emptySet<Int>() -> LocalDate.ofEpochDay(date).let { "${NAMES[it.dayOfWeek.value - 1]} ${it.dayOfMonth} ${it.month.name.lowercase().replaceFirstChar(Char::uppercase)}" }
        (1..7).toSet() -> "Every day"
        (1..5).toSet() -> "Every weekday"
        setOf(6, 7) -> "Every weekend"
        else -> "Every " + days.sorted().map { NAMES[it - 1] }.let { if (it.size == 1) it[0] else it.dropLast(1).joinToString() + " and " + it.last() }
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind.name).put("days", JSONArray(days.sorted())).put("date", date).put("from", from).put("until", until)
        .put("what", what).put("person", person).put("app", app).put("on", on).put("aloud", aloud).put("since", since).put("ends", ends).put("last", last).put("note", note)

    companion object {
        /** How late something may still happen, in minutes. */
        private const val LATE = 30L

        /** The least time between two automatic replies to one person. */
        const val REST = 12 * 60 * 60_000L

        /** How long a repeating reply lasts before the user has to switch it on again. */
        const val LASTS = 30 * 24 * 60 * 60_000L

        const val MOST = 12
        const val MOST_REPLIES = 3

        val DAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        private val NAMES = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

        fun clock(minutes: Int) = "%02d:%02d".format(minutes / 60, minutes % 60)

        /** "17:00" as minutes, or null if it isn't a time. */
        fun minutes(text: String): Int? {
            val (hours, minutes) = Regex("(\\d{1,2}):(\\d{2})").matchEntire(text.trim())?.destructured ?: return null
            return if (hours.toInt() < 24 && minutes.toInt() < 60) hours.toInt() * 60 + minutes.toInt() else null
        }

        /** The day a one-off belongs to: today if its time is still to come, otherwise tomorrow. */
        fun dateFor(from: Int, until: Int, now: ZonedDateTime): Long {
            val minute = now.hour * 60 + now.minute
            val today = if (until < 0) minute < from else until <= from || minute < until
            return now.toLocalDate().toEpochDay() + if (today) 0 else 1
        }

        fun from(json: JSONObject) = Routine(
            json.getInt("id"), Kind.valueOf(json.getString("kind")), json.getJSONArray("days").let { list -> List(list.length()) { list.getInt(it) }.toSet() },
            json.getLong("date"), json.getInt("from"), json.getInt("until"), json.getString("what"), json.getString("person"), json.getString("app"),
            json.getBoolean("on"), json.getBoolean("aloud"), json.getLong("since"), json.getLong("ends"), json.getLong("last"), json.getString("note"),
        )
    }
}
