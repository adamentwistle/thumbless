package dev.agentphone

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Settings, the encrypted API key, and what the agent has learned about each app. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("agent", Context.MODE_PRIVATE)

    init {
        // Before 0.8 there was one key, for Anthropic or for the user's own server.
        if (!prefs.contains("provider")) {
            val was = if (prefs.contains("server")) Provider.OWN else Provider.ANTHROPIC
            prefs.edit().apply {
                putString("provider", was.name)
                prefs.getString("api_key", null)?.let { putString(keyName(was), it) }
                prefs.getString("model", null)?.let { putString("model_${was.name}", it) }
                remove("api_key")
                remove("model")
            }.apply()
        }
    }

    var provider: Provider
        get() = Provider.entries.firstOrNull { it.name == prefs.getString("provider", null) } ?: Provider.ANTHROPIC
        set(value) = prefs.edit().putString("provider", value.name).apply()

    /** The chosen model, remembered separately for each provider. */
    var model: String
        get() = prefs.getString("model_${provider.name}", null)?.takeIf { saved -> openEnded || models().any { it.id == saved } } ?: models().first().id
        set(value) = prefs.edit().putString("model_${provider.name}", value).apply()

    /** Whether models outside our own list can be picked, from the provider's list. */
    val openEnded get() = provider == Provider.OPENAI || provider == Provider.OPENROUTER

    fun models(): List<Model> = when (provider) {
        Provider.ANTHROPIC -> CLAUDE
        Provider.OPENAI -> GPT
        Provider.OPENROUTER -> ROUTED
        Provider.OWN -> CLAUDE + GPT.map { Model(it.id, it.name, it.about, openAi = true) }
    }

    /** Address of the user's own Claude-compatible server. */
    var server: String?
        get() = prefs.getString("server", null)
        set(value) = prefs.edit().putString("server", value).apply()

    /** Whether the user's computer may connect. */
    var deskOn: Boolean
        get() = prefs.getBoolean("desk_on", false)
        set(value) = prefs.edit().putBoolean("desk_on", value).apply()

    /** Hashes of the keys of computers the user approved. */
    var pairedKeys: Set<String>
        get() = prefs.getStringSet("paired", emptySet())!!.toSet()
        set(value) = prefs.edit().putStringSet("paired", value).apply()

    /** Packages whose message notifications may be read. */
    var messageApps: Set<String>
        get() = prefs.getStringSet("message_apps", emptySet())!!.toSet()
        set(value) = prefs.edit().putStringSet("message_apps", value).apply()

    /** Whether messages may go to the AI provider when the user asks what they missed. */
    var catchUp: Boolean
        get() = prefs.getBoolean("catch_up", false)
        set(value) = prefs.edit().putBoolean("catch_up", value).apply()

    /** Who the AI provider is, in a sentence. */
    val providerName get() = if (provider == Provider.OWN) "your own AI server" else provider.title

    var askFirst: Boolean
        get() = prefs.getBoolean("ask_first", true)
        set(value) = prefs.edit().putBoolean("ask_first", value).apply()

    var speak: Boolean
        get() = prefs.getBoolean("speak", true)
        set(value) = prefs.edit().putBoolean("speak", value).apply()

    /** Whether to listen for "Hey Thumbless". */
    var wakeOn: Boolean
        get() = prefs.getBoolean("wake", false)
        set(value) = prefs.edit().putBoolean("wake", value).apply()

    var wakeWhen: Wake.Companion.When
        get() = Wake.Companion.When.entries.firstOrNull { it.name == prefs.getString("wake_when", null) } ?: Wake.Companion.When.CHARGING
        set(value) = prefs.edit().putString("wake_when", value.name).apply()

    /** Whether the user's computer may answer the yes/no questions. */
    var deskApprove: Boolean
        get() = prefs.getBoolean("desk_approve", false)
        set(value) = prefs.edit().putBoolean("desk_approve", value).apply()

    /** Name of the chosen voice; empty means the most natural one available. */
    var voice: String
        get() = prefs.getString("voice", "")!!
        set(value) = prefs.edit().putString("voice", value).apply()

    var voiceSpeed: Float
        get() = prefs.getFloat("voice_speed", 1f)
        set(value) = prefs.edit().putFloat("voice_speed", value).apply()

    /** Whether to use the speech models on the phone, once they are there. */
    var ownDictation: Boolean
        get() = prefs.getBoolean("own_dictation", true)
        set(value) = prefs.edit().putBoolean("own_dictation", value).apply()

    /** The speech service that last worked, tried first next time. */
    var speechService: String
        get() = prefs.getString("speech_service", "")!!
        set(value) = prefs.edit().putString("speech_service", value).apply()

    /** Why dictation last failed, so Settings can show it. Empty when it is fine. */
    var speechProblem: String
        get() = prefs.getString("speech_problem", "")!!
        set(value) = prefs.edit().putString("speech_problem", value).apply()

    /** The key for the provider in use. */
    var apiKey: String?
        get() = key(provider)
        set(value) = setKey(provider, value)

    private fun keyName(provider: Provider) = "api_key_${provider.name}"

    fun key(provider: Provider): String? = secret(keyName(provider))

    fun setKey(provider: Provider, value: String?) = setSecret(keyName(provider), value)

    /** The computer this phone can use, if one has been paired. */
    fun computer(): Computer? {
        val key = secret("computer_key") ?: return null
        return Computer(prefs.getString("computer_name", "")!!, prefs.getString("computer_address", "")!!, prefs.getInt("computer_port", 0), key)
    }

    fun saveComputer(computer: Computer?, key: String?) {
        prefs.edit().putString("computer_name", computer?.name).putString("computer_address", computer?.address).putInt("computer_port", computer?.port ?: 0).apply()
        setSecret("computer_key", key.takeIf { computer != null })
    }

    /**
     * Android's keystore takes a while over each one, and the screens ask often just to know whether there is a key. What
     * was worked out is kept with the encrypted form it came from, so a key that has changed is never answered with the old one.
     */
    private fun secret(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        opened[name]?.takeIf { it.first == stored }?.let { return it.second }
        return decrypt(stored)?.also { opened[name] = stored to it }
    }

    private fun decrypt(stored: String): String? = try {
        run {
            val (iv, data) = stored.split(":").map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data))
        }
    } catch (e: java.security.GeneralSecurityException) {
        null // The keystore key is gone, so the user has to enter it again.
    }

    private fun setSecret(name: String, value: String?) {
        if (value == null) {
            opened.remove(name)
            prefs.edit().remove(name).apply()
            return
        }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val data = cipher.doFinal(value.toByteArray())
        val encoded = listOf(cipher.iv, data).joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
        prefs.edit().putString(name, encoded).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("api_key", null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(
            "api_key", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    private fun allLessons() = JSONObject(prefs.getString("lessons", "{}")!!)

    fun lessons(pkg: String): List<String> {
        val list = allLessons().optJSONArray(pkg) ?: return emptyList()
        return List(list.length()) { list.getString(it) }
    }

    fun addLesson(pkg: String, lesson: String) {
        val kept = (lessons(pkg) - lesson + lesson.take(300)).takeLast(20)
        prefs.edit().putString("lessons", allLessons().put(pkg, JSONArray(kept)).toString()).apply()
    }

    fun lessonApps(): List<String> = allLessons().keys().asSequence().toList()

    fun clearLessons() = prefs.edit().remove("lessons").apply()

    /**
     * Newest last. Those saved up to version 0.12 stay where they were as well, because that version can't read the
     * kinds of step added since, and someone may go back to it.
     */
    fun routes(): List<Route> = Route.list(prefs.getString(ROUTES, null) ?: prefs.getString("routes", null) ?: "[]")

    fun saveRoute(route: Route) {
        val kept = (routes().filter { it.name != route.name } + route).takeLast(30)
        prefs.edit().putString(ROUTES, JSONArray(kept.map { it.toJson() }).toString()).apply()
    }

    /** Counts a saved route going wrong. After three in a row it costs more time than it saves, so it is dropped. */
    fun routeFailed(name: String) = changeRoute(name) { if (it.fails >= 2) null else it.copy(fails = it.fails + 1) }

    fun routeWorked(name: String) = changeRoute(name) { it.copy(fails = 0) }

    private fun changeRoute(name: String, change: (Route) -> Route?) {
        val now = routes()
        val next = now.mapNotNull { if (it.name == name) change(it) else it }
        if (next != now) prefs.edit().putString(ROUTES, JSONArray(next.map { it.toJson() }).toString()).apply()
    }

    fun removeRoute(name: String) =
        prefs.edit().putString(ROUTES, JSONArray(routes().filter { it.name != name }.map { it.toJson() }).toString()).apply()

    fun clearRoutes() = prefs.edit().remove("routes").putString(ROUTES, "[]").apply()

    fun routines(): List<Routine> {
        val list = JSONArray(prefs.getString("routines", "[]")!!)
        return List(list.length()) { Routine.from(list.getJSONObject(it)) }
    }

    /** Only [Routines] may call this, which does so one change at a time. */
    fun saveRoutines(routines: List<Routine>) = prefs.edit().putString("routines", JSONArray(routines.map { it.toJson() }).toString()).apply()

    var routinesPaused: Boolean
        get() = prefs.getBoolean("routines_paused", false)
        set(value) = prefs.edit().putBoolean("routines_paused", value).apply()

    /** Whether the setup screen has opened by itself once already. */
    var welcomed: Boolean
        get() = prefs.getBoolean("welcomed", false)
        set(value) = prefs.edit().putBoolean("welcomed", value).apply()

    fun modelName() = models().firstOrNull { it.id == model }?.name ?: model.substringAfter('/')

    class Model(val id: String, val name: String, val about: String, val openAi: Boolean = false)

    companion object {
        private const val CIPHER = "AES/GCM/NoPadding"
        private val opened = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
        private const val ROUTES = "routes_13"
        val CLAUDE = listOf(
            Model("claude-sonnet-5-6", "Sonnet 5.6", "Recommended. Quickest and most reliable in testing"),
            Model("claude-opus-5-6", "Opus 5.6", "Most capable, for unusual jobs"),
            Model("claude-haiku-5-5", "Haiku 5.5", "Cheapest, slower on long jobs"),
        )

        val GPT = listOf(
            Model("gpt-6.2-sol", "GPT-6.2 Sol", "Recommended. Passed every test task"),
            Model("gpt-6.1-terra", "GPT-6.1 Terra", "Costs half as much, about as quick"),
            Model("gpt-6.3-astra", "GPT-6.3 Astra", "Most capable, slowest to answer"),
            Model("gpt-6-luna", "GPT-6 Luna", "Quickest and cheapest of these"),
        )

        val ROUTED = listOf(
            Model("anthropic/claude-sonnet-5.6", "Sonnet 5.6", "Recommended. Quickest and most reliable in testing"),
            Model("anthropic/claude-opus-5.6", "Opus 5.6", "Most capable Claude, for unusual jobs"),
            Model("openai/gpt-6.2-sol", "GPT-6.2 Sol", "Passed every test task"),
            Model("google/gemini-4-neon", "Gemini 4 Neon", "Google. Passed a short test"),
            Model("x-ai/grok-4.7", "Grok 4.7", "xAI. Passed a short test"),
        )
    }
}
