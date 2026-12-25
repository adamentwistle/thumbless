package dev.agentphone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import java.io.IOException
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
            sheet.choice(model.name, model.about, model.id == store.model) { pick(sheet, model.id) }
        }
        val known = store.models()
        if (known.none { it.id == store.model }) sheet.choice(store.modelName(), store.model, true) { sheet.dismiss() }
        val (openAi, others) = known.partition { it.openAi }
        list(others)
        if (openAi.isNotEmpty()) {
            sheet.heading("These send your screen to OpenAI")
            list(openAi)
        }
        if (store.openEnded) sheet.button("All ${store.provider.title} models") { moreModels() }
        sheet.show()
    }

    private fun pick(sheet: Sheet, model: String) {
        store.model = model
        sheet.dismiss()
        changed()
    }

    /** Whatever the provider offers today, so a new model doesn't have to wait for an update of the app. */
    private fun moreModels() {
        val provider = store.provider
        val key = store.apiKey ?: return
        val sheet = Sheet(activity, "${provider.title} models", "Only the ones that can use tools. Most haven't been tried with Thumbless, and small ones often lose their way.")
        val search = sheet.field("Search", "Name or maker")
        val fixed = sheet.body.childCount
        var all = emptyList<String>()

        fun show() {
            while (sheet.body.childCount > fixed) sheet.body.removeViewAt(fixed)
            val words = search.text.toString().lowercase().split(" ").filter { it.isNotEmpty() }
            val found = all.filter { id -> words.all { it in id.lowercase() } }
            for (id in found.take(60)) sheet.choice(id.substringAfter('/'), id.substringBefore('/', ""), id == store.model) { pick(sheet, id) }
            if (found.isEmpty()) sheet.note("Nothing matches.") else if (found.size > 60) sheet.note("${found.size - 60} more. Search to narrow it down.")
        }

        val waiting = sheet.note("Getting the list…", 8)
        search.addTextChangedListener(afterChange { if (all.isNotEmpty()) show() })
        sheet.show()
        thread {
            val found = try { ModelList.list(provider, key) } catch (e: IOException) { emptyList() }
            activity.runOnUiThread {
                if (activity.isDestroyed || !sheet.isShowing) return@runOnUiThread
                all = found
                if (found.isEmpty()) waiting.text = "Couldn't get the list. Check the internet connection and the key." else show()
            }
        }
    }

    /** First which company, then its key. */
    fun connection() {
        val sheet = Sheet(activity, "AI connection", "The model that works out each step. You use your own key and pay its provider directly.")
        for (provider in Provider.entries) {
            val state = if (store.key(provider) == null) provider.about else if (provider == store.provider) "In use" else "Key saved. Tap to use it"
            sheet.choice(provider.title, state, provider == store.provider && store.apiKey != null) {
                sheet.dismiss()
                enterKey(provider)
            }
        }
        sheet.show()
    }

    private fun enterKey(provider: Provider) {
        val own = provider == Provider.OWN
        val saved = store.key(provider)
        val sheet = Sheet(
            activity, provider.title,
            if (own) "It has to speak Anthropic's format. Plain http:// only works for Tailscale addresses ending in .ts.net."
            else "While a command runs, what is on your screen is sent to ${provider.title}" + (if (provider == Provider.OPENROUTER) " and the company behind the model you pick" else "") + ". The key is stored encrypted on this phone.",
        )
        val server = if (own) sheet.field("Server address", "http://pc.tailnet.ts.net:8317", store.server.orEmpty()) else null
        val key = sheet.field("API key", if (saved == null) "Paste your key" else "Saved. Leave empty to keep it", secret = true)
        val trouble = sheet.note("", 8).apply { setTextColor(Look.DANGER); visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        var save = false // Set once a check has failed, so the next press saves regardless.
        var checking = false

        fun say(text: String) { trouble.text = text; trouble.visibility = View.VISIBLE }
        fun address() = server?.text?.toString()?.trim()?.trimEnd('/').orEmpty()

        fun keep(typed: String) {
            if (own) {
                // Never send a key saved for one server to a different one.
                if (address() != store.server.orEmpty()) store.setKey(provider, null)
                store.server = address()
            }
            if (typed.isNotEmpty()) store.setKey(provider, typed)
            store.provider = provider
            sheet.dismiss()
            changed()
        }

        sheet.button("Check and use", Look.Kind.SOLID, closes = false) {
            if (checking) return@button
            val typed = key.text.toString().trim()
            val moved = own && address() != store.server.orEmpty()
            val use = typed.ifEmpty { if (moved) "" else saved.orEmpty() }
            when {
                own && !address().startsWith("https://") && !address().startsWith("http://") -> say("The server address must start with http:// or https://")
                use.isEmpty() -> say(if (saved == null) "Enter a key." else "This is a different server, so enter its key.")
                save -> keep(typed)
                else -> {
                    checking = true
                    trouble.setTextColor(Look.MUTED)
                    say("Checking…")
                    val where = if (own) address() else provider.address!!
                    thread {
                        val problem = check(provider, where, use)
                        activity.runOnUiThread {
                            checking = false
                            if (activity.isDestroyed || !sheet.isShowing) return@runOnUiThread
                            if (problem == null) return@runOnUiThread keep(typed)
                            trouble.setTextColor(Look.DANGER)
                            say("$problem Press again to save it anyway.")
                            save = true
                        }
                    }
                }
            }
        }
        provider.keyPage?.let { page ->
            if (saved == null) sheet.button("Get a key", closes = false) { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }
        }
        if (saved != null) sheet.button("Remove key", Look.Kind.DANGER) { store.setKey(provider, null); changed() }
        // A changed address or key deserves a fresh check.
        server?.addTextChangedListener(afterChange { save = false })
        key.addTextChangedListener(afterChange { save = false })
        sheet.show()
    }

    private fun afterChange(work: () -> Unit) = object : TextWatcher {
        override fun afterTextChanged(text: Editable) = work()
        override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {}
    }

    companion object {
        const val CONTACTS = 2

        /** Tries the key on something that costs nothing. Null means all is well. */
        fun check(provider: Provider, address: String, key: String): String? = try {
            when (val code = ModelList.get(provider, address, key, if (provider == Provider.OPENROUTER) "/key" else "/models").first) {
                in 200..299 -> null
                401, 403 -> "That key was rejected."
                else -> "${if (provider == Provider.OWN) "The server" else provider.title} answered with error $code."
            }
        } catch (e: IOException) {
            if (e.message.orEmpty().contains("Cleartext", ignoreCase = true)) "Plain http:// only works for Tailscale addresses ending in .ts.net."
            else if (provider == Provider.OWN) "Couldn't reach that server. Check that the PC and Tailscale are on."
            else "Couldn't reach ${provider.title}. Check the internet connection."
        } catch (e: RuntimeException) {
            "That doesn't look like a server address."
        }
    }
}
