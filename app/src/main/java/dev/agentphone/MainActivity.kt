package dev.agentphone

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Where the user speaks or types a command, and does the one-time setup. */
class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var command: EditText
    private lateinit var status: TextView
    private lateinit var serviceButton: Button
    private lateinit var keyButton: Button
    private lateinit var modelButton: Button
    private lateinit var messagesButton: Button
    private lateinit var deskButton: Button
    private var recognizer: SpeechRecognizer? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        store = Store(this)
        val pad = (20 * resources.displayMetrics.density).toInt()

        status = TextView(this).apply { textSize = 16f; setPadding(0, 0, 0, pad / 2) }
        command = EditText(this).apply {
            hint = "What should I do?"
            minLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        serviceButton = button("") { showServiceHelp() }
        keyButton = button("") { askForKey() }
        modelButton = button("") { chooseModel() }
        messagesButton = button("") { setUpMessages() }
        deskButton = button("") { setUpDesk() }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(status)
            addView(command)
            addView(button("🎤  Speak") { listen() })
            addView(button("Do it") { submit(command.text.toString()) })
            addView(TextView(context).apply { text = "Setup"; textSize = 18f; setPadding(0, pad, 0, pad / 2) })
            addView(serviceButton)
            addView(keyButton)
            addView(modelButton)
            addView(messagesButton)
            addView(deskButton)
            addView(toggle("Ask me before sending, paying or deleting", store.askFirst) { store.askFirst = it })
            addView(toggle("Read answers aloud", store.speak) { store.speak = it })
            addView(button("What it has learned") { showLessons() })
        }
        setContentView(
            ScrollView(this).apply {
                addView(column)
                setOnApplyWindowInsetsListener { view, insets ->
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    WindowInsets.CONSUMED
                }
            },
        )
        if (state == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        if (intent.action == ACTION_LISTEN) listen()
    }

    override fun onResume() {
        super.onResume()
        PhoneService.instance?.overlay?.dismissResult()
        refresh()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        super.onDestroy()
    }

    private fun refresh() {
        val on = PhoneService.instance != null
        serviceButton.text = if (on) "Phone control: on" else "1. Turn on phone control"
        keyButton.text = if (store.apiKey != null) "Claude connection: " + (store.server ?: "Anthropic") else "2. Connect to Claude"
        modelButton.text = "Model: " + (Store.MODELS.firstOrNull { it.first == store.model }?.second ?: store.model)
        val reading = store.messageApps.size
        messagesButton.text = when {
            MessageListener.instance == null -> "Messages and reply alerts: off"
            reading == 0 -> "Messages: pick apps"
            else -> "Messages: reading $reading app" + if (reading == 1) "" else "s"
        }
        deskButton.text = "Use from my computer: " + if (store.deskOn) "on" else "off"
        status.text = if (on && store.apiKey != null) "Ready." else "Finish the setup below first."
    }

    private fun submit(text: String) {
        val service = PhoneService.instance
        when {
            text.isBlank() -> status.text = "Say or type what you want first."
            service == null -> showServiceHelp()
            store.apiKey == null -> askForKey()
            else -> {
                command.setText("")
                service.agent.start(text.trim())
                moveTaskToBack(true)
            }
        }
    }

    // ---- Voice ----

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "This phone has no speech recognition service. Type instead, or use the keyboard's mic."
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { status.text = "Listening…" }
                override fun onPartialResults(results: Bundle) { best(results)?.let { command.setText(it) } }
                override fun onResults(results: Bundle) {
                    val heard = best(results)
                    if (heard.isNullOrBlank()) {
                        status.text = "I didn't catch that."
                    } else {
                        command.setText(heard)
                        submit(heard)
                    }
                }
                override fun onError(error: Int) {
                    status.text = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that."
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs the internet."
                        else -> "Speech recognition failed (code $error). You can type instead."
                    }
                }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(level: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { status.text = "Working out what you said…" }
                override fun onEvent(type: Int, params: Bundle?) {}
            })
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    // Multi-step commands have pauses in them; don't cut the user off at the first one.
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500)
                    .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500),
            )
        }
    }

    private fun best(results: Bundle) = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
        else status.text = "Without the microphone you can still type commands."
    }

    // ---- Setup ----

    private fun showServiceHelp() {
        AlertDialog.Builder(this)
            .setTitle("Phone control")
            .setMessage(
                "On the next screen, open Agent Phone (it may be under Installed or Downloaded apps) and switch it on.\n\n" +
                    "While a command is running, what is on your screen is sent to Anthropic so Claude can choose the next step. Nothing is sent at other times.\n\n" +
                    "If Android says the setting is restricted: open Settings > Apps > Agent Phone, use the menu at the top right, choose Allow restricted settings, then come back here.",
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
                    "This lets Agent Phone tell you when someone replies, and lets your computer read and answer messages.\n\n" +
                        "Android gives access to all notifications at once, but Agent Phone ignores every app except the ones you pick next. " +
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
                MessageListener.forget() // Drop anything held from an app that was just unticked.
                store.messageApps = picked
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
                    status.text = "The server address must start with http:// or https://"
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

    private fun chooseModel() {
        AlertDialog.Builder(this)
            .setTitle("Model")
            .setItems(Store.MODELS.map { it.second }.toTypedArray()) { _, index ->
                store.model = Store.MODELS[index].first
                refresh()
            }
            .show()
    }

    private fun showLessons() {
        AlertDialog.Builder(this)
            .setTitle("What it has learned")
            .setMessage(store.lessonsText().ifEmpty { "Nothing yet. It saves tips when an app took some finding." })
            .setPositiveButton("OK", null)
            .setNeutralButton("Forget all") { _, _ -> store.clearLessons() }
            .show()
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        isChecked = on
        minHeight = (48 * resources.displayMetrics.density).toInt()
        setOnCheckedChangeListener { _, value -> onChange(value) }
    }

    companion object {
        const val ACTION_LISTEN = "dev.agentphone.LISTEN"
        private val MESSAGING = listOf("whatsapp", "messag", "telegram", "signal", "securesms", "discord", "slack", "viber", "wechat", "tencent.mm")
    }
}
