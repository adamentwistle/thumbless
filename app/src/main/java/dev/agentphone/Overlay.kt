package dev.agentphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.agentphone.Look.put
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * What the user sees on top of other apps: a slim bar while it works, a card with the answer, yes/no
 * questions, light round the edge of the screen, and a ripple wherever it touches.
 */
class Overlay(private val service: PhoneService) {
    private val main = Handler(Looper.getMainLooper())
    private val windows = service.getSystemService(WindowManager::class.java)
    private var card: View? = null
    private var status: TextView? = null
    private var rim: FrameLayout? = null

    /** Cards on their way out, which must still get out of the way of a touch or a picture. */
    private val leaving = mutableSetOf<View>()
    private var showingResult = false

    /** The hand on the question card, which moves while it listens. */
    private var mark: Mark? = null
    private val store = Store(service)
    private val speaker = Speaker(service, store)

    private fun dp(value: Number) = Look.dp(service, value)

    fun progress(text: String) = main.post {
        showRim()
        val label = status
        if (label == null) showBar(text) else if (label.text.toString() != text) change(label, text)
    }

    /** Counts commands and answers, so one that is still being read out can't open the microphone after the user has moved on. */
    @Volatile private var turn = 0

    /** A new command: whatever was being said no longer matters. */
    fun begin() {
        turn++
        main.post { speaker.quiet() }
    }

    /**
     * [undo] is a command that puts things back, [again] the one to try once more. A [brief] answer says all there is to say, so its
     * card goes away by itself.
     */
    fun result(text: String, summary: String = "", replies: Boolean = false, undo: String? = null, again: String? = null, brief: Boolean = false) {
        main.post {
            hideRim()
            // The home screen shows the same answer itself.
            if (summary.isNotEmpty() && MainActivity.visible) hide() else showResult(text, summary, replies, undo, again, brief)
        }
        val handsFree = service.agent.handsFree && summary.isNotEmpty()
        val mine = ++turn
        // "Which Sam do you mean?" is no use to someone across the room unless they can just answer it.
        val more = if (handsFree && '?' in text) ({ if (mine == turn && (showingResult || MainActivity.visible)) { hide(); openHome(MainActivity.ACTION_WAKE) } }) else ({})
        speak(text, handsFree, more)
    }

    /** Blocks the agent's thread until the user answers. Stopping the agent interrupts the wait. */
    fun confirm(title: String, detail: String, yes: String): Spoken = ask(title, if (detail.isEmpty()) "" else "“$detail”", yes, null)!!

    /** The question on screen now, if any. */
    @Volatile var question: String? = null
        private set

    /** Tells this question from the ones before it, so a late answer can't land on the wrong one. */
    @Volatile var questionId = 0
        private set

    @Volatile private var waiting: CompletableFuture<Spoken>? = null

    /** An answer from the notification or the user's computer. False if the question has gone. */
    @Synchronized fun answer(id: Int, yes: Boolean): Boolean =
        id == questionId && waiting?.complete(if (yes) Spoken.Yes else Spoken.No) == true

    /** Null means nobody answered within [seconds]. [remote] lets it be answered from elsewhere too. [code] is shown large, to compare with another screen. */
    fun ask(title: String, detail: String, yes: String, seconds: Long?, remote: Boolean = true, code: String = ""): Spoken? {
        val answer = CompletableFuture<Spoken>()
        val handsFree = remote && service.agent.handsFree
        if (remote) synchronized(this) { questionId++; waiting = answer }
        val whole = if (detail.isEmpty()) title else "$title\n\n$detail"
        question = whole
        main.post { showQuestion(title, detail, yes, handsFree, code) { answer.complete(if (it) Spoken.Yes else Spoken.No) } }
        if (remote) Questions.show(service, questionId, title, detail, yes)
        speak(if (detail.isEmpty()) title else "$title $detail", handsFree) { if (handsFree && !answer.isDone) hearAnswer(answer, tries = 3) }
        try {
            return if (seconds == null) answer.get() else answer.get(seconds, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            return null
        } finally {
            question = null
            waiting = null
            Questions.clear(service)
            main.post {
                speaker.quiet()
                ears?.stop()
                ears = null
                hide()
            }
        }
    }

    /** Runs [work] on the calling (agent) thread with everything of ours out of the way. */
    fun <T> whileHidden(work: () -> T): T {
        val hidden = CompletableFuture<Unit>()
        main.post {
            leaving.toList().forEach(::remove)
            card?.visibility = View.GONE
            rim?.visibility = View.GONE
            hidden.complete(Unit)
        }
        hidden.get()
        Thread.sleep(120) // Give the screen a few frames to redraw without the card.
        try {
            return work()
        } finally {
            main.post { card?.visibility = View.VISIBLE; rim?.visibility = View.VISIBLE }
        }
    }

    /** Shows where it just touched, so the user can follow along. Drawn on the rim's window, which touches pass through. */
    fun touched(x: Float, y: Float) = main.post {
        val home = rim ?: return@post
        if (!ValueAnimator.areAnimatorsEnabled()) return@post
        val size = dp(112)
        val ripple = Ripple(service)
        home.addView(ripple, FrameLayout.LayoutParams(size, size).apply { leftMargin = (x - size / 2).toInt(); topMargin = (y - size / 2).toInt() })
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620
            interpolator = Look.EASE
            addUpdateListener {
                ripple.progress = it.animatedValue as Float
                if (it.animatedFraction >= 1f) home.post { home.removeView(ripple) }
            }
            start()
        }
    }

