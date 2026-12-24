package dev.agentphone

import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** The small card on top of other apps: shows progress, the Stop button, and yes/no questions. */
class Overlay(private val service: PhoneService) {
    private val main = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private var card: View? = null
    private var status: TextView? = null
    private var rim: View? = null
    private var showingResult = false
    private var ttsReady = false
    private val tts = TextToSpeech(service) { ttsReady = it == TextToSpeech.SUCCESS }

    fun progress(text: String) = main.post {
        showRim()
        status?.let { it.text = text } ?: show(text, listOf("Stop" to { service.agent.stop() }))
    }

    fun result(text: String) {
        main.post {
            hideRim()
            show(text, listOf("Reply" to { hide(); openMic() }, "Close" to { hide() }))
            showingResult = true
            status = null // The next task must build its own card with a Stop button.
        }
        speak(text)
    }

    /** Blocks the agent's thread until the user answers. Stopping the agent interrupts the wait. */
    fun confirm(question: String): Boolean = ask(question, "Yes, do it", null) == true

    /** The question on screen now, if any. */
    @Volatile var question: String? = null
        private set

    /** Null means nobody answered within [seconds]. */
    fun ask(text: String, yes: String, seconds: Long?): Boolean? {
        val answer = CompletableFuture<Boolean>()
        question = text
        main.post {
            show(text, listOf("Don't" to { answer.complete(false) }, yes to { answer.complete(true) }), Gravity.CENTER)
            status = null
        }
        speak(text)
        try {
            return if (seconds == null) answer.get() else answer.get(seconds, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            return null
        } finally {
            question = null
            main.post { hide() }
        }
    }

    /** Runs [work] on the calling (agent) thread with the card out of the way. */
    fun <T> whileHidden(work: () -> T): T {
        val hidden = CompletableFuture<Unit>()
        main.post { card?.visibility = View.GONE; rim?.visibility = View.GONE; hidden.complete(Unit) }
        hidden.get()
        Thread.sleep(120) // Give the screen a few frames to redraw without the card.
        try {
            return work()
        } finally {
            main.post { card?.visibility = View.VISIBLE; rim?.visibility = View.VISIBLE }
        }
    }

    fun speak(text: String) {
        if (ttsReady && Store(service).speak) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "agent")
    }

    /** Clears a finished task's card, but never a question or a running task. */
    fun dismissResult() {
        if (showingResult) hide()
    }

    fun hide() {
        showingResult = false
        card?.let { windows.removeView(it) }
        card = null
        status = null
    }

    fun destroy() {
        tts.shutdown()
        main.post { hide(); hideRim() }
    }

    private fun openMic() = service.startActivity(
        Intent(service, MainActivity::class.java).setAction(MainActivity.ACTION_LISTEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    private fun show(text: String, buttons: List<Pair<String, () -> Unit>>, vertical: Int = Gravity.TOP) {
        hide()
        val pad = Look.dp(service, 16)
        val label = Look.text(service, text, 16f, 500).apply {
            maxLines = 12
            setLineSpacing(0f, 1.18f)
        }
        val row = LinearLayout(service).apply { gravity = Gravity.END }
        buttons.forEachIndexed { index, (name, onClick) ->
            // The button that does something is the solid one, and always last.
            val main = vertical == Gravity.CENTER && index == buttons.lastIndex
            val shape = Look.rounded(service, if (main) Look.BLUE else Look.CARD, 22)
            row.addView(
                // Ignore taps made while another app's window covers the button.
                Look.pill(service, name, shape, onClick).apply { filterTouchesWhenObscured = true },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { leftMargin = Look.dp(service, 8) },
            )
        }
        val view = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, Look.dp(service, 12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(16, 52, 120), Color.rgb(8, 18, 50), Color.rgb(5, 9, 26)),
            ).apply { cornerRadius = Look.dp(service, 26).toFloat(); setStroke(Look.dp(service, 1), Look.LINE) }
            addView(
                LinearLayout(service).apply {
                    addView(Look.pearl(service, 20))
                    addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = Look.dp(service, 12) })
                },
            )
            addView(
                row,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = Look.dp(service, 14) },
            )
        }
        val width = minOf(service.resources.displayMetrics.widthPixels - 2 * pad, Look.dp(service, 440))
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Questions go in the middle, so the chat's name and the message stay readable.
            gravity = vertical or Gravity.CENTER_HORIZONTAL
            if (vertical == Gravity.TOP) y = Look.dp(service, 40)
        }
        windows.addView(view, params)
        card = view
        status = label
    }

    /** Light round the edge of the screen for as long as the agent is in control. Touches pass through it. */
    private fun showRim() {
        if (rim != null) return
        val view = LightView(service, LightView.RIM, 30)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }
        windows.addView(view, params)
        rim = view
    }

    private fun hideRim() {
        rim?.let { windows.removeView(it) }
        rim = null
    }
}
