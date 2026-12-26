package dev.agentphone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.net.ServerSocket
import kotlin.concurrent.thread

class ComputerTest {
    private fun state(json: String) = """{"result":{"isError":false,"content":[],"structuredContent":$json}}"""

    /** Answers each request in turn and keeps what was asked. */
    private fun desk(vararg replies: String, use: (Computer) -> Unit): List<JSONObject> {
        val asked = mutableListOf<JSONObject>()
        ServerSocket(0).use { server ->
            val worker = thread {
                for (reply in replies) server.accept().use {
                    asked += JSONObject(Http.read(BufferedInputStream(it.getInputStream()))!!.body).getJSONObject("params")
                    Http.write(it.getOutputStream(), 200, reply)
                }
            }
            use(Computer("desk", "127.0.0.1", server.localPort, "k"))
            worker.join(5000)
        }
        return asked
    }

    @Test fun asksHereAndPassesTheAnswerBack() {
        val asked = desk(
            state("""{"state":"working","step":"Typing"}"""),
            state("""{"state":"question","question_id":7,"title":"Press “Send”?","detail":"Hi","yes":"Allow"}"""),
            state("""{"state":"finished","answer":"Sent."}"""),
        ) { computer ->
            assertEquals("Sent.", computer.run("send it", {}) { assertEquals(7, it.id); true })
        }
        assertEquals(listOf("run_command", "command_status", "answer_question"), asked.map { it.getString("name") })
        assertEquals(true, asked.last().getJSONObject("arguments").getBoolean("yes"))
    }

    @Test fun aNoReachesTheComputer() {
        val asked = desk(
            state("""{"state":"question","question_id":7,"title":"Delete?"}"""),
            state("""{"state":"finished","answer":"OK."}"""),
        ) { computer ->
            assertThrows(ToolError::class.java) { computer.run("tidy", {}) { throw ToolError("no") } }
        }
        assertEquals(false, asked.last().getJSONObject("arguments").getBoolean("yes"))
    }

    @Test fun readsRefusalsAndNonsense() {
        assertThrows(ToolError::class.java) { Computer.read("""{"result":{"isError":true,"content":[{"text":"busy"}]}}""") }
        assertNull(Computer.read("<html>"))
        assertNull(Computer.read(state("""{"state":"question"}""")))
    }

    @Test fun onlyAcceptsAUsableComputer() {
        val good = JSONObject().put("name", "desk\n\"x").put("port", 8767).put("key", "k".repeat(64))
        assertEquals("deskx", Computer.from(good, "100.70.0.1")!!.name)
        assertNull(Computer.from(JSONObject(good.toString()).put("key", "short"), "100.70.0.1"))
        assertNull(Computer.from(JSONObject(good.toString()).put("port", 80), "100.70.0.1"))
        assertTrue(Computer.from(JSONObject(good.toString()).put("name", ""), "100.70.0.1")!!.name.isNotEmpty())
    }
}
