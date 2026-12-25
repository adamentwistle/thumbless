package dev.agentphone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrainTest {
    private val tools = listOf(Tool("tap", "Tap it.", mapOf("element" to mapOf("type" to "integer")), listOf("element")))
    private val reply = """{"status":"completed","output":[
        {"type":"reasoning","id":"rs_1","encrypted_content":"abc","summary":[]},
        {"type":"message","content":[{"type":"output_text","text":"Tapping it."}]},
        {"type":"function_call","id":"fc_1","call_id":"c1","name":"tap","arguments":"{\"element\":7,\"steps\":[{\"action\":\"tap\"}],\"commits\":true}"}],
        "usage":{"input_tokens":5,"output_tokens":2,"input_tokens_details":{"cached_tokens":3}}}"""

    @Test fun readsCalls() {
        val read = ResponsesBrain.read(JSONObject(reply))
        assertEquals(Ending.CALLS, read.ending)
        assertEquals("Tapping it.", read.text)
        val call = read.calls.single()
        assertEquals("c1", call.id)
        assertEquals(7, call.input["element"])
        assertEquals(true, call.input["commits"])
        assertEquals("tap", ((call.input["steps"] as List<*>).single() as Map<*, *>)["action"])
        assertEquals("in=5 cached=3 out=2", read.usage)
    }

    @Test fun sendsTheWholeConversationBack() {
        val turns = listOf(Turn.User(listOf("a", "b")), ResponsesBrain.read(JSONObject(reply)).turn, Turn.Results(listOf(Result("c1", "gone", failed = true))))
        val sent = ResponsesBrain.request("m", "be good", tools, turns, reason = true)
        val input = sent.getJSONArray("input")
        assertEquals(listOf("message", "reasoning", "message", "function_call", "function_call_output"), (0 until input.length()).map { input.getJSONObject(it).getString("type") })
        assertEquals("abc", input.getJSONObject(1).getString("encrypted_content"))
        assertEquals("FAILED: gone", input.getJSONObject(4).getString("output"))
        assertFalse(sent.getBoolean("store"))
        assertEquals("integer", sent.getJSONArray("tools").getJSONObject(0).getJSONObject("parameters").getJSONObject("properties").getJSONObject("element").getString("type"))
        assertFalse(ResponsesBrain.request("m", "", tools, turns, reason = false).has("reasoning"))
    }

    @Test fun endings() {
        fun ending(json: String) = ResponsesBrain.read(JSONObject(json)).ending
        assertEquals(Ending.REFUSED, ending("""{"output":[{"type":"message","content":[{"type":"refusal","refusal":"no"}]}]}"""))
        assertEquals(Ending.TOO_LONG, ending("""{"status":"incomplete","incomplete_details":{"reason":"max_output_tokens"},"output":[]}"""))
        assertEquals(Ending.ANSWER, ending("""{"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"hi"}]}]}"""))
        assertTrue(ResponsesBrain.read(JSONObject("""{"output":[{"type":"function_call","call_id":"c","name":"tap","arguments":"{broken"}]}""")).calls.single().input.isEmpty())
    }

    @Test fun listsOnlyModelsThatCanPressButtons() {
        val openAi = """{"data":[{"id":"gpt-6-luna","created":1},{"id":"gpt-6.3-astra","created":3},{"id":"gpt-6-audio","created":4},{"id":"gpt-6.1-image","created":5},{"id":"text-embedding-3","created":6},{"id":"gpt-6.2-sol-pro","created":2}]}"""
        assertEquals(listOf("gpt-6.3-astra", "gpt-6.2-sol-pro", "gpt-6-luna"), ModelList.usable(Provider.OPENAI, openAi))
        val routed = """{"data":[{"id":"a/x","supported_parameters":["tools"]},{"id":"a/x:batch","supported_parameters":["tools"]},{"id":"b/y","supported_parameters":["seed"]},{"id":"c/z"}]}"""
        assertEquals(listOf("a/x"), ModelList.usable(Provider.OPENROUTER, routed))
    }
}
