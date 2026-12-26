package dev.agentphone

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.LinearLayout
import dev.agentphone.Look.onPress
import dev.agentphone.Look.put
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Every routine in full, when it next runs, and a switch for each. New ones are made by asking. */
class RoutinesActivity : Activity() {
    private lateinit var store: Store
    private lateinit var column: LinearLayout

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        window.setDecorFitsSystemWindows(false)
        column = Look.column(this)
        setContentView(Look.page(this, "Routines", column, ::finish))
        refresh()
        for (i in 0 until column.childCount) Look.arrive(column.getChildAt(i), i)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(value: Number) = Look.dp(this, value)

    private fun refresh() {
        column.removeAllViews()
        val routines = store.routines()
        column.put(Look.body(this, if (routines.isEmpty()) "Things it does without being asked each time. Tell it what you want and when." else "Tap one to see more or delete it. To add another, just ask."), 14)
        if (routines.isNotEmpty()) {
            column.put(
                Look.column(this) {
                    background = Look.glass(context, 24)
                    clipToOutline = true
                    addView(Look.toggle(context, "Pause all routines", store.routinesPaused) { store.routinesPaused = it; Routines.schedule(context); column.post(::refresh) })
                },
                24,
            )
        }
        if (routines.isNotEmpty() && !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            column.put(hint("Let it work while the phone sleeps", "Without this, Android can make routines late or cut off their connection.") { stayAwake() }, 12)
        }
        for (routine in routines) column.put(card(routine), 12)
        column.put(Look.text(this, "Try saying", 14f, 550, Look.MUTED).apply { setPadding(dp(4), 0, 0, 0) }, 34)
        for (say in EXAMPLES) column.put(hint(say, null) { use(say) }, 12)
        column.put(
            Look.body(this, "An automatic reply only goes to the one person you name, in words you approved, at most once every 12 hours. It stops after 30 days unless you switch it on again. Any other command waits for you to tap Do it."),
            26,
        )
    }

    private fun hint(title: String, detail: String?, onClick: () -> Unit) = Look.column(this) {
        background = Look.pressable(Look.glass(context, 24))
        setPadding(dp(18), dp(18), dp(18), dp(18))
        addView(Look.text(context, Look.sentence(title), 16.5f, 550).apply { setLineSpacing(0f, 1.18f) })
        if (detail != null) put(Look.body(context, detail), 6)
        onPress(onClick)
    }

    private fun card(routine: Routine) = Look.column(this) {
        val live = routine.live(ZonedDateTime.now())
        background = Look.pressable(Look.glass(context, 24))
        clipToOutline = true
        addView(Look.toggle(context, routine.whenText() + if (routine.kind == Routine.Kind.REPLY) ", ${Routine.clock(routine.from)} to ${Routine.clock(routine.until)}" else ", ${Routine.clock(routine.from)}", live) {
            Routines.switch(context, routine.id, it)
            column.post(::refresh)
        })
        addView(
            Look.column(context) {
                setPadding(dp(18), 0, dp(18), dp(18))
                addView(Look.text(context, action(routine), 17f, 540).apply { setLineSpacing(0f, 1.2f); alpha = if (live) 1f else 0.6f })
                put(Look.body(context, status(routine, live)), 8)
                onPress { edit(routine) }
            },
        )
    }

    private fun action(routine: Routine) = when (routine.kind) {
        Routine.Kind.CATCH_UP -> "Catch me up" + if (routine.aloud) ", out loud" else ""
        Routine.Kind.COMMAND -> "Offer to: ${routine.what}"
        Routine.Kind.REPLY -> "If ${routine.person} writes${if (routine.app.isEmpty()) "" else " on ${routine.app}"}, reply “${routine.what}”"
    }

    private fun status(routine: Routine, live: Boolean): String {
        val now = ZonedDateTime.now()
        val before = if (routine.last == 0L || routine.note.isEmpty()) null else "${routine.note}, ${day(routine.last, now)}"
        val ahead = when {
            store.routinesPaused -> "Paused"
            !live -> if (routine.on && routine.ends != 0L) "Ended after 30 days. Switch it on to renew it" else if (routine.over(now)) "Finished" else "Off"
            routine.kind == Routine.Kind.REPLY -> if (routine.ends == 0L) "Once" else "Until ${DATE.format(java.time.Instant.ofEpochMilli(routine.ends).atZone(now.zone))}"
            else -> routine.next(now)?.let { "Next: ${day(it.toInstant().toEpochMilli(), now)}" } ?: "Done"
        }
        return listOfNotNull(ahead, before).joinToString("\n")
    }

    private fun day(millis: Long, now: ZonedDateTime): String {
        val at = java.time.Instant.ofEpochMilli(millis).atZone(now.zone)
        val day = when (ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())) { 0L -> "today"; 1L -> "tomorrow"; -1L -> "yesterday"; else -> DATE.format(at) }
        return "$day at ${CLOCK.format(at)}"
    }

    private fun edit(routine: Routine) {
        val sheet = Sheet(this, action(routine), routine.describe())
        if (routine.kind == Routine.Kind.CATCH_UP) {
            sheet.body.addView(
                Look.column(this) {
                    setPadding(dp(6), 0, dp(8), 0)
                    addView(Look.toggle(context, "Read it out loud", routine.aloud) { on -> Routines.change(context, routine.id) { it.copy(aloud = on) }; refresh() })
                },
            )
            sheet.note("Out loud means anyone nearby can hear it, even if the phone is locked. It stays quiet during calls, on silent and in Do Not Disturb.", 0)
            sheet.button("Try it now", Look.Kind.SOLID) { Routines.tryNow(this, routine.id) }
        }
        sheet.button("Delete", Look.Kind.DANGER) { Routines.change(this, routine.id) { null }; refresh() }.button("Close").show()
    }

    private fun use(say: String) {
        startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_FILL).putExtra("say", say).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    @SuppressLint("BatteryLife")
    private fun stayAwake() = startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM")
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        val EXAMPLES = listOf(
            "Every weekday at {5pm}, catch me up",
            "On weekdays from {9 to 5}, if {Sam} messages, reply: {I'm working, I'll get back to you after 5}",
            "Every day at {10pm}, turn on {the dark theme}",
        )
    }
}
