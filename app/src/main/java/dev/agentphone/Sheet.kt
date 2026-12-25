package dev.agentphone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.agentphone.Look.onPress
import dev.agentphone.Look.put

/** A panel that slides up from the bottom, used for every question and choice inside the app. */
class Sheet(private val activity: Activity, title: String, message: CharSequence? = null) : Dialog(activity, R.style.Sheet) {
    val body = Look.column(activity)
    private val footer = Look.column(activity)
    private val shade = View(activity)
    private val panel = Look.column(activity)
    private var leaving = false

    init {
        setTitle(title)
        panel.background = GradientDrawable().apply {
            setColor(Look.PANEL)
            val r = dp(30).toFloat()
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setStroke(dp(1), Look.LINE)
        }
        panel.isClickable = true // Touches on the panel shouldn't close it.
        val head = Look.column(activity) {
            setPadding(dp(24), dp(12), dp(24), dp(18))
            addView(
                View(activity).apply { background = Look.rounded(activity, Color.argb(70, 214, 226, 255), 3) },
                LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL },
            )
            put(Look.headline(activity, title, 26f), 22)
            if (message != null) put(Look.body(activity, message), 12)
        }
        dragToClose(head)
        panel.addView(head)
        panel.addView(
            object : ScrollView(activity) {
                override fun onMeasure(width: Int, height: Int) {
                    // Leaves the title, the buttons and some of the screen behind in view.
                    val most = resources.displayMetrics.heightPixels * 60 / 100
                    super.onMeasure(width, MeasureSpec.makeMeasureSpec(minOf(most, MeasureSpec.getSize(height)), MeasureSpec.AT_MOST))
                }
            }.apply { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(36)); addView(body) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f),
        )
        footer.setPadding(dp(24), dp(10), dp(24), 0)
        panel.addView(footer)
    }

    private fun dp(value: Number) = Look.dp(activity, value)

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val wide = minOf(activity.resources.displayMetrics.widthPixels, dp(560))
        val root = FrameLayout(activity).apply {
            shade.setBackgroundColor(Color.argb(150, 2, 4, 12))
            shade.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            shade.setOnClickListener { dismiss() }
            addView(shade, MATCH_PARENT, MATCH_PARENT)
            addView(panel, FrameLayout.LayoutParams(wide, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            setOnApplyWindowInsetsListener { _, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                // On the panel, not the whole window, so the shade still covers the status bar.
                panel.layoutParams = (panel.layoutParams as FrameLayout.LayoutParams).apply { topMargin = insets.getInsets(WindowInsets.Type.statusBars()).top + dp(12) }
                panel.setPadding(0, 0, 0, bars.bottom + dp(18))
                WindowInsets.CONSUMED
            }
        }
        window!!.apply {
            setDecorFitsSystemWindows(false)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            attributes = attributes.apply { blurBehindRadius = dp(14) }
            setContentView(root)
            setLayout(MATCH_PARENT, MATCH_PARENT)
        }
    }

    override fun onStart() {
        super.onStart()
        shade.alpha = 0f
        panel.translationY = dp(420).toFloat()
        shade.animate().alpha(1f).setDuration(260).start()
        panel.animate().translationY(0f).setDuration(520).setInterpolator(Look.EASE).start()
    }

    override fun dismiss() {
        if (leaving || !isShowing) return
        if (activity.isDestroyed || activity.isFinishing) return super.dismiss()
        leaving = true
        shade.animate().alpha(0f).setDuration(200).start()
        panel.animate().translationY(panel.height.toFloat()).setDuration(220).setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
            .withEndAction { if (!activity.isDestroyed) super.dismiss() }.start()
    }

    @SuppressLint("ClickableViewAccessibility") // Tapping outside and the back gesture do the same.
    private fun dragToClose(handle: View) {
        var from = 0f
        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { from = event.rawY; panel.animate().cancel() }
                MotionEvent.ACTION_MOVE -> panel.translationY = maxOf(0f, event.rawY - from)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (panel.translationY > panel.height / 5f) dismiss()
                    else panel.animate().translationY(0f).setDuration(360).setInterpolator(Look.EASE).start()
            }
            true
        }
    }

    // ---- What can go in it ----

    fun button(label: String, kind: Look.Kind = Look.Kind.GLASS, closes: Boolean = true, onClick: () -> Unit = {}) = apply {
        footer.put(
            Look.button(activity, label, kind) {
                if (closes) dismiss()
                onClick()
            },
            if (footer.childCount == 0) 6 else 10,
        )
    }

    fun note(text: CharSequence, top: Number = 12) = Look.body(activity, text).also {
        it.setPadding(dp(24), 0, dp(24), 0)
        body.put(it, top)
    }

    fun heading(text: String) = body.put(Look.text(activity, text, 13.5f, 550, Look.MUTED).apply { setPadding(dp(24), dp(20), dp(24), dp(8)) })

    /** One of several to choose from. */
    fun choice(title: String, detail: String, chosen: Boolean, onClick: () -> Unit) = body.put(
        LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(62)
            setPadding(dp(24), dp(11), dp(24), dp(11))
            background = Look.pressable(Look.rounded(activity, if (chosen) Look.CARD else Color.TRANSPARENT, 0))
            contentDescription = "$title, $detail" + if (chosen) ", chosen" else ""
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClick()
            }
            addView(
                Look.column(activity) {
                    addView(Look.text(activity, title, 16.5f, 560))
                    if (detail.isNotEmpty()) put(Look.text(activity, detail, 14f, 430, Look.MUTED).apply { setLineSpacing(0f, 1.15f) }, 5)
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            if (chosen) addView(ImageView(activity).apply { setImageResource(R.drawable.ic_check) }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { leftMargin = dp(16) })
        },
    )

    fun field(label: String, hint: String, value: String = "", secret: Boolean = false): EditText {
        val field = EditText(activity).apply {
            Look.style(this, 450)
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(110, 214, 226, 255))
            this.hint = hint
            contentDescription = label
            background = Look.rounded(activity, Look.CARD, 16, Look.LINE)
            setPadding(dp(16), dp(15), dp(16), dp(15))
            inputType = InputType.TYPE_CLASS_TEXT or if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI
            if (secret) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(value)
            // Changing the kind of input resets the typeface.
            Look.style(this, 450)
        }
        body.put(
            Look.column(activity) {
                setPadding(dp(24), dp(6), dp(24), dp(8))
                addView(Look.text(activity, label, 13.5f, 550, Look.MUTED))
                put(field, 8)
            },
        )
        return field
    }
}
