package dev.agentphone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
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
import java.time.LocalTime

/** Home: say or type a command, or pick something it already knows how to do. */
class MainActivity : Activity() {
    private lateinit var store: Store
    private lateinit var input: EditText
    private lateinit var go: ImageView
    private lateinit var state: FrameLayout
    private lateinit var middle: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var listening: FrameLayout
    private lateinit var light: LightView
    private lateinit var heard: TextView
    private lateinit var hint: TextView
    private var recognizer: SpeechRecognizer? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        window.setDecorFitsSystemWindows(false)
        val root = FrameLayout(this)
        root.addView(LightView(this, LightView.HOME, 30), MATCH_PARENT, MATCH_PARENT)
        root.addView(home(), MATCH_PARENT, MATCH_PARENT)
        listening = listeningScreen()
        root.addView(listening, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
        if (saved == null) handle(intent)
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

    override fun onStop() {
        stopListening()
        super.onStop()
    }

    private fun dp(value: Number) = Look.dp(this, value)

    // ---- Home ----

    private fun home(): View {
        state = FrameLayout(this)
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Look.round(context, R.drawable.ic_menu, "Settings") { openSettings() })
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            addView(state)
        }
        middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(middle)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(top)
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(inputBar(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        return FrameLayout(this).apply {
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                // On the unfolded screen a full-width column would be too wide to read.
                val spare = maxOf(0, resources.displayMetrics.widthPixels - dp(620)) / 2
                view.setPadding(bars.left + dp(16) + spare, bars.top + dp(8), bars.right + dp(16) + spare, bars.bottom + dp(12))
                insets
            }
            addView(column, MATCH_PARENT, MATCH_PARENT)
        }
    }

