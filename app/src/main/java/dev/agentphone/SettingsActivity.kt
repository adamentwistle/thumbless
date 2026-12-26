package dev.agentphone

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.Telephony
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import dev.agentphone.Look.onPress
import dev.agentphone.Look.put

/** Permissions, the AI connection, and what the agent may do without asking. */
class SettingsActivity : Activity() {
    private lateinit var store: Store
    private lateinit var column: LinearLayout
    private lateinit var connect: Connect
    private var speaker: Speaker? = null

    /** Android stops showing the request after two refusals, so a second tap goes to its settings page. */
    private var shouldAskForNotices = true

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        connect = Connect(this, store, ::refresh)
        window.setDecorFitsSystemWindows(false)
        column = Look.column(this)
        setContentView(Look.page(this, "Settings", column, ::finish))
        refresh()
        for (i in 0 until column.childCount) Look.arrive(column.getChildAt(i), i / 2)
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
        val control = PhoneService.instance != null
        val connected = store.apiKey != null
        val contacts = People.allowed(this)
        val apps = store.messageApps.size
        val ownSpeech = SpeechPack.ready(this)
        group("Essentials") {
            row("Phone control", if (control) "On" else "Lets it tap and type for you", needed = !control) { connect.phoneControl() }
            row("AI connection", if (connected) (if (store.provider == Provider.OWN) store.server.orEmpty().substringAfter("://") else store.provider.title) else "The model that works out each step", needed = !connected) { connect.connection() }
            row("Model", store.modelName()) { connect.model() }
        }
        group("Safety") {
            toggle("Ask before it sends, pays or deletes", store.askFirst) { store.askFirst = it }
            row(
                "Know who I mean", if (contacts) "On. It asks when two people share a name" else "Checks your contacts, so it can ask which Sam",
                needed = !contacts,
            ) { connect.contacts() }
            val notices = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
            row("Questions in notifications", if (notices) "On. You can answer from a watch too" else "Lets you answer from a watch too") {
                if (notices || !shouldAskForNotices) startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                else requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4)
                shouldAskForNotices = false
            }
        }
        group("Voice") {
            toggle("Read answers aloud", store.speak) { store.speak = it }
            row("Voice", (if (store.voice.isEmpty()) "Most natural available" else voiceName(store.voice)) + ", " + speedName(store.voiceSpeed).lowercase()) { chooseVoice() }
            row("Better speech, on this phone", speechPackState()) { setUpSpeechPack() }
            if (store.speechProblem.isNotEmpty() && !(ownSpeech && store.ownDictation)) row("Dictation isn't working", store.speechProblem) { openVoiceInput() }
        }
        group("Hands-free") {
            row(
                "“Hey Thumbless”",
                when {
                    !store.wakeOn -> "Start by voice, without touching the phone"
                    !SpeechPack.wakeReady(this@SettingsActivity) -> SpeechPack.wake.progress ?: ((SpeechPack.wake.problem ?: "Not downloaded yet.") + " Tap to try again")
                    checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED -> "Needs the microphone. Tap to allow it"
                    else -> "On. " + store.wakeWhen.title
                },
            ) { setUpWake() }
            val assistant = getSystemService(android.app.role.RoleManager::class.java).isRoleHeld(android.app.role.RoleManager.ROLE_ASSISTANT)
            row("Hold the power button", if (assistant) "Thumbless is your phone's assistant" else "Make Thumbless your phone's assistant") { setUpAssistant() }
        }
        group("Memory") {
            val known = store.routes().size
            row("What it knows", if (known == 0) "Nothing yet. It learns as you use it" else if (known == 1) "1 thing it can do faster" else "$known things it can do faster") {
                startActivity(Intent(this@SettingsActivity, KnownActivity::class.java))
            }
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
            row("Catch me up", if (store.catchUp) "On. Ask “what did I miss?”" else "Off. Sums up what you missed when you ask") { setUpCatchUp() }
            val routines = store.routines().count { it.live(java.time.ZonedDateTime.now()) }
            row("Routines", if (store.routinesPaused) "Paused" else if (routines == 0) "Things to do at a time, or when someone writes" else if (routines == 1) "1 is on" else "$routines are on") {
                startActivity(Intent(this@SettingsActivity, RoutinesActivity::class.java))
            }
            row("Use from my computer", if (store.deskOn) "On" else "Off") { setUpDesk() }
        }
        column.put(
            Look.column(this) {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(Mark(context, 30).apply { alpha = 0.55f })
                put(
                    Look.text(context, "Thumbless " + packageManager.getPackageInfo(packageName, 0).versionName, 13f, 480, Look.MUTED)
                        .apply { gravity = Gravity.CENTER_HORIZONTAL },
                    10,
                )
            },
            40,
        )
    }

    // ---- Rows ----

    private fun group(title: String, fill: LinearLayout.() -> Unit) {
        column.put(Look.text(this, title, 14f, 550, Look.MUTED).apply { setPadding(dp(4), 0, 0, 0); isAccessibilityHeading = true }, 32)
        column.put(
            Look.column(this) {
                background = Look.glass(context, 26)
                clipToOutline = true
                fill()
            },
            12,
        )
    }

    private fun LinearLayout.divide() {
        if (childCount > 0) {
            addView(
                View(context).apply { setBackgroundColor(Look.LINE) },
                LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { leftMargin = dp(18); rightMargin = dp(18) },
            )
        }
    }

    private fun LinearLayout.row(title: String, detail: String, needed: Boolean = false, onClick: () -> Unit) {
        divide()
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(70)
                setPadding(dp(18), dp(13), dp(14), dp(13))
                background = Look.pressable(Look.rounded(context, Color.TRANSPARENT, 0))
                isClickable = true
                isFocusable = true
                contentDescription = "$title: $detail"
                setOnClickListener { onClick() }
                addView(
                    Look.column(context) {
                        addView(Look.text(context, title, 16.5f, 550))
                        put(Look.text(context, detail, 14f, 430, Look.MUTED).apply { setLineSpacing(0f, 1.15f) }, 5)
                    },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                )
                if (needed) {
                    addView(
                        Look.text(context, "Set up", 14f, 600, Look.INK).apply {
                            background = Look.rounded(context, Color.WHITE, 18)
                            setPadding(dp(14), dp(9), dp(14), dp(9))
                        },
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(12) },
                    )
                } else {
                    addView(ImageView(context).apply { setImageResource(R.drawable.ic_next); alpha = 0.4f }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { leftMargin = dp(12) })
                }
            },
        )
    }

    private fun LinearLayout.toggle(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
        divide()
        addView(Look.toggle(context, title, on, onChange), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    // ---- Messages and computer ----

    private fun setUpMessages() {
        if (MessageListener.instance == null) {
            Sheet(
                this, "Messages and reply alerts",
                "Thumbless can tell you when someone replies, and let your computer read and answer messages.\n\n" +
                    "Android gives access to all notifications at once, but Thumbless ignores every app except the ones you pick next. Messages are kept in memory only.",
            ).button("Open Android settings", Look.Kind.SOLID) {
                startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(
                        Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                        ComponentName(this, MessageListener::class.java).flattenToString(),
                    ),
                )
            }.button("Not now").show()
            return
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val sms = Telephony.Sms.getDefaultSmsPackage(this)
        val picked = store.messageApps.toMutableSet()
        val (likely, others) = packageManager.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .filter { it.first != packageName }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
            .partition { it.first == sms || it.first in picked || MESSAGING.any { word -> word in it.first } }
        val sheet = Sheet(this, "Read messages from", "Everything else is ignored.")
        val icons = mutableListOf<Pair<String, ImageView>>()
        fun list(apps: List<Pair<String, String>>) = apps.forEach { (pkg, label) ->
            sheet.body.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(24), 0, dp(8), 0)
                    val icon = ImageView(context).also { icons += pkg to it }
                    addView(icon, LinearLayout.LayoutParams(dp(34), dp(34)))
                    addView(Look.toggle(context, label, pkg in picked) { on -> if (on) picked += pkg else picked -= pkg }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                },
            )
        }
        list(likely)
        sheet.heading("Other apps")
        list(others)
        sheet.button("Save", Look.Kind.SOLID) {
            store.messageApps = picked
            MessageListener.appsChanged()
            refresh()
        }.show()
        // There can be a hundred of these, so they fill in while the list is already usable.
        kotlin.concurrent.thread {
            for ((pkg, view) in icons) {
                if (!sheet.isShowing) break
                val icon = try { packageManager.getApplicationIcon(pkg) } catch (e: android.content.pm.PackageManager.NameNotFoundException) { continue }
                runOnUiThread { view.setImageDrawable(icon) }
            }
        }
    }

    private fun setUpCatchUp() {
        if (MessageListener.instance == null || store.messageApps.isEmpty()) return setUpMessages()
        val sheet = Sheet(
            this, "Catch me up",
            "Ask “what did I miss?” to hear who needs an answer and what can wait, with replies ready to send.\n\n" +
                "When you ask, or a routine you made does, messages you haven't seen go to ${store.providerName} to be summed up. If you ask about one person, their recent messages go too. Sign-in codes are hidden first. " +
                "It only knows about messages that came in as notifications while Thumbless was running.",
        )
        if (store.catchUp) sheet.button("Done", Look.Kind.SOLID).button("Turn off", Look.Kind.DANGER) { store.catchUp = false; refresh() }
        else sheet.button("Turn on", Look.Kind.SOLID) { store.catchUp = true; refresh() }.button("Not now")
        sheet.show()
    }

    private fun setUpDesk() {
        val service = PhoneService.instance ?: return connect.phoneControl()
        if (!store.deskOn) {
            Sheet(
                this, "Use from my computer",
                "Lets Fingerless or Claude on your computer read and answer messages from the apps you picked, and run commands on this phone.\n\n" +
                    "It only works over Tailscale, and each computer has to be allowed here first. Replies you send from the computer go out without asking on the phone.",
            ).button("Turn on", Look.Kind.SOLID) {
                store.deskOn = true
                service.desk.start()
                refresh()
                askToStayAwake()
            }.button("Not now").show()
            return
        }
        val count = store.pairedKeys.size
        val sheet = Sheet(
            this, "Use from my computer",
            "On, at port ${DeskServer.PORT}. " + when (count) { 0 -> "No computer has been let in yet."; 1 -> "1 computer is allowed in."; else -> "$count computers are allowed in." } +
                (store.computer()?.let { " This phone can use ${it.name}: just mention your computer in a command." } ?: ""),
        )
        sheet.body.addView(
            Look.column(this) {
                setPadding(dp(6), 0, dp(8), 0)
                addView(Look.toggle(context, "Answer its questions from the computer", store.deskApprove) { store.deskApprove = it })
            },
        )
        sheet.note("When this is on, Claude passes your yes or no to the phone. It is told never to answer for you, but nothing on the phone can check that.", 0)
        if (count > 0) sheet.button("Forget computers") { store.pairedKeys = emptySet(); store.saveComputer(null, null) }
        sheet.button("Turn off", Look.Kind.DANGER) { store.deskOn = false; service.desk.stop(); refresh() }.show()
    }

    /** Without this, Android cuts the app off from the network when the phone has been idle a while. */
    @android.annotation.SuppressLint("BatteryLife")
    private fun askToStayAwake() {
        if (getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    // ---- Speech models ----

    private fun speechPackState() = when {
        SpeechPack.speech.progress != null -> SpeechPack.speech.progress!!
        SpeechPack.ready(this) -> if (store.ownDictation) "On. Works without internet" else "Downloaded, voices only"
        SpeechPack.speech.problem != null -> "${SpeechPack.speech.problem} Tap to try again"
        else -> "Hears you better and sounds more natural. ${SpeechPack.SIZE} download"
    }

    private fun setUpSpeechPack() {
        val title = "Better speech"
        when {
            SpeechPack.speech.progress != null -> Sheet(this, title, "${SpeechPack.speech.progress}. You can leave this screen while it works.")
                .button("Carry on", Look.Kind.SOLID)
                .apply { if (SpeechPack.speech.wifiOnly) button("Use mobile data too") { SpeechPack.speech.wifiOnly = false } }
                .button("Cancel download", Look.Kind.DANGER) { SpeechPack.speech.remove(this) }
            SpeechPack.ready(this) -> Sheet(
                this, title,
                "Your voice is turned into text on this phone and never sent anywhere. The text of your command still goes to the AI model you picked.",
            )
                .button(if (store.ownDictation) "Use the phone's dictation instead" else "Use it for dictation") {
                    store.ownDictation = !store.ownDictation
                    refresh()
                }
                .button("Remove the download", Look.Kind.DANGER) {
                    SpeechPack.speech.remove(this)
                    if (store.voice.startsWith(Speaker.OWN)) store.voice = ""
                    column.postDelayed(::refresh, 800)
                }
            else -> Sheet(
                this, title,
                "Hears you better and sounds more natural, without Google or the internet. ${SpeechPack.SIZE} to download, about 750 MB once unpacked. English only.",
            )
                .button("Download on Wi-Fi", Look.Kind.SOLID) { fetchSpeech(wifiOnly = true) }
                .button("Use mobile data too") { fetchSpeech(wifiOnly = false) }
        }.show()
    }

    private fun fetchSpeech(wifiOnly: Boolean) {
        SpeechPack.speech.fetch(this, wifiOnly) { store.speechProblem = ""; refresh() }
        watchDownload()
    }

    private var watching = false

    /** Keeps the percentage on screen moving. */
    private fun watchDownload() {
        if (watching || (SpeechPack.speech.progress == null && SpeechPack.wake.progress == null)) return
        watching = true
        column.postDelayed({
            watching = false
            if (!isDestroyed && hasWindowFocus()) refresh()
            if (!isDestroyed) watchDownload()
        }, 1500)
    }

    // ---- Hands-free ----

    private fun setUpWake() {
        val allowed = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (store.wakeOn && SpeechPack.wakeReady(this) && allowed) {
            val sheet = Sheet(this, "“Hey Thumbless”", "When should it listen?")
            for (choice in Wake.Companion.When.entries) {
                sheet.choice(choice.title, choice.about, choice == store.wakeWhen) {
                    store.wakeWhen = choice
                    sheet.dismiss()
                    wakeChanged()
                }
            }
            sheet.button("Turn off", Look.Kind.DANGER) { store.wakeOn = false; wakeChanged() }.show()
            return
        }
        val sheet = Sheet(
            this, "“Hey Thumbless”",
            "Say it, then what you want, in one go or after the taps you hear. When it has a question, just answer out loud.\n\n" +
                "It listens on the phone and keeps nothing. Nothing is sent anywhere until you have said the phrase. Android shows its microphone dot the whole time, and it uses some battery.",
        )
        if (!SpeechPack.ready(this)) sheet.note("Works best with Better speech, just above. Without it, wait for the taps before you talk.", 0)
        sheet.button(if (SpeechPack.wakeReady(this)) "Turn on" else "Turn on (${SpeechPack.WAKE_SIZE} download)", Look.Kind.SOLID) {
            store.wakeOn = true
            if (!allowed) requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 3)
            if (!SpeechPack.wakeReady(this)) {
                SpeechPack.wake.fetch(this, wifiOnly = false) { wakeChanged() }
                watchDownload()
            }
            wakeChanged()
        }.button("Not now").show()
    }

    private fun wakeChanged() {
        PhoneService.instance?.wakeChanged()
        refresh()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) = wakeChanged()

    private fun setUpAssistant() = Sheet(
        this, "Hold the power button",
        "On the next screen, choose Thumbless as the digital assistant app. Then holding the power button, or swiping up from a bottom corner, starts it listening.\n\n" +
            "It replaces the assistant you have now, such as Gemini. On some phones the power button has its own setting to change too.",
    ).button("Open Android settings", Look.Kind.SOLID) { openVoiceInput() }.button("Not now").show()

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

    private fun speedName(speed: Float) = SPEEDS.firstOrNull { it.first == speed }?.second ?: "Normal"

    private fun chooseVoice() {
        val own = if (SpeechPack.ready(this)) OWN_VOICES.indices.map { Speaker.OWN + it } else emptyList()
        val phone = speaker().voices().map { it.name }
        val sheet = Sheet(this, "Voice", "Tap one to hear it.")
        fun fill() {
            sheet.body.removeAllViews()
            sheet.body.addView(
                LinearLayout(this).apply {
                    setPadding(dp(20), dp(2), dp(20), dp(12))
                    for ((speed, name) in SPEEDS) {
                        val on = speed == store.voiceSpeed
                        addView(
                            Look.text(context, name, 14f, 570, if (on) Look.INK else Color.WHITE).apply {
                                gravity = Gravity.CENTER
                                minHeight = dp(44)
                                background = Look.pressable(Look.rounded(context, if (on) Color.WHITE else Look.CARD, 22))
                                contentDescription = "Speed: $name" + if (on) ", chosen" else ""
                                onPress { store.voiceSpeed = speed; speaker().say("This is how fast I'll talk."); fill() }
                            },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) },
                        )
                    }
                },
            )
            fun voice(id: String, name: String, about: String) = sheet.choice(name, about, store.voice == id) {
                store.voice = id
                speaker().say("Done. I sent it, and I'll tell you when they reply.")
                fill()
            }
            voice("", "Automatic", "The most natural voice available")
            if (own.isNotEmpty()) sheet.heading("On this phone")
            own.forEachIndexed { index, id -> voice(id, voiceName(id), if (index < 5) "Woman" else "Man") }
            if (phone.isNotEmpty()) sheet.heading("From Android")
            phone.forEach { voice(it, voiceName(it), "") }
        }
        fill()
        sheet.button("Done", Look.Kind.SOLID)
        sheet.setOnDismissListener { refresh() }
        sheet.show()
    }

    /** The phone's own screen for picking a speech service and downloading languages. */
    private fun openVoiceInput() = try {
        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    } catch (e: android.content.ActivityNotFoundException) {
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }

    companion object {
        /** Named after birds, five women then five men, in the order the speech model numbers them. */
        private val OWN_VOICES = listOf("Wren", "Lark", "Linnet", "Dove", "Merle", "Finch", "Rook", "Heron", "Martin", "Jay")

        private val SPEEDS = listOf(0.85f to "Slow", 1f to "Normal", 1.15f to "Brisk", 1.3f to "Fast", 1.5f to "Rapid")
        private val MESSAGING = listOf("whatsapp", "messag", "telegram", "signal", "securesms", "discord", "slack", "viber", "wechat", "tencent.mm")
    }
}
