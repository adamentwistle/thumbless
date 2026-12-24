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
        // Already-showing messages are worth listing, but are not news.
        activeNotifications?.forEach { read(it, isNews = false) }
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onNotificationPosted(posted: StatusBarNotification) = read(posted, isNews = true)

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
        if (isNews) added.filter { !it.mine }.forEach(::alertIfWatched)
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
        PhoneService.instance?.replyArrived(message)
    }

    companion object {
        @Volatile var instance: MessageListener? = null
            private set

        val inbox = Inbox()
        private val replies = ConcurrentHashMap<String, Notification.Action>()
        private val watches = ConcurrentHashMap<String, Long>()

        /** Tells the user the next time [person] writes, within 12 hours. */
        fun watch(person: String): String {
            val listener = instance ?: throw ToolError("Reply alerts need notification access, which the user can turn on in the Agent Phone app.")
            val apps = listener.store.messageApps.map(listener::appName)
            if (apps.isEmpty()) throw ToolError("Reply alerts are not set up: the user has to pick which apps to read, under Messages in the Agent Phone app.")
            if (person.isBlank()) throw ToolError("Say whose reply to watch for.")
            watches[person.trim()] = System.currentTimeMillis() + 12 * 60 * 60_000L
            return "Watching ${apps.joinToString()}. If the chat is in any other app the alert will not come, so tell the user to pick that app."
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

        fun reply(messageId: Int, text: String): Message {
            val listener = instance ?: throw ToolError("Notification access is off on the phone.")
            if (text.isBlank()) throw ToolError("The reply is empty.")
            val message = inbox.find(messageId) ?: throw ToolError("There is no message $messageId. List the messages again.")
            val action = replies[message.chatKey]
                ?: throw ToolError("${message.app} gave no reply button for this chat. Use run_command to answer in the app itself.")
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
            return message
        }
    }
}