    private fun inputBar() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = Look.rounded(context, Color.argb(34, 190, 212, 255), 30, Look.LINE)
        setPadding(dp(16), dp(6), dp(6), dp(6))
        addView(Look.pearl(context))
        input = EditText(context).apply {
            hint = "Tell your phone what to do"
            textSize = 16f
            Look.style(this, 450)
            setTextColor(Color.WHITE)
            setHintTextColor(Look.MUTED)
            background = null
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(8), dp(10))
            // Wraps long commands, but the keyboard's action key still sends.
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_ACTION_SEND
            isSingleLine = false
            setHorizontallyScrolling(false)
            maxLines = 5
            setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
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
        go = Look.round(context, R.drawable.ic_mic, "Speak", Look.BLUE) {
            if (input.text.isBlank()) listen() else submit(input.text.toString())
        }
        addView(go)
    }

    private fun showGo() {
        val typed = input.text.isNotBlank()
        go.setImageResource(if (typed) R.drawable.ic_send else R.drawable.ic_mic)
        go.contentDescription = if (typed) "Do it" else "Speak"
    }

    private fun refresh() {
        val ready = PhoneService.instance != null && store.apiKey != null
        state.removeAllViews()
        middle.removeAllViews()
        val log = PhoneService.instance?.agent?.log.orEmpty()
        when {
            !ready -> state.addView(Look.pill(this, "Finish setup", Look.attention(this)) { openSettings() })
            log.isNotEmpty() -> state.addView(
                Look.pill(this, "New", Look.rounded(this, Look.CARD, 24)) {
                    PhoneService.instance?.agent?.startFresh()
                    refresh()
                },
            )
        }
        if (log.isEmpty()) showGreeting() else showLog(log)
        showGo()
    }

    private fun showGreeting() {
        val hour = LocalTime.now().hour
        val hello = if (hour in 5..11) "Good morning." else if (hour in 12..17) "Good afternoon." else "Good evening."
        middle.addView(
            Look.headline(this, "$hello\nWhat shall I do?").apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(28), 0, dp(28))
            },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
        )
        // What it has learned comes first, newest at the front, then ideas to fill the space.
        val known = store.routes().asReversed().filter { it.say.isNotBlank() }.map { Idea(R.drawable.ic_bolt, it.purpose, it.say) }
        for (pair in (known + IDEAS).take(4).chunked(2)) {
            val row = LinearLayout(this)
            pair.forEachIndexed { index, idea ->
                row.addView(card(idea), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (index > 0) leftMargin = dp(10) })
            }
            val height = dp(122 * maxOf(1f, resources.configuration.fontScale))
            middle.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, height).apply { topMargin = dp(10) })
        }
    }

    private class Idea(val icon: Int, val title: String, val say: String)

    private fun card(idea: Idea) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Look.pressable(Look.rounded(context, Look.CARD, 22, Look.LINE))
        setPadding(dp(14), dp(14), dp(14), dp(14))
        contentDescription = idea.title
        isClickable = true
        isFocusable = true
        setOnClickListener { fill(idea.say) }
        addView(
            ImageView(context).apply {
                setImageResource(idea.icon)
                val pad = dp(8)
                setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Look.CARD) }
            },
            LinearLayout.LayoutParams(dp(36), dp(36)),
        )
        addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
        addView(
            Look.text(context, idea.title, 15f, 550).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) },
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

    private fun showLog(log: List<Agent.Exchange>) {
        middle.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        for (exchange in log) {
            middle.addView(
                Look.text(this, exchange.command, 16f).apply {
                    background = Look.rounded(context, Color.argb(56, 170, 205, 255), 20)
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    setLineSpacing(0f, 1.15f)
                    maxWidth = dp(300)
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.END; topMargin = dp(22) },
            )
            val row = LinearLayout(this).apply {
                addView(Look.pearl(context, 22))
                addView(
                    Look.text(context, exchange.answer ?: "Working…", 16f, color = if (exchange.answer == null) Look.MUTED else Color.WHITE)
                        .apply { setLineSpacing(0f, 1.2f); setTextIsSelectable(true); defaultFocusHighlightEnabled = false },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(12); rightMargin = dp(28) },
                )
            }
            middle.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(14) })
        }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

    private fun submit(text: String) {
        val service = PhoneService.instance
        when {
            text.isBlank() -> return
            service == null || store.apiKey == null -> {
                input.setText(text) // Keep it for after setup.
                openSettings()
            }
            else -> {
                input.setText("")
                stopListening()
                service.agent.start(text.trim())
                moveTaskToBack(true)
            }
        }
    }

    // ---- Voice ----

    private fun listeningScreen(): FrameLayout {
        light = LightView(this, LightView.LISTENING)
        heard = Look.headline(this, "").apply {
            setShadowLayer(dp(14).toFloat(), 0f, 0f, Color.argb(90, 20, 10, 50))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        hint = Look.text(this, "", 16f, 550).apply { gravity = Gravity.CENTER }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(hint)
            addView(
                Look.round(context, R.drawable.ic_close, "Stop listening", Color.argb(60, 255, 255, 255)) { stopListening() },
                LinearLayout.LayoutParams(dp(56), dp(56)).apply { topMargin = dp(18) },
            )
        }
        return FrameLayout(this).apply {
            visibility = View.GONE
            isClickable = true // Nothing underneath should react.
            addView(light, MATCH_PARENT, MATCH_PARENT)
            addView(heard, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.TOP))
            addView(controls, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                heard.setPadding(dp(32), bars.top + dp(48), dp(32), 0)
                controls.setPadding(0, 0, 0, bars.bottom + dp(44))
                insets
            }
        }
    }

    private fun stopListening() {
        recognizer?.destroy()
        recognizer = null
        light.level = 0f
        listening.visibility = View.GONE
    }

    /** Leaves the message up long enough to read, then goes back to the home screen. */
    private fun failListening(message: String) {
        hint.text = message
        light.level = 0f
        val finished = recognizer
        listening.postDelayed({ if (recognizer === finished) stopListening() }, 2200)
    }

    private fun listen() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
        stopListening()
        listening.visibility = View.VISIBLE
        heard.text = ""
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            failListening("This phone has no speech recognition. Type instead.")
            return
        }
        hint.text = "Getting ready"
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { hint.text = "Listening" }
                override fun onPartialResults(results: Bundle) { best(results)?.let { heard.text = it } }
                override fun onRmsChanged(level: Float) { light.level = ((level + 2) / 12).coerceIn(0f, 1f) }
                override fun onResults(results: Bundle) {
                    val said = best(results)
                    if (said == null) {
                        failListening("I didn't catch that")
                    } else {
                        heard.text = said
                        submit(said)
                    }
                }
                override fun onError(error: Int) = failListening(
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "I didn't catch that"
                        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs the internet"
                        else -> "Speech recognition failed (code $error). Type instead."
                    },
                )
                override fun onBeginningOfSpeech() {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { hint.text = "Got it"; light.level = 0f }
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

    private fun best(results: Bundle) =
        results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.ifBlank { null }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
    }

    companion object {
        const val ACTION_LISTEN = "dev.agentphone.LISTEN"

        private val IDEAS = listOf(
            Idea(R.drawable.ic_chat, "Message someone", "Text {who} on WhatsApp: {message}"),
            Idea(R.drawable.ic_link, "Share a web page", "Open {website}, copy the link and send it to {who} on WhatsApp"),
            Idea(R.drawable.ic_sliders, "Change a setting", "Turn on {setting}"),
            Idea(R.drawable.ic_search, "Look something up", "Open {app} and find {what}"),
        )
    }
}
