package dev.agentphone

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.animation.TimeInterpolator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Colours, type, controls and motion, shared by every screen and by the card over other apps. */
object Look {
    val INK = Color.rgb(4, 7, 20)
    val PANEL = Color.rgb(14, 19, 38)
    val SKY = Color.rgb(134, 190, 255)
    val MUTED = Color.argb(176, 214, 226, 255)
    val CARD = Color.argb(24, 190, 212, 255)
    val LINE = Color.argb(28, 200, 220, 255)
    val DANGER = Color.rgb(255, 138, 138)

    /** Quick to start, slow to settle. Used for everything that moves. */
    val EASE: TimeInterpolator = PathInterpolator(0.16f, 1f, 0.3f, 1f)

    fun dp(context: Context, value: Number) = (value.toFloat() * context.resources.displayMetrics.density).toInt()

    // ---- Type ----

    fun text(context: Context, value: CharSequence, size: Float, weight: Int = 450, color: Int = Color.WHITE) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        style(this, weight)
    }

    fun style(view: TextView, weight: Int) {
        view.typeface = view.resources.getFont(R.font.hanken)
        view.fontVariationSettings = "'wght' $weight"
        view.includeFontPadding = false
    }

    fun headline(context: Context, value: String, size: Float = 40f) = text(context, value, size, 620).apply {
        letterSpacing = -0.032f
        setLineSpacing(0f, 0.9f)
        isAccessibilityHeading = true
    }

    fun body(context: Context, value: CharSequence, color: Int = MUTED) = text(context, value, 15.5f, 430, color).apply { setLineSpacing(0f, 1.24f) }

    /** A command such as "Text {who} on WhatsApp", with the parts that change picked out in colour. */
    fun sentence(say: String): CharSequence {
        val out = SpannableStringBuilder()
        var at = 0
        for (blank in Regex("\\{([^{}]*)\\}").findAll(say)) {
            out.append(say, at, blank.range.first)
            out.append(blank.groupValues[1].replace('_', ' '), ForegroundColorSpan(SKY), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            at = blank.range.last + 1
        }
        return out.append(say.substring(at))
    }

    // ---- Surfaces ----

    fun rounded(context: Context, color: Int, radius: Number, line: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radius).toFloat()
        if (line != 0) setStroke(maxOf(1, dp(context, 0.75)), line)
    }

    /** Lit from above, like a sheet of glass. */
    fun glass(context: Context, radius: Number) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.argb(38, 196, 216, 255), Color.argb(18, 180, 205, 255)),
    ).apply {
        cornerRadius = dp(context, radius).toFloat()
        setStroke(maxOf(1, dp(context, 0.75)), LINE)
    }

    fun pressable(shape: Drawable, tint: Int = Color.argb(40, 255, 255, 255)): Drawable =
        RippleDrawable(ColorStateList.valueOf(tint), shape, shape)

    // ---- Controls ----

    private fun speakAsButton(view: View) {
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
    }

    /** Makes a view a button that gives slightly under the finger. */
    fun <T : View> T.onPress(onClick: () -> Unit): T = apply {
        isClickable = true
        isFocusable = true
        speakAsButton(this)
        setOnClickListener { onClick() }
        fun scale(to: Float, ms: Long) = AnimatorSet().apply {
            playTogether(ObjectAnimator.ofFloat(null, View.SCALE_X, to), ObjectAnimator.ofFloat(null, View.SCALE_Y, to))
            duration = ms
            interpolator = EASE
        }
        stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), scale(0.965f, 120))
            addState(intArrayOf(), scale(1f, 420))
        }
    }

    enum class Kind { SOLID, GLASS, DANGER }

    fun button(context: Context, label: String, kind: Kind = Kind.GLASS, onClick: () -> Unit) =
        text(context, label, 16f, 600, if (kind == Kind.SOLID) INK else if (kind == Kind.DANGER) DANGER else Color.WHITE).apply {
            background = if (kind == Kind.SOLID) pressable(rounded(context, Color.WHITE, 26), Color.argb(40, 4, 7, 20)) else pressable(rounded(context, CARD, 26))
            gravity = Gravity.CENTER
            minHeight = dp(context, 52)
            setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 10))
            onPress(onClick)
        }

    /** A small button for the top bar and the ends of rows. */
    fun pill(context: Context, label: CharSequence, solid: Boolean = false, onClick: () -> Unit) =
        text(context, label, 14.5f, 580, if (solid) INK else Color.WHITE).apply {
            background = if (solid) pressable(rounded(context, Color.WHITE, 24), Color.argb(40, 4, 7, 20)) else pressable(glass(context, 24))
            gravity = Gravity.CENTER
            minHeight = dp(context, 44)
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 8))
            onPress(onClick)
        }

    fun round(context: Context, icon: Int, label: String, size: Int = 48, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(icon)
        contentDescription = label
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val pad = dp(context, size / 4)
        setPadding(pad, pad, pad, pad)
        background = pressable(glass(context, size))
        layoutParams = LinearLayout.LayoutParams(dp(context, size), dp(context, size))
        onPress(onClick)
    }

    fun toggle(context: Context, title: String, on: Boolean, onChange: (Boolean) -> Unit) = Switch(context).apply {
        text = title
        textSize = 16f
        style(this, 530)
        setTextColor(Color.WHITE)
        isChecked = on
        showText = false
        minHeight = dp(context, 64)
        setLineSpacing(0f, 1.15f)
        setPadding(dp(context, 18), dp(context, 12), dp(context, 16), dp(context, 12))
        switchPadding = dp(context, 16)
        fun states(whenOn: Drawable, whenOff: Drawable) = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), whenOn)
            addState(intArrayOf(), whenOff)
            setEnterFadeDuration(140)
            setExitFadeDuration(140)
        }
        fun track(color: Int, line: Int) = rounded(context, color, 16, line).apply { setSize(dp(context, 52), dp(context, 32)) }
        fun thumb(color: Int) = Knob(color, dp(context, 32))
        trackTintList = null
        thumbTintList = null
        trackDrawable = states(track(Color.WHITE, 0), track(Color.argb(30, 200, 220, 255), LINE))
        thumbDrawable = states(thumb(INK), thumb(Color.argb(200, 214, 226, 255)))
        switchMinWidth = dp(context, 52)
        background = pressable(rounded(context, Color.TRANSPARENT, 0))
        setOnCheckedChangeListener { view, value ->
            view.performHapticFeedback(if (value) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.CLOCK_TICK)
            onChange(value)
        }
    }

    /** A circle with space round it. An InsetDrawable would do, but Switch counts its insets twice. */
    private class Knob(color: Int, private val size: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = color }
        private val solid = paint.alpha

        override fun getIntrinsicWidth() = size
        override fun getIntrinsicHeight() = size
        override fun draw(canvas: Canvas) = canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), size * 0.375f, paint)
        override fun setAlpha(alpha: Int) { paint.alpha = solid * alpha / 255 }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    // ---- Layout ----

    fun column(context: Context, fill: LinearLayout.() -> Unit = {}) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; fill() }

    fun LinearLayout.put(view: View, top: Number = 0, width: Int = MATCH_PARENT, height: Int = WRAP_CONTENT, weight: Float = 0f) =
        addView(view, LinearLayout.LayoutParams(width, height, weight).apply { topMargin = dp(context, top) })

    fun LinearLayout.space() = addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))

    /** Side padding that keeps text a readable width on the unfolded screen. */
    fun gutter(context: Context, widest: Int = 600): Int {
        val spare = context.resources.displayMetrics.widthPixels - dp(context, widest)
        return maxOf(dp(context, 18), spare / 2)
    }

    /** A scrolling page with a back button, a big title, and content that fades under the status bar. */
    fun page(context: Context, title: String, content: LinearLayout, onBack: () -> Unit): View {
        val back = round(context, R.drawable.ic_back, "Back", onClick = onBack)
        val whole = column(context) {
            addView(back)
            put(headline(context, title), 26)
            put(content)
        }
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(whole)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left + gutter(context), bars.top + dp(context, 8), bars.right + gutter(context), bars.bottom + dp(context, 32))
                insets
            }
        }
        // Keeps the clock readable when rows scroll beneath it.
        val shade = View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(INK, Color.argb(210, 4, 7, 20), Color.TRANSPARENT))
            setOnApplyWindowInsetsListener { view, insets ->
                view.layoutParams = view.layoutParams.apply { height = insets.getInsets(WindowInsets.Type.statusBars()).top + dp(context, 14) }
                insets
            }
        }
        return FrameLayout(context).apply {
            setBackgroundColor(INK)
            addView(scroll, MATCH_PARENT, MATCH_PARENT)
            addView(shade, FrameLayout.LayoutParams(MATCH_PARENT, dp(context, 40), Gravity.TOP))
        }
    }

    /** Rises into place. [order] staggers a group. */
    fun arrive(view: View, order: Int = 0) {
        view.alpha = 0f
        view.translationY = dp(view.context, 18).toFloat()
        view.animate().alpha(1f).translationY(0f).setStartDelay(40L + order * 55L).setDuration(620).setInterpolator(EASE).start()
    }
}
