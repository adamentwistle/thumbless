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
import android.widget.Button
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
    private var showingResult = false
    private var ttsReady = false
    private val tts = TextToSpeech(service) { ttsReady = it == TextToSpeech.SUCCESS }

    fun progress(text: String) = main.post {
        status?.let { it.text = text } ?: show(text, listOf("Stop" to { service.agent.stop() }))
    }

    fun result(text: String) {
        main.post {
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
        main.post { card?.visibility = View.GONE; hidden.complete(Unit) }
        hidden.get()
        Thread.sleep(120) // Give the screen a few frames to redraw without the card.
        try {
            return work()
        } finally {
            main.post { card?.visibility = View.VISIBLE }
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
        if (Looper.myLooper() == Looper.getMainLooper()) hide() else main.post { hide() }
    }

    private fun openMic() = service.startActivity(
        Intent(service, MainActivity::class.java).setAction(MainActivity.ACTION_LISTEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    private fun show(text: String, buttons: List<Pair<String, () -> Unit>>, vertical: Int = Gravity.TOP) {
        hide()
        val dp = service.resources.displayMetrics.density
        val pad = (14 * dp).toInt()
        val label = TextView(service).apply {
            this.text = text
            textSize = 15f
            maxLines = 10
            setTextColor(Color.WHITE)
        }
        val row = LinearLayout(service).apply { gravity = Gravity.END }
        for ((name, onClick) in buttons) {
            row.addView(
                Button(service, null, android.R.attr.borderlessButtonStyle).apply {
                    this.text = name
                    isAllCaps = false
                    setTextColor(Color.rgb(140, 214, 235))
                    // Ignore taps made while another app's window covers the button.
                    filterTouchesWhenObscured = true
                    setOnClickListener { onClick() }
                },
            )
        }
        val view = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 3)
            background = GradientDrawable().apply { setColor(Color.rgb(24, 34, 40)); cornerRadius = 18 * dp }
            addView(label)
            addView(row)
        }
        val width = minOf(service.resources.displayMetrics.widthPixels - 2 * pad, (420 * dp).toInt())
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Questions go in the middle, so the chat's name and the message stay readable.
            gravity = vertical or Gravity.CENTER_HORIZONTAL
            if (vertical == Gravity.TOP) y = (40 * dp).toInt()
        }
        windows.addView(view, params)
        card = view
        status = label
    }
}
