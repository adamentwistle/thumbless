package dev.agentphone

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ConcurrentHashMap

/** Reads messages from the notifications of apps the user picked, and answers with their Reply button. */
class MessageListener : NotificationListenerService() {
    private lateinit var store: Store

    override fun onListenerConnected() {
        store = Store(this)
        instance = this
        if (since == 0L) since = System.currentTimeMillis()
        // Already-showing messages are worth listing, but are not news.
        activeNotifications?.forEach { read(it, isNews = false) }
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onNotificationPosted(posted: StatusBarNotification) = read(posted, isNews = true)

    /** Opened, swiped away, or read on another device: either way the user knows about it. */
    override fun onNotificationRemoved(removed: StatusBarNotification, ranking: RankingMap, reason: Int) {
        val byApp = reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL
        if (reason in HANDLED && !(byApp && inbox.justAnswered(removed.key))) inbox.markSeen(removed.key)
    }

    private fun read(posted: StatusBarNotification, isNews: Boolean) {
        if (posted.packageName !in store.messageApps) return
        val notification = posted.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = notification.extras
        val reply = notification.actions.orEmpty().firstOrNull { action ->
            action.remoteInputs.orEmpty().any { it.allowFreeFormInput }
        }
        if (reply != null) replies[posted.key] = reply

        val app = appName(posted.packageName)
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val chat = extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.ifEmpty { null } ?: title
        val bundles = extras.getParcelableArray(Notification.EXTRA_MESSAGES, android.os.Parcelable::class.java)
        val self = extras.getParcelable(Notification.EXTRA_MESSAGING_PERSON, android.app.Person::class.java)?.name?.toString()
        val added = if (bundles != null) {
            Notification.MessagingStyle.Message.getMessagesFromBundleArray(bundles).mapNotNull { message ->
                val sender = message.senderPerson?.name?.toString()
                val mine = sender == null || (self != null && sender == self)
                val text = message.text?.toString().orEmpty().ifEmpty { "(picture or file)" }
                inbox.add(posted.key, app, chat, if (mine) "you" else sender!!, text, message.timestamp, mine)
            }
        } else if (reply != null) {
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
            if (text.isEmpty()) emptyList()
            else listOfNotNull(inbox.add(posted.key, app, chat, title, text, notification.`when`, mine = false))
        } else {
            emptyList() // Something like "Checking for new messages": not a message.
        }
        if (!isNews) return
        val news = added.filter { !it.mine }
        news.forEach(::alertIfWatched)
        val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) || chat != title
        if (!group) news.lastOrNull()?.takeIf { it.sender == chat }?.let { Routines.wrote(applicationContext, it) }
    }

    private fun appName(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
        pkg
    }

    private fun alertIfWatched(message: Message) {
        val now = System.currentTimeMillis()
        watches.entries.removeIf { it.value < now }
        val person = watches.keys.firstOrNull { Inbox.isFrom(message, it) } ?: return
        watches.remove(person)
        lastAlert = message.id
        PhoneService.instance?.replyArrived(message)
    }

    companion object {
        @Volatile var instance: MessageListener? = null
            private set

        val inbox = Inbox()

        /** When it began keeping messages. Before that it only knows what was still in the notifications. */
        @Volatile var since = 0L
            private set

        private val HANDLED = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL, REASON_APP_CANCEL, REASON_APP_CANCEL_ALL, REASON_GROUP_SUMMARY_CANCELED)

        fun canReply(chatKey: String) = replies.containsKey(chatKey)

        /** The apps being read, by name, or an explanation of what is missing. */
        fun reading(): List<String> {
            val listener = instance ?: throw ToolError("Reading messages needs notification access. The user can turn it on in Thumbless, under Settings > Messages and reply alerts.")
            return listener.store.messageApps.map(listener::appName).ifEmpty {
                throw ToolError("No messaging apps are picked yet. The user can pick them in Thumbless, under Settings > Messages and reply alerts.")
            }
        }

        private val replies = ConcurrentHashMap<String, Notification.Action>()
        private val watches = ConcurrentHashMap<String, Long>()

