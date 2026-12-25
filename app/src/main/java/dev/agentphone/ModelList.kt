package dev.agentphone

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Asks a provider which models it has. */
object ModelList {
    fun list(provider: Provider, key: String): List<String> {
        val (code, body) = get(provider, provider.address!!, key, "/models")
        if (code !in 200..299) throw IOException("error $code")
        return usable(provider, body)
    }

    /** The status code and the reply. */
    fun get(provider: Provider, address: String, key: String, path: String): Pair<Int, String> {
        val claude = provider == Provider.ANTHROPIC || provider == Provider.OWN
        val call = URL(address + (if (claude) "/v1" else "") + path).openConnection() as HttpURLConnection
        try {
            call.instanceFollowRedirects = false // The key must not follow a redirect somewhere else.
            call.connectTimeout = 8000
            call.readTimeout = 12_000
            if (claude) {
                call.setRequestProperty("x-api-key", key)
                call.setRequestProperty("anthropic-version", "2023-06-01")
            } else {
                call.setRequestProperty("Authorization", "Bearer $key")
            }
            val code = call.responseCode
            return code to if (code in 200..299) call.inputStream.bufferedReader().readText() else ""
        } finally {
            call.disconnect()
        }
    }

    /** Newest first, leaving out models that can't press buttons: ones for speech, pictures, search and so on. */
    fun usable(provider: Provider, body: String): List<String> {
        val data = try {
            JSONObject(body).getJSONArray("data")
        } catch (e: JSONException) {
            throw IOException("unreadable list")
        }
        return (0 until data.length()).mapNotNull { data.optJSONObject(it) }
            .filter { if (provider == Provider.OPENROUTER) "tools" in it.optJSONArray("supported_parameters") && ":batch" !in it.getString("id") else GPT.matches(it.getString("id")) }
            .sortedByDescending { it.optLong("created") }
            .map { it.getString("id") }
    }

    private operator fun JSONArray?.contains(word: String) = this != null && (0 until length()).any { optString(it) == word }

    // OpenAI's list says nothing about what each model can do, so go by the name.
    private val GPT = Regex("gpt-\\d+(\\.\\d+)?(-(?!audio|realtime|image|transcribe|tts|search|codex|chat|instruct|cyber)[a-z]+)*")
}
