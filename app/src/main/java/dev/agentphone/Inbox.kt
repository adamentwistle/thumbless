package dev.agentphone

/** One message seen in a notification. [chatKey] identifies the chat it can be replied to in. */
data class Message(
    val id: Int, val chatKey: String, val app: String, val chat: String,
    val sender: String, val text: String, val time: Long, val mine: Boolean,
)

/** Recent messages from the apps the user picked. Held in memory only, never written to storage. */
class Inbox {
    private val lock = Object()
    private val messages = ArrayDeque<Message>()
    private var nextId = 1

    /** Notifications repeat earlier messages every time they update, so repeats are dropped. */
    fun add(chatKey: String, app: String, chat: String, sender: String, text: String, time: Long, mine: Boolean): Message? =
        synchronized(lock) {
            messages.firstOrNull { it.chatKey == chatKey && it.text == text && it.mine == mine && it.time == time }?.let {
                seen -= it.id // It is in a notification again, so the app still counts it as unread.
                return null
            }
            val message = Message(nextId++, chatKey, app, chat, if (mine && automatic[chatKey]?.first == text) CatchUp.AUTOMATIC else sender, text, time, mine)
            messages.addLast(message)
            if (messages.size > 200) messages.removeFirst().let { seen -= it.id; told -= it.id }
            lock.notifyAll()
            message
        }

    /** Messages the user has opened, cleared or answered. */
    private val seen = mutableSetOf<Int>()

    /** Messages already included in a summary. */
    private val told = mutableSetOf<Int>()

    /** The last thing a routine wrote in each chat, and when. */
    private val automatic = mutableMapOf<String, Pair<String, Long>>()

    fun markAutomatic(chatKey: String, text: String) = synchronized(lock) { automatic[chatKey] = text to System.currentTimeMillis() }

    /** Apps often take the notification away once it has been replied to, which here doesn't mean the user saw it. */
    fun justAnswered(chatKey: String) = synchronized(lock) { System.currentTimeMillis() - (automatic[chatKey]?.second ?: 0) < 60_000 }

    /** Whether the user has written in that chat in the last ten minutes. */
    fun chatting(message: Message) = synchronized(lock) { messages.any { it.chatKey == message.chatKey && it.mine && it.sender != CatchUp.AUTOMATIC && message.time - it.time < 10 * 60_000 } }

    fun markSeen(chatKey: String) = synchronized(lock) { messages.forEach { if (it.chatKey == chatKey) seen += it.id } }

    fun markTold(ids: Collection<Int>) = synchronized(lock) { told += ids }

    fun missed(): List<Message> = synchronized(lock) { CatchUp.missed(messages.toList(), seen) }

    fun gather(person: String?, canReply: (String) -> Boolean) = synchronized(lock) { CatchUp.gather(messages.toList(), seen, told, person, canReply) }

    /** Whether someone has written in that chat since [message]. */
    fun movedOn(message: Message) = synchronized(lock) { messages.any { it.chatKey == message.chatKey && !it.mine && it.id > message.id } }

    fun find(id: Int): Message? = synchronized(lock) { messages.firstOrNull { it.id == id } }

    fun after(id: Int, limit: Int = 50): List<Message> = synchronized(lock) { messages.filter { it.id > id }.takeLast(limit) }

    val lastId get() = synchronized(lock) { nextId - 1 }

    /** Waits for something new from another person, optionally only from [person]. */
    fun waitFor(afterId: Int, person: String?, millis: Long): List<Message> {
        val end = System.nanoTime() + millis * 1_000_000
        synchronized(lock) {
            while (true) {
                val found = messages.filter { it.id > afterId && !it.mine && (person == null || isFrom(it, person)) }
                val left = (end - System.nanoTime()) / 1_000_000
                if (found.isNotEmpty() || left <= 0) return found
                lock.wait(left)
            }
        }
    }

    fun removeIf(test: (Message) -> Boolean) = synchronized(lock) { messages.removeAll(test) }

    companion object {
        fun isFrom(message: Message, person: String): Boolean {
            val wanted = person.trim()
            return wanted.isNotEmpty() &&
                (message.chat.contains(wanted, ignoreCase = true) || message.sender.contains(wanted, ignoreCase = true))
        }
    }
}