        /** Tells the user the next time [person] writes, within 12 hours. */
        fun watch(person: String): String {
            val listener = instance ?: throw ToolError("Reply alerts need notification access, which the user can turn on in Thumbless.")
            val apps = listener.store.messageApps.map(listener::appName)
            if (apps.isEmpty()) throw ToolError("Reply alerts are not set up: the user has to pick which apps to read, under Messages in Thumbless.")
            if (person.isBlank()) throw ToolError("Say whose reply to watch for.")
            watches[person.trim()] = System.currentTimeMillis() + 12 * 60 * 60_000L
            return "Watching ${apps.joinToString()}. If the chat is in any other app the alert will not come, so tell the user to pick that app."
        }

        /** The newest message that can still be answered, by chat. */
        private fun answerable(): List<Message> = inbox.after(0, 200).filter { !it.mine && replies.containsKey(it.chatKey) }
            .groupBy { it.chatKey }.values.map { it.last() }

        /** Chats the command could mean that can be answered without opening their app. Names only, never what was said. */
        fun hint(command: String): String? {
            if (instance == null) return null
            val chats = answerable().ifEmpty { return null }
            val named = People.matches(command, chats.flatMap { listOf(it.chat, it.sender) }.distinct()).values.flatten().toSet()
            val found = chats.filter { it.chat in named || it.sender in named || it.id == lastAlert }.ifEmpty { return null }
            return "Chats you can answer directly with reply_message: " + found.joinToString("; ") { "${it.chat} (${it.app})" }
        }

        /** The message the user was last told about, so "tell them yes" works. */
        @Volatile private var lastAlert = 0

        fun latestFrom(person: String): Message {
            if (instance == null) throw ToolError("Notification access is off on the phone. Open the app instead.")
            val chats = answerable()
            val exact = chats.filter { it.chat.equals(person.trim(), ignoreCase = true) }
            val found = exact.ifEmpty { chats.filter { Inbox.isFrom(it, person) } }
            if (found.isEmpty()) throw ToolError("No recent message from $person can be answered directly. Open the app instead.")
            if (found.size > 1) throw ToolError("More than one chat fits $person: ${found.joinToString { "${it.chat} (${it.app})" }}. Ask which one, or open the app.")
            return found.single()
        }

        /** The user changed which apps may be read. Alerts already waiting stay. */
        fun appsChanged() {
            val listener = instance ?: return
            val allowed = listener.store.messageApps
            replies.keys.removeIf { packageOf(it) !in allowed }
            inbox.removeIf { packageOf(it.chatKey) !in allowed }
            listener.activeNotifications?.forEach { listener.read(it, isNews = false) }
        }

        // Notification keys look like "0|com.whatsapp|1|tag|10234".
        private fun packageOf(key: String) = key.split("|").getOrElse(1) { "" }

        /** [automatic] leaves the message unseen, because the user still hasn't read it. */
        fun reply(messageId: Int, text: String, automatic: Boolean = false): Message {
            val listener = instance ?: throw ToolError("Notification access is off on the phone.")
            if (text.isBlank()) throw ToolError("The reply is empty.")
            val message = inbox.find(messageId) ?: throw ToolError("There is no message $messageId. List the messages again.")
            val action = replies[message.chatKey]
                ?: throw ToolError("${message.app} gave no reply button for this chat. Use run_command to answer in the app itself.")
            if (automatic) inbox.markAutomatic(message.chatKey, text)
            val fill = Intent()
            val values = Bundle()
            action.remoteInputs.forEach { if (it.allowFreeFormInput) values.putCharSequence(it.resultKey, text) }
            RemoteInput.addResultsToIntent(action.remoteInputs, fill, values)
            try {
                action.actionIntent.send(listener, 0, fill)
            } catch (e: PendingIntent.CanceledException) {
                replies.remove(message.chatKey)
                throw ToolError("That notification has expired. Use run_command to answer in the app itself.")
            }
            if (!automatic) inbox.markSeen(message.chatKey)
            return message
        }
    }
}
