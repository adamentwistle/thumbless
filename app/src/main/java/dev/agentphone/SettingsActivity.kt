package dev.agentphone

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast

/** Permissions, the connection to Claude, and what the agent may do without asking. */
class SettingsActivity : Activity() {
    private lateinit var store: Store
    private lateinit var column: LinearLayout
    private var speaker: Speaker? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        window.setDecorFitsSystemWindows(false)
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val spare = maxOf(0, resources.displayMetrics.widthPixels - dp(620)) / 2
                view.setPadding(bars.left + dp(16) + spare, bars.top + dp(8), bars.right + dp(16) + spare, bars.bottom + dp(24))
                insets
            }
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Look.INK)
                addView(scroll, MATCH_PARENT, MATCH_PARENT)
            },
        )
    }

    override fun onResume() {
        super.onResume()
        watchDownload()
        speaker = Speaker(this, store) { refresh() } // Voice names only load once the engine is up.
        refresh()
    }

    private fun dp(value: Number) = Look.dp(this, value)

    private fun refresh() {
        column.removeAllViews()
        column.addView(Look.round(this, R.drawable.ic_back, "Back") { finish() })
        column.addView(Look.headline(this, "Settings").apply { setPadding(0, dp(24), 0, 0) })

        val control = PhoneService.instance != null
        val connected = store.apiKey != null
        val apps = store.messageApps.size
        group("Needed to work") {
            row("Phone control", if (control) "On" else "Turn on so it can tap and type for you", needed = !control) { showServiceHelp() }
            row("AI connection", if (connected) store.server ?: "Anthropic" else "Add a connection", needed = !connected) { askForKey() }
        }
        group("How it behaves") {
            row("Model", store.models().firstOrNull { it.first == store.model }?.second ?: store.model) { chooseModel() }
            toggle("Ask before sending, paying or deleting", store.askFirst) { store.askFirst = it }
            row(
                "Know who I mean", if (People.allowed(this@SettingsActivity)) "On. Checks your contacts for people with the same name" else "Let it check your contacts, so it asks which Sam",
                needed = !People.allowed(this@SettingsActivity),
            ) { askForContacts() }
            toggle("Read answers aloud", store.speak) { store.speak = it }
            row("Voice", (if (store.voice.isEmpty()) "Most natural available" else voiceName(store.voice)) + ", " + speedName(store.voiceSpeed)) { chooseVoice() }
            row("Better speech, on this phone", speechPackState()) { setUpSpeechPack() }
            if (store.speechProblem.isNotEmpty() && !(SpeechPack.ready(this@SettingsActivity) && store.ownDictation)) row("Dictation isn't working", store.speechProblem) { openVoiceInput() }
            val known = store.routes().size
            row("What it has learned", if (known == 0) "Nothing yet" else if (known == 1) "1 thing it can do faster" else "$known things it can do faster") { showLessons() }
        }
        group("Messages and computer") {
            row(
                "Messages and reply alerts",
                when {
                    MessageListener.instance == null -> "Off"
                    apps == 0 -> "Pick which apps to read, or alerts can't work"
                    else -> "Reading $apps app" + if (apps == 1) "" else "s"
                },
                needed = MessageListener.instance != null && apps == 0,
            ) { setUpMessages() }
            row("Use from my computer", if (store.deskOn) "On" else "Off") { setUpDesk() }
        }
    }

    // ---- Rows ----

    private fun group(title: String, fill: LinearLayout.() -> Unit) {
        column.addView(Look.text(this, title, 14f, 550, Look.MUTED).apply { setPadding(dp(4), dp(30), 0, dp(10)) })
        column.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Look.rounded(context, Look.CARD, 22, Look.LINE)
                clipToOutline = true
                fill()
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
    }

    private fun LinearLayout.divide() {
        if (childCount > 0) {
            addView(
                View(context).apply { setBackgroundColor(Look.LINE) },
                LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { leftMargin = dp(16); rightMargin = dp(16) },
            )
        }
    }

    private fun LinearLayout.row(title: String, detail: String, needed: Boolean = false, onClick: () -> Unit) {
        divide()
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(68)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = Look.pressable(Look.rounded(context, Color.TRANSPARENT, 0))
                isClickable = true
                isFocusable = true
                contentDescription = "$title: $detail"
                setOnClickListener { onClick() }
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(Look.text(context, title, 16f, 550))
                        addView(Look.text(context, detail, 14f, color = Look.MUTED).apply { setPadding(0, dp(5), 0, 0) })
                    },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                )
                if (needed) {
                    addView(
                        Look.text(context, "Set up", 14f, 600).apply {
                            background = Look.attention(context)
                            setPadding(dp(14), dp(8), dp(14), dp(8))
                        },
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(12) },
                    )
                }
            },
        )
    }

    private fun LinearLayout.toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
        divide()
        addView(
            Switch(context).apply {
                text = title
                textSize = 16f
                Look.style(this, 550)
                setTextColor(Color.WHITE)
                isChecked = on
                minHeight = dp(64)
                setPadding(dp(16), 0, dp(16), 0)
                setOnCheckedChangeListener { _, value -> onChange(value) }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
    }

    // ---- Dialogs ----
    private fun showServiceHelp() {
        AlertDialog.Builder(this)
            .setTitle("Phone control")
            .setMessage(
                "On the next screen, open Thumbless (it may be under Installed or Downloaded apps) and switch it on.\n\n" +
                    "While a command is running, what is on your screen is sent to the AI model you picked so it can choose the next step. Nothing is sent at other times.\n\n" +
                    "If Android says the setting is restricted: open Settings > Apps > Thumbless, use the menu at the top right, choose Allow restricted settings, then come back here.",
            )
            .setPositiveButton("Open settings") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("Not now", null)
            .show()
    }

    private fun setUpMessages() {
        if (MessageListener.instance == null) {
            AlertDialog.Builder(this)
                .setTitle("Messages and reply alerts")
                .setMessage(
                    "This lets Thumbless tell you when someone replies, and lets your computer read and answer messages.\n\n" +
                        "Android gives access to all notifications at once, but Thumbless ignores every app except the ones you pick next. " +
                        "Messages are kept in memory only.",
                )
                .setPositiveButton("Open settings") { _, _ ->
                    startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                            Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                            ComponentName(this, MessageListener::class.java).flattenToString(),
                        ),
                    )
                }
                .setNegativeButton("Not now", null)
                .show()
            return
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val sms = Telephony.Sms.getDefaultSmsPackage(this)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            // Likely messaging apps first, then everything else by name.
            .sortedWith(compareBy({ it.first != sms && MESSAGING.none { word -> word in it.first } }, { it.second.lowercase() }))
        val picked = store.messageApps.toMutableSet()
        AlertDialog.Builder(this)
            .setTitle("Read messages from")
            .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), BooleanArray(apps.size) { apps[it].first in picked }) { _, index, on ->
                if (on) picked += apps[index].first else picked -= apps[index].first
            }
            .setPositiveButton("Save") { _, _ ->
                store.messageApps = picked
                MessageListener.appsChanged()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setUpDesk() {
        val service = PhoneService.instance ?: return showServiceHelp()
        val dialog = AlertDialog.Builder(this).setTitle("Use from my computer")
        if (!store.deskOn) {
            dialog.setMessage(
                "Lets Claude on your computer read and answer messages from the apps you picked, and run commands on this phone.\n\n" +
                    "It only works over Tailscale, and each computer has to be allowed here first. Replies you send from the computer go out without asking on the phone.",
            )
                .setPositiveButton("Turn on") { _, _ ->
                    store.deskOn = true
                    service.desk.start()
                    refresh()
                    askToStayAwake()
                }
                .setNegativeButton("Cancel", null)
        } else {
            val count = store.pairedKeys.size
            dialog.setMessage("On, at port ${DeskServer.PORT}. Computers allowed: $count.")
                .setPositiveButton("Close", null)
                .setNegativeButton("Turn off") { _, _ -> store.deskOn = false; service.desk.stop(); refresh() }
                .setNeutralButton("Forget computers") { _, _ -> store.pairedKeys = emptySet() }
        }
        dialog.show()
    }

    /** Without this, Android cuts the app off from the network when the phone has been idle a while. */
    @android.annotation.SuppressLint("BatteryLife")
    private fun askToStayAwake() {
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    private fun askForKey() {
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = if (store.apiKey == null) "Key" else "Key (saved; leave empty to keep)"
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        val server = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            hint = "Server (empty for Anthropic)"
            setText(store.server.orEmpty())
        }
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, 0, pad, 0)
            addView(server)
            addView(field)
        }
        AlertDialog.Builder(this)
            .setTitle("Connect to Claude")
            .setMessage("Use your own proxy by giving its Tailscale address, such as http://pc.tailnet.ts.net:8317 and its key. For Anthropic directly, leave the server empty and use a key from platform.claude.com. The key is stored encrypted on this phone.")
            .setView(fields)
            .setPositiveButton("Save") { _, _ ->
                val key = field.text.toString().trim()
                val address = server.text.toString().trim().trimEnd('/')
                val changed = address != store.server.orEmpty()
                if (address.isNotEmpty() && !address.startsWith("https://") && !address.startsWith("http://")) {
                    Toast.makeText(this, "The server address must start with http:// or https://", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                // Never send a key saved for one server to a different one.
                if (changed) store.apiKey = null
                store.server = address.ifEmpty { null }
                if (key.isNotEmpty()) store.apiKey = key
                refresh()
            }
            .setNeutralButton("Remove") { _, _ -> store.apiKey = null; refresh() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askForContacts() {
        if (People.allowed(this)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Know who I mean")
            .setMessage("When you name someone, Thumbless looks them up in your contacts and asks if more than one person fits. Only the matching names are sent to the AI model, never numbers or the rest of your contacts.")
            .setPositiveButton("Allow") { _, _ -> requestPermissions(arrayOf(android.Manifest.permission.READ_CONTACTS), 2) }
            .setNegativeButton("Not now", null)
            .show()
    }

    // ---- Speech models ----

    private fun speechPackState() = when {
        SpeechPack.progress != null -> SpeechPack.progress!!
        SpeechPack.ready(this) -> if (store.ownDictation) "On. Works without internet" else "Downloaded, voices only"
        SpeechPack.problem != null -> "${SpeechPack.problem} Tap to try again"
        else -> "Hears you better and sounds more natural. ${SpeechPack.SIZE} download"
    }

    private fun setUpSpeechPack() {
        val dialog = AlertDialog.Builder(this).setTitle("Better speech, on this phone")
        when {
            SpeechPack.progress != null -> dialog.setMessage("${SpeechPack.progress}. You can leave this screen while it works.")
                .setPositiveButton("OK", null)
                .setNegativeButton("Cancel download") { _, _ -> SpeechPack.remove(this) }
            SpeechPack.ready(this) -> dialog
                .setMessage("Your voice is turned into text on this phone and never sent anywhere. The text of your command still goes to the AI model you picked.")
                .setPositiveButton(if (store.ownDictation) "Use the phone's dictation instead" else "Use it for dictation") { _, _ ->
                    store.ownDictation = !store.ownDictation
                    refresh()
                }
                .setNegativeButton("Remove") { _, _ ->
                    SpeechPack.remove(this)
                    if (store.voice.startsWith(Speaker.OWN)) store.voice = ""
                    column.postDelayed(::refresh, 800)
                }
                .setNeutralButton("Close", null)
            else -> dialog
                .setMessage("Downloads speech models (${SpeechPack.SIZE}, about 750 MB once unpacked) so Thumbless can listen and talk without Google or the internet. English only.")
                .setPositiveButton("Download on Wi-Fi") { _, _ -> fetchSpeech(wifiOnly = true) }
                .setNeutralButton("Use mobile data too") { _, _ -> fetchSpeech(wifiOnly = false) }
                .setNegativeButton("Not now", null)
        }
        dialog.show()
    }

    private fun fetchSpeech(wifiOnly: Boolean) {
        SpeechPack.fetch(this, wifiOnly) { store.speechProblem = ""; refresh() }
        watchDownload()
    }

    private var watching = false

    /** Keeps the percentage on screen moving. */
    private fun watchDownload() {
        if (watching || SpeechPack.progress == null) return
        watching = true
        column.postDelayed({
            watching = false
            if (!isDestroyed && hasWindowFocus()) refresh()
            if (!isDestroyed) watchDownload()
        }, 1500)
    }

    // ---- Voice ----

    private fun speaker() = speaker ?: Speaker(this, store).also { speaker = it }

    override fun onStop() {
        speaker?.close()
        speaker = null
        super.onStop()
    }

    /** "en-gb-x-gbb-network" means little to anyone, so say what it is and number it. */
    private fun voiceName(name: String): String {
        if (name.startsWith(Speaker.OWN)) return OWN_VOICES.getOrNull(name.removePrefix(Speaker.OWN).toIntOrNull() ?: -1) ?: "Natural"
        val voices = speaker().voices()
        val voice = voices.firstOrNull { it.name == name } ?: return "Chosen voice"
        val number = voices.filter { it.locale == voice.locale }.indexOf(voice) + 1
        return "${voice.locale.displayCountry.ifEmpty { voice.locale.displayName }} $number" + if (voice.isNetworkConnectionRequired) " (online)" else ""
    }

    private fun speedName(speed: Float) = SPEEDS.firstOrNull { it.first == speed }?.second ?: "normal speed"

    private fun chooseVoice() {
        val own = if (SpeechPack.ready(this)) OWN_VOICES.indices.map { Speaker.OWN + it } else emptyList()
        val voices = own + speaker().voices().map { it.name }
        if (voices.isEmpty()) {
            Toast.makeText(this, "Voices are still loading, or none are installed. Try again in a moment.", Toast.LENGTH_LONG).show()
            return
        }
        val before = store.voice
        val names = listOf("Most natural available") + voices.map(::voiceName)
        AlertDialog.Builder(this)
            .setTitle("Voice")
            .setSingleChoiceItems(names.toTypedArray(), voices.indexOf(before) + 1) { _, index ->
                store.voice = if (index == 0) "" else voices[index - 1]
                speaker().say("Done. I sent it, and I'll tell you when they reply.")
            }
            .setPositiveButton("Save") { _, _ -> refresh() }
            .setNeutralButton("Speed") { _, _ -> chooseSpeed() }
            .setNegativeButton("Cancel") { _, _ -> store.voice = before; refresh() }
            .setOnCancelListener { store.voice = before; refresh() }
            .show()
    }

    private fun chooseSpeed() {
        AlertDialog.Builder(this)
            .setTitle("Speed")
            .setSingleChoiceItems(SPEEDS.map { it.second.replaceFirstChar(Char::uppercase) }.toTypedArray(), SPEEDS.indexOfFirst { it.first == store.voiceSpeed }) { _, index ->
                store.voiceSpeed = SPEEDS[index].first
                speaker().say("This is how fast I'll talk.")
            }
            .setPositiveButton("Save") { _, _ -> refresh() }
            .show()
    }

    /** The phone's own screen for picking a speech service and downloading languages. */
    private fun openVoiceInput() = try {
        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    } catch (e: android.content.ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    private fun chooseModel() {
        AlertDialog.Builder(this)
            .setTitle("Model")
            .setItems(store.models().map { it.second }.toTypedArray()) { _, index ->
                store.model = store.models()[index].first
                refresh()
            }
            .show()
    }

    private fun showLessons() {
        AlertDialog.Builder(this)
            .setTitle("What it has learned")
            .setMessage(
                listOf(store.routes().joinToString("\n") { "• ${it.purpose} (${it.steps.size} steps)" }, store.lessonsText())
                    .filter { it.isNotEmpty() }.joinToString("\n\n")
                    .ifEmpty { "Nothing yet. After a command works, it saves the quickest way to do it again." },
            )
            .setPositiveButton("OK", null)
            .setNeutralButton("Forget all") { _, _ -> store.clearLessons(); store.clearRoutes(); refresh() }
            .show()
    }

    companion object {
        private val OWN_VOICES = List(5) { "Natural woman ${it + 1}" } + List(5) { "Natural man ${it + 1}" }

        private val SPEEDS = listOf(0.85f to "slower", 1f to "normal speed", 1.15f to "a bit faster", 1.3f to "faster", 1.5f to "much faster")
        private val MESSAGING = listOf("whatsapp", "messag", "telegram", "signal", "securesms", "discord", "slack", "viber", "wechat", "tencent.mm")
    }
}
