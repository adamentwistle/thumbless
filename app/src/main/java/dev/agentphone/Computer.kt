package dev.agentphone

import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The user's own computer, running Fingerless, over their Tailscale network. */
class Computer(val name: String, val address: String, val port: Int, private val key: String) {
    // The app may only use plain http with Tailscale names, since Tailscale does the encryption. The computer is known by
    // its Tailscale address, checked when it was paired, so the name is only a label for that address.
    private val http = HTTP.newBuilder().dns(object : Dns { override fun lookup(hostname: String) = listOf(InetAddress.getByName(address)) }).build()

    /** What the computer says about the command it was given. */
    sealed interface State {
        class Working(val step: String) : State
        class Question(val id: Int, val title: String, val detail: String, val yes: String) : State
        class Finished(val answer: String) : State
    }

    /**
     * Has the computer carry out [command] and waits until it is done. [ask] puts the computer's question to the user;
     * if it throws, the computer is told no first.
     */
    fun run(command: String, show: (String) -> Unit, ask: (State.Question) -> Boolean): String {
        val until = System.nanoTime() + TimeUnit.MINUTES.toNanos(15)
        try {
            var state = call("run_command", JSONObject().put("command", command))
            while (true) {
                state = when (val now = state) {
                    is State.Finished -> return now.answer
                    is State.Question -> {
                        val yes = try {
                            ask(now)
                        } catch (e: ToolError) {
                            call("answer_question", JSONObject().put("question_id", now.id).put("yes", false))
                            throw e
                        }
                        call("answer_question", JSONObject().put("question_id", now.id).put("yes", yes))
                    }
                    is State.Working -> {
                        if (System.nanoTime() > until) {
                            stop()
                            throw ToolError("$name was still working after 15 minutes, so it was stopped.")
                        }
                        if (now.step.isNotEmpty()) show("$name: ${now.step}")
                        call("command_status", JSONObject())
                    }
                }
            }
        } catch (e: InterruptedException) {
            stop()
            throw e
        }
    }

    private fun stop() {
        thread { try { call("stop_command", JSONObject()) } catch (e: Exception) { /* It stops by itself soon enough. */ } }
    }

    private fun call(tool: String, input: JSONObject): State {
        val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
            .put("params", JSONObject().put("name", tool).put("arguments", input))
        val request = Request.Builder().url("http://$HOST:$port/mcp").header("Authorization", "Bearer $key")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val (code, reply) = try {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            throw ToolError("$name can't be reached. It may be off or asleep, or Fingerless may not be running on it.")
        }
        if (code == 401) throw ToolError("$name no longer lets this phone in. The user can pair them again in Fingerless.")
        return read(reply) ?: throw ToolError("$name gave an answer that couldn't be read.")
    }

    companion object {
        private const val HOST = "computer.ts.net"

        /** The computer answers within 50 seconds, even when it has nothing to say yet. */
        private val HTTP = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(70, TimeUnit.SECONDS).followRedirects(false).build()

        /** Null if it makes no sense. Throws what the computer said if it refused. */
        fun read(reply: String): State? = try {
            val result = JSONObject(reply).getJSONObject("result")
            if (result.optBoolean("isError")) throw ToolError(result.getJSONArray("content").getJSONObject(0).getString("text"))
            val now = result.optJSONObject("structuredContent")
            when (now?.optString("state")) {
                null -> State.Working("")
                "finished" -> State.Finished(now.getString("answer"))
                "question" -> State.Question(now.getInt("question_id"), now.getString("title"), now.optString("detail"), now.optString("yes").ifEmpty { "Allow" })
                "working" -> State.Working(now.optString("step"))
                else -> null
            }
        } catch (e: JSONException) {
            null
        }

        /** What a computer that was just let in says about itself, or null if it isn't usable. */
        fun from(params: JSONObject, address: String): Computer? {
            val key = params.optString("key")
            val port = params.optInt("port")
            val name = params.optString("name").filter { it.isLetterOrDigit() || it in " -_." }.trim().take(40).ifEmpty { "Your computer" }
            if (key.length < 32 || port !in 1024..65535) return null
            return Computer(name, address, port, key)
        }
    }
}
