package dev.agentphone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import kotlin.concurrent.thread

class DeskTest {
    private val mcp = Mcp(
        listOf(
            Mcp.Tool("echo", "Echo", JSONObject(), true) { it.getString("text") },
            Mcp.Tool("fail", "Fail", JSONObject(), false) { throw ToolError("nope") },
        ),
    )

    private fun call(name: String, arguments: String = "{}") =
        mcp.handle("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"$name","arguments":$arguments}}""")!!

    @Test fun startsAndListsTools() {
        val start = mcp.handle("""{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-03-26"}}""")!!
        assertEquals("2025-03-26", start.getJSONObject("result").getString("protocolVersion"))
        assertNull(mcp.handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        val tools = mcp.handle("""{"jsonrpc":"2.0","id":"a","method":"tools/list"}""")!!
        assertEquals("a", tools.getString("id"))
        assertEquals(2, tools.getJSONObject("result").getJSONArray("tools").length())
    }

    @Test fun toolErrorsReachTheModel() {
        assertFalse(call("echo", """{"text":"héllo 🎤"}""").getJSONObject("result").getBoolean("isError"))
        assertTrue(call("echo").getJSONObject("result").getBoolean("isError"))
        assertTrue(call("fail").getJSONObject("result").getBoolean("isError"))
        assertEquals(-32602, call("missing").getJSONObject("error").getInt("code"))
        assertEquals(-32700, mcp.handle("not json")!!.getJSONObject("error").getInt("code"))
    }

    @Test fun readsHttp() {
        val body = "{\"a\":\"é\"}"
        val raw = "POST /mcp?x=1 HTTP/1.1\r\nAuthorization: Bearer k\r\nContent-Length: ${body.toByteArray().size}\r\n\r\n$body"
        val request = Http.read(raw.toByteArray().inputStream())!!
        assertEquals("/mcp", request.path)
        assertEquals("Bearer k", request.headers["authorization"])
        assertEquals(body, request.body)
        assertNull(Http.read(ByteArray(0).inputStream()))
    }

    @Test(expected = IOException::class) fun refusesHugeBodies() {
        Http.read("POST /mcp HTTP/1.1\r\nContent-Length: 999999999\r\n\r\n".toByteArray().inputStream())
    }

    @Test fun onlyTailscaleAddresses() {
        fun ok(ip: String) = DeskServer.isTailscale(InetAddress.getByName(ip))
        assertTrue(ok("100.64.0.7"))
        assertTrue(ok("fd7a:115c:a1e0::1"))
        assertFalse(ok("100.128.0.1"))
        assertFalse(ok("192.168.1.5"))
        assertFalse(ok("fe80::1"))
    }

    @Test fun inboxDropsRepeatsAndWaits() {
        val inbox = Inbox()
        val first = inbox.add("k", "WhatsApp", "Nadia", "Nadia", "hi", 5, false)
        assertNotNull(first)
        assertNull(inbox.add("k", "WhatsApp", "Nadia", "Nadia", "hi", 5, false))
        assertNotNull(inbox.add("k", "WhatsApp", "Nadia", "Nadia", "hi", 6, false))
        assertTrue(inbox.waitFor(inbox.lastId, null, 20).isEmpty())
        val after = inbox.lastId
        thread {
            Thread.sleep(50)
            inbox.add("k", "WhatsApp", "Nadia", "you", "mine", 7, true)
            inbox.add("j", "WhatsApp", "Bob", "Bob", "other", 8, false)
            inbox.add("k", "WhatsApp", "Nadia", "Nadia", "yes", 9, false)
        }
        assertEquals(listOf("yes"), inbox.waitFor(after, "nadia", 3000).map { it.text })
    }
}
