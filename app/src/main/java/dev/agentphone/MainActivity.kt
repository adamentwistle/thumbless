package dev.agentphone

import android.Manifest
import android.animation.ValueAnimator
import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewAnimationUtils
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.agentphone.Look.onPress
import dev.agentphone.Look.put
import dev.agentphone.Look.space
import java.time.LocalTime
import kotlin.math.hypot

/** Home: say or type a command, pick something it already knows how to do, or see how the last one went. */
class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var connect: Connect
    private lateinit var input: EditText
    private lateinit var go: ImageView
    private lateinit var bar: LinearLayout
    private lateinit var middle: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var listening: FrameLayout
    private lateinit var light: LightView
    private lateinit var hand: Mark
    private lateinit var heard: TextView
    private lateinit var hint: TextView
    private lateinit var done: ImageView
    private var dictation: Listener? = null
    private lateinit var home: View

    /** Woken by voice, so the rest is done by voice too. */
    private var handsFree = false

    /** Showing over a locked screen, where only the listening screen may be seen, never what was said before. */
    private var guest = false

    /** What the middle of the screen shows now, so it is only rebuilt and animated when that changes. */
    private var shown: Any? = null

    /** Where the step it is on now is shown, and for which command. */
    private var workingLabel: TextView? = null
    private var workingOn: Pair<Int, String>? = null

    /** The commands whose steps are unfolded. */
    private val unfolded = mutableSetOf<String>()

    /** Room for the headline and the cards side by side, as on an unfolded phone. */
    private val wide get() = resources.configuration.screenWidthDp >= 720

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        connect = Connect(this, store) { refresh() }
        window.setDecorFitsSystemWindows(false)
        val root = FrameLayout(this)
        root.addView(LightView(this, LightView.HOME, LightView.SLOW), MATCH_PARENT, MATCH_PARENT)
        home = home()
        root.addView(home, MATCH_PARENT, MATCH_PARENT)
        listening = listeningScreen()
        root.addView(listening, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
        // Folding or unfolding the phone rebuilds the screen; keep what was typed.
        saved?.getString("typed")?.let(input::setText)
        if (saved == null) handle(intent)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("typed", input.text.toString())
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        when (intent.action) {
            ACTION_LISTEN -> { handsFree = false; listen() }
            ACTION_WAKE, Intent.ACTION_ASSIST -> {
                // A cold start can deliver the same request twice, and the second would cut off what is being said.
                if (SystemClock.elapsedRealtime() - wokenAt < 1500) return
                wokenAt = SystemClock.elapsedRealtime()
                handsFree = intent.action == ACTION_WAKE
                guest = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                setShowWhenLocked(guest)
                setTurnScreenOn(true)
                home.visibility = if (guest) View.INVISIBLE else View.VISIBLE
                if (handsFree) Chime.play()
                listen()
            }
            // Only fills in the box. Nothing runs until the user presses send.
            ACTION_FILL -> intent.getStringExtra("say")?.let { say -> input.post { fill(say.take(500)) } }
        }
    }

    override fun onResume() {
        super.onResume()
        visible = true
        PhoneService.instance?.overlay?.dismissResult()
        PhoneService.instance?.agent?.onLog = { runOnUiThread { if (!isDestroyed) refresh() } }
        PhoneService.instance?.agent?.getReady()
        refresh()
        if (!ready() && !store.welcomed) {
            store.welcomed = true
            openSetup()
        }
    }

    override fun onPause() {
        visible = false
        PhoneService.instance?.agent?.onLog = null
        super.onPause()
    }

    override fun onStop() {
        stopListening()
        super.onStop()
    }

    private fun dp(value: Number) = Look.dp(this, value)

    private fun ready() = PhoneService.instance != null && store.apiKey != null

    // ---- Home ----

    private fun home(): View {
        bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        middle = Look.column(this)
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            // Text slides away under the top bar instead of being cut by a hard line.
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(28))
            addView(middle)
        }
        val column = Look.column(this) {
            addView(bar)
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(
                inputBar(),
                LinearLayout.LayoutParams(minOf(dp(640), resources.displayMetrics.widthPixels - dp(28)), WRAP_CONTENT)
                    .apply { topMargin = dp(12); gravity = Gravity.CENTER_HORIZONTAL },
            )
        }
        return FrameLayout(this).apply {
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top + dp(8), bars.right, bars.bottom + dp(10))
                insets
            }
            addView(column, MATCH_PARENT, MATCH_PARENT)
        }
    }

    private fun inputBar() = LinearLayout(this).apply {
        gravity = Gravity.BOTTOM
        background = Look.glass(context, 32)
        setPadding(dp(20), dp(7), dp(7), dp(7))
        input = EditText(context).apply {
            hint = "Tell your phone what to do"
            textSize = 16.5f
            setTextColor(Color.WHITE)
            setHintTextColor(Look.MUTED)
            background = null
            minHeight = dp(50)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), dp(12), dp(12))
            // Wraps long commands, but the keyboard's action key still sends.
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_SEND
            isSingleLine = false
            setHorizontallyScrolling(false)
            maxLines = 5
            setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
            Look.style(this, 460)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_SEND) submit(text.toString())
                action == EditorInfo.IME_ACTION_SEND
            }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(text: Editable) = showGo()
                override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        go = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(Look.INK)
            background = Look.pressable(Look.rounded(context, Color.WHITE, 25), Color.argb(40, 4, 7, 20))
            onPress { handsFree = false; if (input.text.isBlank()) listen() else submit(input.text.toString()) }
        }
        addView(go, LinearLayout.LayoutParams(dp(50), dp(50)))
        showGo()
    }

    private fun showGo() {
        val icon = if (input.text.isNotBlank()) R.drawable.ic_send else R.drawable.ic_mic
        if (go.tag == icon) return
        val first = go.tag == null
        go.tag = icon
        go.contentDescription = if (icon == R.drawable.ic_send) "Do it" else "Speak"
        go.setImageResource(icon)
        if (first) return
        go.rotation = if (icon == R.drawable.ic_send) 40f else -40f
        go.animate().rotation(0f).setDuration(380).setInterpolator(Look.EASE).start()
    }

    private fun refresh() {
        val log = PhoneService.instance?.agent?.log.orEmpty()
        // Another step of the same command only changes its words, so whatever is being read or scrolled to stays put.
        workingLabel?.takeIf { it.isAttachedToWindow && log.isNotEmpty() && workingOn == log.size to log.last().command && log.last().answer == null }?.let {
            log.last().steps.lastOrNull()?.let(it::setText)
            return
        }
        workingLabel = null
        showTop(log)
        val known = store.routes().asReversed().filter { it.say.isNotBlank() }
        val missed = if (MessageListener.instance == null) 0 else MessageListener.inbox.missed().size
        val now: Any = if (log.isEmpty()) Triple(greeting(), missed, known.map { it.name to it.say }) else log.size to (log.last().answer == null)
        if (log.isEmpty()) {
            if (now != shown) showGreeting(known, missed)
        } else {
            showLog(log, arrived = now != shown)
        }
        shown = now
    }

    private fun showTop(log: List<Agent.Exchange>) {
        bar.removeAllViews()
        bar.setPadding(dp(18), 0, dp(18), 0)
        bar.addView(Look.round(this, R.drawable.ic_menu, "Settings") { startActivity(Intent(this, SettingsActivity::class.java)) })
        if (ready()) {
            bar.addView(
                Look.pill(this, store.modelName()) { connect.model() }.apply {
                    contentDescription = "Model: ${store.modelName()}. Change"
                    setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_down, 0)
                    compoundDrawablePadding = dp(2)
                    setPaddingRelative(dp(18), dp(8), dp(10), dp(8))
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, dp(48)).apply { leftMargin = dp(10) },
            )
        }
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (!ready()) {
            bar.addView(Look.pill(this, "Finish setup", solid = true) { openSetup() })
        } else if (log.isNotEmpty() && log.last().answer != null) {
            bar.addView(
                Look.round(this, R.drawable.ic_plus, "Start fresh") {
                    PhoneService.instance?.agent?.startFresh()
                    unfolded.clear()
                    refresh()
                },
            )
        }
    }

    private fun greeting() = when (LocalTime.now().hour) {
        in 5..11 -> "Good morning."
        in 12..17 -> "Good afternoon."
        else -> "Good evening."
    }

    private fun showGreeting(known: List<Route>, missed: Int) {
        middle.removeAllViews()
        middle.setPadding(dp(18), 0, dp(18), 0)
        val headline = Look.headline(this, "${greeting()}\nWhat shall I do?", if (wide) 52f else 42f)

        // What it has learned comes first, newest at the front, then ideas to fill the space.
        val news = if (missed == 0) emptyList() else listOf(Idea(R.drawable.ic_chat, "What did I miss?", if (missed == 1) "1 new message" else "$missed new messages", runs = true))
        val ideas = (news + known.map { Idea(R.drawable.ic_bolt, it.say, "${it.steps.size} steps, learned") } + IDEAS).take(4)
        val cards = Look.column(this)
        cards.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(Look.text(context, "Try saying", 14f, 550, Look.MUTED), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(4) })
                if (known.isNotEmpty()) {
                    addView(
                        Look.text(context, "All it knows", 14f, 570, Look.SKY).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            minHeight = dp(44)
                            setPadding(dp(12), 0, dp(4), 0)
                            onPress { startActivity(Intent(context, KnownActivity::class.java)) }
                        },
                    )
                }
            },
            LinearLayout.LayoutParams(MATCH_PARENT, dp(44)),
        )
        val views = ideas.map(::card)
        views.chunked(2).forEachIndexed { index, pair ->
            cards.put(
                LinearLayout(this).apply {
                    pair.forEachIndexed { side, view -> addView(view, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (side > 0) leftMargin = dp(10) }) }
                },
                if (index == 0) 2 else 10,
            )
        }
        if (wide) {
            middle.addView(
                LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(headline, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(22); rightMargin = dp(24) })
                    addView(cards, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(14) })
                },
                LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
            )
        } else {
            headline.gravity = Gravity.CENTER_VERTICAL
            headline.setPadding(dp(4), dp(28), 0, dp(28))
            middle.addView(headline, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            middle.addView(cards)
        }
        Look.arrive(headline)
        Look.arrive(cards.getChildAt(0), 1)
        views.forEachIndexed { index, view -> Look.arrive(view, index + 2) }
    }

    /** [runs] means there is nothing to fill in, so a tap does it straight away. */
    private class Idea(val icon: Int, val say: String, val note: String, val runs: Boolean = false)

    /** The words to say, with the parts to change in colour. */
    private fun card(idea: Idea) = Look.column(this) {
        background = Look.pressable(Look.glass(context, 24))
        setPadding(dp(16), dp(16), dp(14), dp(14))
        minimumHeight = dp(126)
        contentDescription = Look.sentence(idea.say).toString()
        onPress { if (idea.runs) submit(idea.say, stay = true) else fill(idea.say) }
        addView(
            Look.text(context, Look.sentence(idea.say), 16f, 540).apply {
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(0f, 1.16f)
            },
        )
        addView(View(context), LinearLayout.LayoutParams(1, dp(14), 1f))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(context).apply { setImageResource(idea.icon); setColorFilter(Look.MUTED) }, LinearLayout.LayoutParams(dp(16), dp(16)))
                addView(Look.text(context, idea.note, 13f, 480, Look.MUTED).apply { setPadding(dp(6), 0, 0, 0) })
            },
        )
    }

    /** Puts a half-written command in the box with its first {blank} selected, ready to type over. */
    private fun fill(say: String) {
        input.setText(say)
        input.requestFocus()
        val start = say.indexOf('{')
        val end = say.indexOf('}', maxOf(start, 0))
        if (start >= 0 && end > start) input.setSelection(start, end + 1) else input.setSelection(say.length)
        getSystemService(InputMethodManager::class.java).showSoftInput(input, 0)
    }

    // ---- What has been said and done ----

    private fun showLog(log: List<Agent.Exchange>, arrived: Boolean) {
        val side = maxOf(dp(18), (resources.displayMetrics.widthPixels - dp(640)) / 2)
        middle.setPadding(side, dp(20), side, dp(8))
        middle.removeAllViews()
        middle.space()
        workingOn = log.size to log.last().command
        log.forEachIndexed { index, exchange ->
            val key = "$index ${exchange.command}"
            val block = Look.column(this) {
                addView(
                    Look.text(context, exchange.command, 16.5f, 480).apply {
                        background = Look.pressable(Look.glass(context, 22))
                        setPadding(dp(18), dp(13), dp(18), dp(14))
                        setLineSpacing(0f, 1.18f)
                        maxWidth = dp(320)
                        contentDescription = "You said: ${exchange.command}. Tap to edit and use again"
                        onPress { fill(exchange.command) }
                    },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END; leftMargin = dp(40) },
                )
                put(if (exchange.answer == null) working(exchange) else answered(exchange, key, last = index == log.lastIndex), 20)
            }
            middle.put(block, if (index == 0) 0 else 34)
            if (arrived && index == log.lastIndex) Look.arrive(block)
        }
        // A long answer is read from its beginning.
        if (arrived || log.last().answer == null) scroll.post { scroll.smoothScrollTo(0, middle.getChildAt(middle.childCount - 1)?.top?.minus(dp(16)) ?: 0) }
    }

    private fun working(exchange: Agent.Exchange) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(Mark(context, 28).apply { mood = Mark.Mood.WORKING })
        addView(
            Look.text(context, exchange.steps.lastOrNull() ?: "Starting", 16.5f, 520).apply {
                maxLines = 2
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                workingLabel = this
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(14); rightMargin = dp(12) },
        )
        addView(Look.pill(context, "Stop") { PhoneService.instance?.agent?.stop() })
    }

    private fun answered(exchange: Agent.Exchange, key: String, last: Boolean) = LinearLayout(this).apply {
        addView(Mark(context, 26))
        addView(
            Look.column(context) {
                addView(
                    Look.text(context, exchange.answer.orEmpty(), 17f, 460).apply {
                        setLineSpacing(0f, 1.26f)
                        setTextIsSelectable(true)
                        defaultFocusHighlightEnabled = false
                    },
                )
                for (item in exchange.items) put(suggestion(item), 12)
                // Only for the latest: further back, things may have moved on since.
                val next = if (!last) null else if (exchange.again) "Try again" to exchange.command else exchange.undo?.let { "Undo" to it }
                next?.let { (label, command) ->
                    addView(
                        Look.pill(context, label) { PhoneService.instance?.agent?.start(command) }.apply { contentDescription = "$label: $command" },
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(12) },
                    )
                }
                val open = key in unfolded
                val hasSteps = exchange.steps.isNotEmpty()
                addView(
                    Look.text(context, exchange.summary, 13.5f, 480, Look.MUTED).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minHeight = dp(44)
                        fontFeatureSettings = "tnum"
                        if (!hasSteps) return@apply
                        setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (open) R.drawable.ic_up else R.drawable.ic_down, 0)
                        compoundDrawablePadding = dp(4)
                        contentDescription = "${exchange.summary}. " + if (open) "Hide steps" else "Show steps"
                        onPress {
                            if (!unfolded.remove(key)) unfolded += key
                            refresh()
                        }
                    },
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
                )
                if (open) put(KnownActivity.steps(context, exchange.steps))
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(14); topMargin = dp(2) },
        )
    }

    /** Someone waiting for an answer, with one or two ready to send. */
    private fun suggestion(item: CatchUp.Item) = Look.column(this) {
        background = Look.glass(context, 22)
        setPadding(dp(16), dp(14), dp(10), dp(if (item.replies.isEmpty()) 16 else 10))
        addView(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(Look.text(context, item.message.chat, 16f, 570).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(Look.text(context, item.message.app, 13f, 480, Look.MUTED).apply { setPadding(dp(10), 0, dp(6), 0) })
            },
        )
        if (item.gist.isNotEmpty()) put(Look.text(context, item.gist, 15f, 450, Look.MUTED).apply { setLineSpacing(0f, 1.2f); setPadding(0, 0, dp(6), 0) }, 4)
        for (reply in if (item.sent == null) item.replies else listOfNotNull(item.sent)) put(
            LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(Look.text(context, "“$reply”", 15.5f, 480).apply { setLineSpacing(0f, 1.2f) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = dp(10) })
                if (item.sent != null) addView(Look.text(context, "Sent", 14f, 570, Look.SKY).apply { gravity = Gravity.CENTER_VERTICAL; minHeight = dp(48); setPadding(0, 0, dp(8), 0) })
                else addView(Look.pill(context, "Send") { PhoneService.instance?.agent?.send(item, reply) }.apply { contentDescription = "Send to ${item.message.chat}: $reply" })
            },
            8,
        )
    }

    private fun openSetup() = startActivity(Intent(this, SetupActivity::class.java))

    /** [stay] keeps this screen open, for something that is answered here and not in another app. */
    private fun submit(text: String, stay: Boolean = false) {
        if (guest && text.isNotBlank()) return unlockThen { submit(text) }
        val service = PhoneService.instance
        when {
            text.isBlank() -> return
            service == null || store.apiKey == null -> {
                input.setText(text) // Keep it for after setup.
                stopListening()
                openSetup()
            }
            else -> {
                go.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                input.setText("")
                stopListening()
                service.agent.start(text.trim(), handsFree)
                handsFree = false
                if (!stay) moveTaskToBack(true)
            }
        }
    }

    /** A phone kept unlocked by Android goes straight through; otherwise it asks for a face, finger or PIN. */
    private fun unlockThen(work: () -> Unit) {
        hint.text = "Unlock to carry on"
        hand.mood = Mark.Mood.STILL
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    guest = false
                    setShowWhenLocked(false)
                    home.visibility = View.VISIBLE
                    work()
                }
                override fun onDismissCancelled() = stopListening()
                override fun onDismissError() = stopListening()
            },
        )
    }

    private fun leaveLockScreen() {
        guest = false
        handsFree = false
        setShowWhenLocked(false)
        moveTaskToBack(true)
    }

    // ---- Voice ----

    private fun listeningScreen(): FrameLayout {
        light = LightView(this, LightView.LISTENING)
        heard = Look.headline(this, "").apply {
            setShadowLayer(dp(14).toFloat(), 0f, 0f, Color.argb(90, 20, 10, 50))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            isAccessibilityHeading = false
        }
        hint = Look.text(this, "", 16f, 550).apply {
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
            setLineSpacing(0f, 1.2f)
        }
        hand = Mark(this, 72)
        done = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            onPress { finishOrStop() }
        }
        val controls = Look.column(this) {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(hand)
            put(hint, 14)
            addView(done, LinearLayout.LayoutParams(dp(60), dp(60)).apply { topMargin = dp(22) })
        }
        return FrameLayout(this).apply {
            visibility = View.GONE
            isClickable = true // Nothing underneath should react.
            addView(light, MATCH_PARENT, MATCH_PARENT)
            addView(heard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            addView(controls, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val side = maxOf(dp(28), (resources.displayMetrics.widthPixels - dp(720)) / 2)
                heard.setPadding(side, bars.top + dp(56), side, 0)
                controls.setPadding(0, 0, 0, bars.bottom + dp(36))
                insets
            }
        }
    }

    /** Once something has been said the button sends it at once. Before that it closes. */
    private fun showDone(words: Boolean) {
        if (done.tag == words) return
        done.tag = words
        done.contentDescription = if (words) "Do it" else "Stop listening"
        done.setImageResource(if (words) R.drawable.ic_send else R.drawable.ic_close)
        done.setColorFilter(if (words) Look.INK else Color.WHITE)
        done.background = Look.pressable(Look.rounded(this, if (words) Color.WHITE else Color.argb(56, 255, 255, 255), 30), Color.argb(60, 128, 128, 160))
    }

    private fun finishOrStop() {
        if (done.tag != true) return stopListening()
        hint.text = "One moment"
        dictation?.finish()
    }

    private fun stopListening() {
        dictation?.stop()
        dictation = null
        PhoneService.instance?.wake?.paused = false
        if (guest) leaveLockScreen()
        light.level = 0f
        hand.level = 0f
        hand.mood = Mark.Mood.STILL
        listening.animate().cancel()
        if (listening.visibility != View.VISIBLE) return
        listening.animate().alpha(0f).setDuration(200).withEndAction { listening.visibility = View.GONE }.start()
    }

    /** Leaves the message up long enough to read, then goes back to the home screen. */
    private fun failListening(message: String) {
        hint.text = message
        light.level = 0f
        hand.level = 0f
        hand.mood = Mark.Mood.STILL
        listening.performHapticFeedback(HapticFeedbackConstants.REJECT)
        val finished = dictation
        val reading = if (message.length > 60) 7000L else 2200L
        listening.postDelayed({ if (dictation === finished) stopListening() }, reading)
    }

    /** The light spreads out from the button that was pressed. */
    private fun openListening() {
        listening.animate().cancel()
        listening.alpha = 1f
        listening.visibility = View.VISIBLE
        if (!listening.isAttachedToWindow || listening.width == 0) return
        val at = IntArray(2).also(go::getLocationInWindow)
        val x = at[0] + go.width / 2
        val y = at[1] + go.height / 2
        ViewAnimationUtils.createCircularReveal(listening, x, y, go.width / 2f, hypot(listening.width.toFloat(), listening.height.toFloat()))
            .apply { duration = 620; interpolator = Look.EASE }.start()
    }

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        dictation?.stop()
        PhoneService.instance?.wake?.paused = true
        openListening()
        heard.text = ""
        hint.text = "Getting ready"
        showDone(false)
        val events = object : Dictation.Events {
            override fun onListening() {
                hint.text = "Listening"
                hand.mood = Mark.Mood.LISTENING
                listening.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
            }
            override fun onWords(text: String) { say(if (handsFree) Wake.trim(text) else text) }
            override fun onLevel(level: Float) { light.level = level; hand.level = level }
            override fun onDone(text: String) {
                val command = if (handsFree) Wake.trim(text) else text
                if (command.isBlank()) return onFailed("I didn't catch that")
                heard.text = command
                submit(command)
            }
            override fun onFailed(message: String) = failListening(message)
        }
        dictation = Listener.make(this, store, events).also { it.start() }
    }

    /** New words fade in; the ones already there stay put. */
    private fun say(text: String) {
        showDone(text.isNotBlank())
        val before = heard.text.toString()
        if (text == before) return
        val same = before.commonPrefixWith(text).length
        val fade = FadeIn()
        heard.text = SpannableString(text).apply {
            if (same < text.length) setSpan(fade, same, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        ValueAnimator.ofFloat(0.15f, 1f).apply {
            duration = 340
            addUpdateListener { fade.alpha = it.animatedValue as Float; heard.invalidate() }
            start()
        }
    }

    private class FadeIn : CharacterStyle(), UpdateAppearance {
        var alpha = 0f
        override fun updateDrawState(paint: TextPaint) { paint.alpha = (alpha * 255).toInt() }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (code == 1 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
    }

    companion object {
        const val ACTION_LISTEN = "dev.agentphone.LISTEN"
        const val ACTION_WAKE = "dev.agentphone.WAKE"
        const val ACTION_FILL = "dev.agentphone.FILL"

        private var wokenAt = 0L

        /** Whether the user is looking at it now. */
        @Volatile var visible = false
            private set

        private val IDEAS = listOf(
            Idea(R.drawable.ic_chat, "Text {someone} on WhatsApp: {message}", "Message"),
            Idea(R.drawable.ic_link, "Open {a website}, copy the link and send it to {someone} on WhatsApp", "Share"),
            Idea(R.drawable.ic_clock, "Every weekday at {5pm}, catch me up", "Routine"),
            Idea(R.drawable.ic_sliders, "Turn on {a setting}", "Phone setting"),
            Idea(R.drawable.ic_search, "Open {an app} and find {something}", "Look up"),
        )
    }
}
