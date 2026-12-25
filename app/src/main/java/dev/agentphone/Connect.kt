package dev.agentphone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** The questions that both the setup screen and Settings ask. */
class Connect(private val activity: Activity, private val store: Store, private val changed: () -> Unit) {
    fun phoneControl() {
        val sheet = Sheet(activity, "Phone control", "This is how Thumbless reads the screen, taps and types for you.")
        sheet.note("1.  On the next screen, open Thumbless. It may be under Installed or Downloaded apps.\n2.  Switch it on.", 0)
        sheet.note("While a command is running, what is on your screen is sent to the AI model you picked so it can choose the next step. Nothing is sent at other times.")
        sheet.note("If Android says the setting is restricted, open Settings > Apps > Thumbless, use the menu at the top right, choose Allow restricted settings, then come back here.")
        sheet.button("Open Android settings", Look.Kind.SOLID) { activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        sheet.show()
    }

    fun contacts() {
        if (People.allowed(activity)) {
            activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            return
        }
        Sheet(
            activity, "Know who I mean",
            "When you name someone, Thumbless looks them up in your contacts and asks if more than one person fits. Only the matching names are sent to the AI model, never numbers or the rest of your contacts.",
        ).button("Allow contacts", Look.Kind.SOLID) { activity.requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), CONTACTS) }
            .button("Not now").show()
    }

    fun model() {
        val sheet = Sheet(activity, "Model", "Decides what to tap. You can change it at any time.")
        fun list(models: List<Store.Model>) = models.forEach { model ->
            sheet.choice(model.name, model.about, model.id == store.model) {
                store.model = model.id
                sheet.dismiss()
                changed()
            }
        }
        val (openAi, claude) = store.models().partition { it.openAi }
        list(claude)
        if (openAi.isNotEmpty()) {
            sheet.heading("These send your screen to OpenAI")
            list(openAi)
        }
        sheet.show()
    }

    fun connection() {
        val sheet = Sheet(activity, "AI connection", "Use Anthropic directly, or your own server over Tailscale. The key is stored encrypted on this phone.")
        val server = sheet.field("Server", "Leave empty for Anthropic", store.server.orEmpty())
        val key = sheet.field("Key", if (store.apiKey == null) "From platform.claude.com or your server" else "Saved. Leave empty to keep it", secret = true)
        val trouble = sheet.note("", 8).apply { setTextColor(Look.DANGER); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        var save = false // Set once a check has failed, so the next press saves regardless.
        var checking = false

        fun say(text: String) { trouble.text = text; trouble.visibility = View.VISIBLE }

        fun keep(address: String, typed: String) {
            // Never send a key saved for one server to a different one.
            if (address != store.server.orEmpty()) store.apiKey = null
            store.server = address.ifEmpty { null }
            if (typed.isNotEmpty()) store.apiKey = typed
            sheet.dismiss()
            changed()
        }

        sheet.button("Check and save", Look.Kind.SOLID, closes = false) {
            if (checking) return@button
            val address = server.text.toString().trim().trimEnd('/')
            val typed = key.text.toString().trim()
            val use = typed.ifEmpty { if (address == store.server.orEmpty()) store.apiKey.orEmpty() else "" }
            when {
                address.isNotEmpty() && !address.startsWith("https://") && !address.startsWith("http://") -> say("The server address must start with http:// or https://")
                use.isEmpty() -> say(if (store.apiKey == null) "Enter a key." else "This is a different server, so enter its key.")
                save -> keep(address, typed)
                else -> {
                    checking = true
                    trouble.setTextColor(Look.MUTED)
                    say("Checking…")
                    thread {
                        val problem = check(address, use)
                        activity.runOnUiThread {
                            checking = false
                            if (activity.isDestroyed || !sheet.isShowing) return@runOnUiThread
                            if (problem == null) return@runOnUiThread keep(address, typed)
                            trouble.setTextColor(Look.DANGER)
                            say("$problem Press again to save it anyway.")
                            save = true
                        }
                    }
                }
            }
        }
        if (store.apiKey != null) sheet.button("Remove key", Look.Kind.DANGER) { store.apiKey = null; changed() }
        // A changed address or key deserves a fresh check.
        val edited = object : android.text.TextWatcher {
            override fun afterTextChanged(text: android.text.Editable) { save = false }
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {}
        }
        server.addTextChangedListener(edited)
        key.addTextChangedListener(edited)
        sheet.show()
    }

    companion object {
        const val CONTACTS = 2

        /** Asks for the list of models, which is free. Null means all is well. */
        fun check(server: String, key: String): String? = try {
            val call = URL(server.ifEmpty { "https://api.anthropic.com" } + "/v1/models").openConnection() as HttpURLConnection
            try {
                call.instanceFollowRedirects = false // The key must not follow a redirect somewhere else.
                call.connectTimeout = 8000
                call.readTimeout = 8000
                call.setRequestProperty("x-api-key", key)
                call.setRequestProperty("anthropic-version", "2023-06-01")
                when (val code = call.responseCode) {
                    in 200..299 -> null
                    401, 403 -> "That key was rejected."
                    else -> "The server answered with error $code."
                }
            } finally {
                call.disconnect()
            }
        } catch (e: IOException) {
            if (e.message.orEmpty().contains("Cleartext", ignoreCase = true)) "Plain http:// only works for Tailscale addresses ending in .ts.net."
            else if (server.isEmpty()) "Couldn't reach Anthropic. Check the internet connection."
            else "Couldn't reach that server. Check that the PC and Tailscale are on."
        } catch (e: RuntimeException) {
            "That doesn't look like a server address."
        }
    }
}