    private class Ripple(context: Context) : View(context) {
        var progress = 0f
            set(value) { field = value; invalidate() }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.rgb(64, 132, 255) }
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.SKY }

        override fun onDraw(canvas: Canvas) {
            val centre = width / 2f
            val fade = 1f - progress
            dot.alpha = (150 * fade).toInt()
            canvas.drawCircle(centre, centre, centre * (0.18f + 0.34f * progress), dot)
            ring.alpha = (235 * fade).toInt()
            ring.strokeWidth = centre * 0.075f * fade + 1f
            canvas.drawCircle(centre, centre, centre * (0.22f + 0.70f * progress), ring)
        }
    }

    /** [always] talks even if reading aloud is off, for someone who isn't at the phone. */
    fun speak(text: String, always: Boolean = false, done: () -> Unit = {}) {
        if (store.speak || always) main.post { speaker.say(text, done) }
    }

    private var ears: Listener? = null

    /** Listens for a spoken yes, no or change. The buttons keep working all the while. */
    private fun hearAnswer(answer: CompletableFuture<Spoken>, tries: Int) {
        if (service.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        ears?.stop()
        val events = object : Dictation.Events {
            override fun onListening() { mark?.mood = Mark.Mood.LISTENING }
            override fun onWords(text: String) {}
            override fun onLevel(level: Float) { mark?.level = level }
            override fun onDone(text: String) { mark?.mood = Mark.Mood.STILL; Spoken.read(text).let { android.util.Log.i("AgentPhone", "spoken answer: ${it.javaClass.simpleName}"); answer.complete(it) } }
            override fun onFailed(message: String) {
                mark?.mood = Mark.Mood.STILL
                if (tries > 1 && !answer.isDone) hearAnswer(answer, tries - 1)
            }
        }
        ears = Listener.make(service, store, events).also { it.start() }
    }

    /** Clears a finished task's card, but never a question or a running task. */
    fun dismissResult() {
        if (showingResult) hide()
    }

    fun hide() {
        showingResult = false
        val old = card ?: return
        card = null
        status = null
        leaving += old
        // Whatever is underneath gets touches again at once, not when the card has finished fading.
        val params = old.layoutParams as WindowManager.LayoutParams
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        params.flags = params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
        windows.updateViewLayout(old, params)
        val body = (old as FrameLayout).getChildAt(0)
        body.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).setStartDelay(0).setDuration(150).withEndAction { remove(old) }.start()
    }

    private fun remove(view: View) {
        if (leaving.remove(view)) windows.removeViewImmediate(view)
    }

    fun destroy() {
        speaker.close()
        main.post {
            hide()
            leaving.toList().forEach(::remove)
            hideRim()
        }
    }

    private fun openHome(action: String = MainActivity.ACTION_LISTEN) = service.startActivity(
        Intent(service, MainActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )

    // ---- The three cards ----

    private fun showBar(text: String) {
        val label = Look.text(service, text, 15.5f, 540).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val bar = LinearLayout(service).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = surface(32)
            setPadding(dp(16), dp(8), dp(8), dp(8))
            addView(Mark(service, 28).apply { mood = Mark.Mood.WORKING })
            addView(label, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(12); rightMargin = dp(12) })
            addView(guarded(Look.round(service, R.drawable.ic_stop, "Stop", 46) { service.agent.stop() }))
        }
        show(bar, 380)
        status = label
    }

    private fun showResult(text: String, summary: String, replies: Boolean, undo: String?, again: String?, brief: Boolean) {
        val body = Look.column(service) {
            background = surface(28)
            setPadding(dp(20), dp(20), dp(12), dp(12))
            addView(
                LinearLayout(service).apply {
                    addView(Mark(service, 24))
                    addView(
                        Look.text(service, text, 16.5f, 480).apply { maxLines = 12; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.2f) },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(12); rightMargin = dp(8); topMargin = dp(1) },
                    )
                },
            )
            put(
                LinearLayout(service).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(Look.text(service, summary, 13f, 480, Look.MUTED).apply { fontFeatureSettings = "tnum" }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(guarded(Look.pill(service, "Close") { hide() }))
                    addView(
                        guarded(
                            if (replies) Look.pill(service, "See replies", solid = true) { hide(); openHome(Intent.ACTION_MAIN) }
                            else if (again != null) Look.pill(service, "Try again", solid = true) { service.agent.start(again) }
                            else if (undo != null) Look.pill(service, "Undo", solid = true) { service.agent.start(undo) }.apply { contentDescription = "Undo: $undo" }
                            else Look.pill(service, "Reply", solid = true) { hide(); openHome() },
                        ),
                        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) },
                    )
                },
                16,
            )
        }
        flickAway(body)
        show(body, 440)
        showingResult = true
        if (brief) {
            // Longer for anyone who has asked Android for more time to read or to reach a button.
            val time = service.getSystemService(AccessibilityManager::class.java)
                .getRecommendedTimeoutMillis(BRIEF, AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
            val mine = card
            main.postDelayed({ if (card === mine) dismissResult() }, time.toLong())
        }
        body.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun showQuestion(title: String, detail: String, yes: String, handsFree: Boolean, code: String, answer: (Boolean) -> Unit) {
        val body = Look.column(service) {
            background = surface(32)
            setPadding(dp(22), dp(24), dp(22), dp(20))
            addView(Mark(service, 32).apply { translationX = -dp(6).toFloat(); mark = this }) // Lines the hand up with the text.
            put(Look.headline(service, title, 23f), 18)
            if (detail.isNotEmpty()) {
                put(
                    Look.text(service, detail, 16f, 460).apply {
                        setLineSpacing(0f, 1.24f)
                        maxLines = 18
                        ellipsize = TextUtils.TruncateAt.END
                        background = Look.rounded(service, Look.CARD, 18)
                        setPadding(dp(16), dp(14), dp(16), dp(14))
                    },
                    16,
                )
            }
            if (code.isNotEmpty()) put(Look.text(service, code, 34f, 640).apply { letterSpacing = 0.16f; fontFeatureSettings = "tnum"; maxLines = 1 }, 18)
            if (handsFree) put(Look.body(service, "Say yes, no, or what to change."), 14)
            put(
                LinearLayout(service).apply {
                    // The button that does something is the solid one, and always last.
                    addView(guarded(Look.button(service, "Don't") { answer(false) }), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                    addView(guarded(Look.button(service, yes, Look.Kind.SOLID) { answer(true) }), LinearLayout.LayoutParams(0, MATCH_PARENT, 1.35f).apply { leftMargin = dp(10) })
                },
                20,
            )
        }
        // Questions go in the middle, so the chat's name and the message stay readable.
        show(body, 440, Gravity.CENTER, dim = 0.35f)
        body.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** Ignores taps made while another app's window covers the button. */
    private fun guarded(view: View) = view.apply { filterTouchesWhenObscured = true }

    private fun surface(radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.rgb(22, 30, 58), Color.rgb(10, 14, 32)),
    ).apply { cornerRadius = dp(radius).toFloat(); setStroke(dp(1), Color.argb(44, 200, 220, 255)) }

    private fun show(body: View, widest: Int, vertical: Int = Gravity.TOP, dim: Float = 0f) {
        hide()
        val width = minOf(service.resources.displayMetrics.widthPixels - dp(24), dp(widest))
        val holder = FrameLayout(service).apply { addView(body, MATCH_PARENT, WRAP_CONTENT) }
        val params = WindowManager.LayoutParams(
            width, WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                if (dim > 0) WindowManager.LayoutParams.FLAG_DIM_BEHIND else 0,
            PixelFormat.TRANSLUCENT,
        ).apply {
            dimAmount = dim
            gravity = vertical or Gravity.CENTER_HORIZONTAL
            if (vertical == Gravity.TOP) y = dp(12)
        }
        windows.addView(holder, params)
        card = holder
        body.alpha = 0f
        body.scaleX = 0.92f
        body.scaleY = 0.92f
        body.pivotY = 0f
        body.pivotX = width / 2f
        body.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(460).setInterpolator(Look.EASE).start()
    }

    /** The new words rise in. There is no fade out first, so the bar is never empty. */
    private fun change(label: TextView, text: String) {
        label.animate().cancel()
        label.text = text
        label.alpha = 0.25f
        label.translationY = dp(8).toFloat()
        label.animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(Look.EASE).start()
    }

    @SuppressLint("ClickableViewAccessibility") // The Close button does the same.
    private fun flickAway(body: View) {
        var from = 0f
        body.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> from = event.rawY
                MotionEvent.ACTION_MOVE -> body.translationY = minOf(0f, event.rawY - from)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (body.translationY < -dp(36)) dismissResult() else body.animate().translationY(0f).setDuration(320).setInterpolator(Look.EASE).start()
            }
            true
        }
    }

    /** Light round the edge of the screen for as long as the agent is in control. Touches pass through it. */
    private fun showRim() {
        if (rim != null) return
        val view = FrameLayout(service).apply { addView(LightView(service, LightView.RIM, 30), MATCH_PARENT, MATCH_PARENT) }
        val params = WindowManager.LayoutParams(
            MATCH_PARENT, MATCH_PARENT,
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
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(500).start()
    }

    private fun hideRim() {
        rim?.let { windows.removeView(it) }
        rim = null
    }

    private companion object {
        /** How long a card that needs nothing from the user stays, in milliseconds. */
        const val BRIEF = 6000
    }
}
