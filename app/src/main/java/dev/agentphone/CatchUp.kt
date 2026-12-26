package dev.agentphone

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Picks which messages to sum up, and leaves out what the model has no need to see. */
object CatchUp {
    /** One chat to sum up. The model only knows it by [number], so it can't mix up two people with one name. */
    class Chat(val number: Int, val messages: List<Message>, val leftOut: Int, val told: Boolean, val canReply: Boolean) {
        val last get() = messages.last { !it.mine }
    }

    /** What the user is shown for a chat, with answers ready to send. */
    class Item(val message: Message, val gist: String, val needsAnswer: Boolean, val replies: List<String>) {
        /** The answer the user picked, once it has gone. */
        @Volatile var sent: String? = null
    }

    class Summary(val say: String, val items: List<Item>)

    /** Reads what the model passed to sum_up. */
    fun summary(input: Map<*, *>, chats: List<Chat>): Summary {
        val say = (input["say"] as? String)?.trim()?.ifEmpty { null } ?: throw ToolError("say is empty.")
        val items = (input["chats"] as? List<*>).orEmpty().mapNotNull { it as? Map<*, *> }.mapNotNull { map ->
            val chat = chats.firstOrNull { it.number == (map["chat"] as? Number)?.toInt() } ?: return@mapNotNull null
            val replies = if (chat.canReply) (map["replies"] as? List<*>).orEmpty().mapNotNull { (it as? String)?.trim()?.ifEmpty { null } }.distinct().take(2) else emptyList()
            Item(chat.last, (map["gist"] as? String).orEmpty().trim(), map["needs_answer"] == true, replies)
        }
        return Summary(say, items.distinctBy { it.message.chatKey }.sortedByDescending { it.needsAnswer })
    }

    /** Marks the user's side of a chat when a routine wrote it. It doesn't count as the user having answered. */
    const val AUTOMATIC = "automatic reply"

    private const val CHATS = 20
    private const val EACH = 12
    private const val LONGEST = 400

    /** Unseen messages from others that came after the user's own last word in that chat. */
    fun missed(all: List<Message>, seen: Set<Int>): List<Message> = all.groupBy { it.chatKey }.values.flatMap { chat ->
        val answered = chat.filter { it.mine && it.sender != AUTOMATIC }.maxOfOrNull { it.time } ?: Long.MIN_VALUE
        chat.filter { !it.mine && it.time > answered && it.id !in seen }
    }

    /** Chats with something missed, or everything recent from [person] when the user asks about them. Newest first. */
    fun gather(all: List<Message>, seen: Set<Int>, told: Set<Int>, person: String?, canReply: (String) -> Boolean): List<Chat> {
        val wanted = if (person == null) missed(all, seen) else all.filter { !it.mine && Inbox.isFrom(it, person) }
        return wanted.groupBy { it.chatKey }.entries.sortedByDescending { (_, chat) -> chat.maxOf { it.time } }.take(CHATS).mapIndexed { index, (key, chat) ->
            val from = chat.minOf { it.time }
            val whole = all.filter { it.chatKey == key }
            // What the user last said there, so that "sure!" makes sense.
            val before = whole.filter { it.mine && it.time <= from }.maxByOrNull { it.time }
            val shown = (listOfNotNull(before) + chat + whole.filter { it.mine && it.time > from }).distinct().sortedBy { it.time }
            Chat(index + 1, shown.takeLast(EACH), (shown.size - EACH).coerceAtLeast(0), chat.all { it.id in told }, canReply(key))
        }.filter { chat -> chat.messages.any { !it.mine } }
    }

    private val CODE = Regex("\\b(?:\\d[ -]?){3,9}\\d\\b|\\b[A-Z]-?\\d{4,8}\\b")
    private val ABOUT_CODE = Regex("\\b(code|passcode|password|pin|otp|2fa|verification|verify|one[- ]time|log ?in|sign[- ]?in|security|authenticat\\w*)\\b", RegexOption.IGNORE_CASE)

    /** Sign-in codes stay on the phone. */
    fun safe(text: String): String {
        val plain = if (ABOUT_CODE.containsMatchIn(text)) CODE.replace(text, "(number hidden)") else text
        return if (plain.length > LONGEST) plain.take(LONGEST) + "… (cut short)" else plain
    }

    fun describe(chats: List<Chat>, zone: ZoneId = ZoneId.systemDefault()): String {
        val clock = DateTimeFormatter.ofPattern("EEE HH:mm").withZone(zone)
        return JSONArray(
            chats.map { chat ->
                JSONObject().put("chat", chat.number).put("name", chat.last.chat).put("app", chat.last.app).put("can_reply", chat.canReply)
                    .put("already_told", chat.told).apply { if (chat.leftOut > 0) put("earlier_messages_left_out", chat.leftOut) }
                    .put(
                        "messages",
                        JSONArray(chat.messages.map { JSONObject().put("from", if (it.sender == AUTOMATIC && it.mine) "the user's automatic reply" else if (it.mine) "the user" else it.sender).put("time", clock.format(Instant.ofEpochMilli(it.time))).put("text", safe(it.text)) }),
                    )
            },
        ).toString()
    }
}
