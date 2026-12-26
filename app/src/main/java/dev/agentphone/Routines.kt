package dev.agentphone

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.os.PowerManager
import android.util.Log
import java.time.ZonedDateTime
import kotlin.concurrent.thread

/**
 * Carries out routines. On its own it may only sum up messages into a notification, offer a command, or send
 * words the user approved in advance to the one person they named. No model has a say in what is sent.
 */
class Routines : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val id = intent.getIntExtra(ID, 0)
        when (intent.action) {
            DO -> {
                clear(app, id)
                val routine = Store(app).routines().firstOrNull { it.id == id } ?: return
                val agent = PhoneService.instance?.agent
                if (agent == null) tell(app, routine, "Phone control is off", "Turn it on in Thumbless to do this.")
                else if (!agent.startIfIdle(routine.what)) tell(app, routine, "Thumbless is busy", "Try again in a moment.", offer = true)
            }
            OFF -> {
                clear(app, id)
                change(app, id) { it.copy(on = false, note = "You turned it off") }
            }
            // The alarm itself, or the phone starting, the app updating or the clock changing.
            else -> runDue(app)
        }
    }

    companion object {
        private const val TAG = "AgentPhone"
        private const val CHANNEL = "routines"
        private const val ID = "id"
        private const val DUE = "dev.agentphone.DUE"
        private const val DO = "dev.agentphone.DO"
        private const val OFF = "dev.agentphone.OFF"

        private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

        /** Everything a routine does is reported in a notification, so without them there are no routines. */
        fun canTell(context: Context) = manager(context).areNotificationsEnabled()

        @Synchronized
        fun add(context: Context, make: (Int) -> Routine): Routine {
            val store = Store(context)
            val now = store.routines().filterNot { it.stale(ZonedDateTime.now()) }
            val routine = make((now.maxOfOrNull { it.id } ?: 0) + 1)
            store.saveRoutines(now + routine)
            schedule(context)
            return routine
        }

        /** [how] returns null to delete it. */
        @Synchronized
        fun change(context: Context, id: Int, how: (Routine) -> Routine?) {
            val store = Store(context)
            store.saveRoutines(store.routines().mapNotNull { if (it.id == id) how(it) else it })
            schedule(context)
        }

        /** Switching on starts afresh, including the 30 days a repeating reply lasts. */
        fun switch(context: Context, id: Int, on: Boolean) = change(context, id) {
            val now = ZonedDateTime.now()
            val millis = System.currentTimeMillis()
            if (!on) it.copy(on = false)
            else it.copy(
                on = true, since = millis, note = "",
                ends = if (it.kind == Routine.Kind.REPLY && it.days.isNotEmpty()) millis + Routine.LASTS else 0,
                date = if (it.days.isEmpty()) Routine.dateFor(it.from, it.until, now) else it.date,
            )
        }

        fun schedule(context: Context) {
            val store = Store(context)
            val alarms = context.getSystemService(AlarmManager::class.java)
            val intent = PendingIntent.getBroadcast(context, 0, Intent(context, Routines::class.java).setAction(DUE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val now = ZonedDateTime.now()
            val next = if (store.routinesPaused) null else store.routines().mapNotNull { it.next(now) }.minOrNull()
            if (next == null) return alarms.cancel(intent)
            val at = next.toInstant().toEpochMilli()
            if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }

        private fun runDue(context: Context) {
            val due = claim(context)
            schedule(context)
            for (routine in due) {
                Log.i(TAG, "routine ${routine.id} due: ${routine.kind}")
                when (routine.kind) {
                    Routine.Kind.CATCH_UP -> catchUp(context, routine)
                    Routine.Kind.COMMAND -> tell(context, routine, routine.what, "Your routine for ${Routine.clock(routine.from)}. It asks before sending anything, as usual.", offer = true, note = "Offered")
                    Routine.Kind.REPLY -> {}
                }
            }
        }

        /** Marked as done before it is done, so nothing can happen twice. */
        @Synchronized
        private fun claim(context: Context): List<Routine> {
            val store = Store(context)
            if (store.routinesPaused) return emptyList()
            val now = ZonedDateTime.now()
            val due = store.routines().filter { it.due(now) }
            if (due.isNotEmpty()) store.saveRoutines(store.routines().map { if (it in due) it.copy(last = System.currentTimeMillis()) else it })
            return due
        }

        /** For the user to try one now, from the list. */
        fun tryNow(context: Context, id: Int) {
            val routine = Store(context).routines().firstOrNull { it.id == id } ?: return
            if (routine.kind == Routine.Kind.CATCH_UP) catchUp(context.applicationContext, routine)
        }

        private fun catchUp(context: Context, routine: Routine) {
            val lock = context.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "thumbless:routine")
            lock.acquire(4 * 60_000L)
            thread(name = "routine") {
                try {
                    val text = Digest(context).run()
                    tell(context, routine, "While you were away", text, note = "Caught you up")
                    if (routine.aloud && mayTalk(context)) PhoneService.instance?.overlay?.speak(text, always = true)
                } catch (e: Exception) {
                    Log.w(TAG, "Catch-up routine failed", e)
                    tell(context, routine, "Couldn't catch you up", if (e is ToolError || e is BrainError) e.message!! else "Something went wrong. Open Thumbless and ask what you missed.")
                } finally {
                    lock.release()
                }
            }
        }

        /** Not during a call, nor when the user has asked for quiet. */
        private fun mayTalk(context: Context) = context.getSystemService(AudioManager::class.java).let { it.mode == AudioManager.MODE_NORMAL && it.ringerMode == AudioManager.RINGER_MODE_NORMAL } &&
            manager(context).currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL

        /** A new message in a chat with one person. */
        fun wrote(context: Context, message: Message) {
            val routine = claimReply(context, message) ?: return
            thread(name = "reply") {
                try {
                    MessageListener.reply(message.id, routine.what, automatic = true)
                    Log.i(TAG, "routine ${routine.id} replied")
                    tell(context, routine, "Replied to ${message.chat} for you", "“${routine.what}”", off = true)
                } catch (e: ToolError) {
                    tell(context, routine, "Couldn't reply to ${message.chat}", e.message!!, off = true)
                }
            }
        }

        @Synchronized
        private fun claimReply(context: Context, message: Message): Routine? {
            val store = Store(context)
            // An old message shown again is not news, and someone already chatting doesn't need answering for.
            if (store.routinesPaused || !canTell(context) || System.currentTimeMillis() - message.time > 5 * 60_000 || MessageListener.inbox.chatting(message)) return null
            val now = ZonedDateTime.now()
            val routine = store.routines().firstOrNull { it.mayReply(now) && fits(it, message) } ?: return null
            // One rest period for each person, even if two routines name them.
            if (store.routines().any { it.kind == Routine.Kind.REPLY && it.last != 0L && System.currentTimeMillis() - it.last < Routine.REST && fits(it, message) }) return null
            store.saveRoutines(store.routines().map { if (it.id == routine.id) it.copy(last = System.currentTimeMillis()) else it })
            return routine
        }

        /** The whole name, never part of one. */
        fun fits(routine: Routine, message: Message) = message.chat.trim().equals(routine.person, ignoreCase = true) &&
            message.sender.trim().equals(routine.person, ignoreCase = true) && (routine.app.isEmpty() || message.app.equals(routine.app, ignoreCase = true))

        private fun clear(context: Context, id: Int) = manager(context).cancel(100 + id)

        private fun tell(context: Context, routine: Routine, title: String, text: String, offer: Boolean = false, off: Boolean = false, note: String = title) {
            val manager = manager(context)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Routines", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "What your routines did, or want to do" })
            fun action(label: String, action: String, unlock: Boolean) = Notification.Action.Builder(
                null as Icon?, label,
                PendingIntent.getBroadcast(context, routine.id, Intent(context, Routines::class.java).setAction(action).putExtra(ID, routine.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            ).setAuthenticationRequired(unlock).build()
            // Tapping an offer puts the command in the box, ready to send.
            val home = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (offer) home.setAction(MainActivity.ACTION_FILL).putExtra("say", routine.what)
            val open = PendingIntent.getActivity(context, routine.id, home, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(
                100 + routine.id,
                Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_hand_small).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                    .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setPublicVersion(Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_hand_small).setContentTitle("Thumbless routine").build())
                    .apply {
                        if (offer) addAction(action("Do it", DO, unlock = true))
                        if (off) addAction(action("Turn this off", OFF, unlock = false))
                    }.build(),
            )
            change(context, routine.id) { it.copy(note = note) }
        }
    }
}

/** A summary made without the user there: one question to the model, which gets no tools but the one to answer with. */
class Digest(private val context: Context) {
    fun run(): String {
        val store = Store(context)
        if (!store.catchUp) throw ToolError("Catch me up is switched off in Settings.")
        val key = store.apiKey ?: throw ToolError("Add an AI connection in Thumbless first.")
        // Android may have only just started the app for this.
        for (wait in 1..20) if (MessageListener.instance == null) Thread.sleep(500)
        MessageListener.reading()
        val chats = MessageListener.inbox.gather(null, MessageListener::canReply)
        if (chats.isEmpty()) return "Nothing new."
        val summary = ask(store, key, chats)
        MessageListener.inbox.markTold(chats.flatMap { chat -> chat.messages.map { it.id } })
        PhoneService.instance?.agent?.add(Agent.Exchange("Catch me up", summary.say, items = summary.items))
        return summary.say
    }

    private fun ask(store: Store, key: String, chats: List<CatchUp.Chat>): CatchUp.Summary {
        val turn = Turn.User(listOf("<messages>\n${CatchUp.describe(chats)}\n</messages>", "Sum these up with sum_up. The user will read it in a notification, so don't end with a question."))
        var tries = 0
        while (true) {
            try {
                Brain.open(store.provider, store.server, key, store.model).use { brain ->
                    val reply = brain.next(Agent.CATCH_UP, listOf(Agent.SUM_UP), listOf(turn))
                    reply.calls.firstOrNull { it.name == "sum_up" }?.let { return CatchUp.summary(it.input, chats) }
                    return CatchUp.Summary(reply.text.trim().ifEmpty { throw BrainError("The model gave no answer.") }, emptyList())
                }
            } catch (e: BrainError) {
                // A phone that has just woken up may not have its connection back yet.
                if (++tries == 3) throw e
                Thread.sleep(15_000)
            }
        }
    }
}
