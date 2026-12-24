package dev.agentphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.RoundedCorner
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Colours, type and the moving light, shared by every screen and by the card over other apps. */
object Look {
    val INK = Color.rgb(4, 7, 20)
    val BLUE = Color.rgb(34, 132, 236)
    val MUTED = Color.argb(170, 214, 226, 255)
    val CARD = Color.argb(26, 190, 212, 255)
    val LINE = Color.argb(30, 200, 220, 255)

    fun dp(context: Context, value: Number) = (value.toFloat() * context.resources.displayMetrics.density).toInt()

    fun text(context: Context, value: String, size: Float, weight: Int = 450, color: Int = Color.WHITE) = TextView(context).apply {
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

    fun headline(context: Context, value: String) = text(context, value, 38f, 650).apply {
        letterSpacing = -0.025f
        setLineSpacing(0f, 1.04f)
    }

    fun rounded(context: Context, color: Int, radius: Number, line: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radius).toFloat()
        if (line != 0) setStroke(dp(context, 1), line)
    }

    fun pressable(shape: Drawable): Drawable = RippleDrawable(ColorStateList.valueOf(Color.argb(50, 255, 255, 255)), shape, shape)

    /** The warm gradient, kept for the one thing on a screen that needs attention. */
    fun attention(context: Context) = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(Color.rgb(255, 158, 88), Color.rgb(228, 84, 160), Color.rgb(140, 84, 232)),
    ).apply { cornerRadius = dp(context, 24).toFloat() }

    fun pill(context: Context, label: String, shape: Drawable, onClick: () -> Unit) = text(context, label, 15f, 600).apply {
        background = pressable(shape)
        gravity = Gravity.CENTER
        minHeight = dp(context, 44)
        setPadding(dp(context, 18), dp(context, 8), dp(context, 18), dp(context, 8))
        contentDescription = label
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Button"
            }
        }
    }

    fun round(context: Context, icon: Int, label: String, color: Int = CARD, onClick: () -> Unit) = ImageView(context).apply {
        setImageResource(icon)
        contentDescription = label
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        val pad = dp(context, 12)
        setPadding(pad, pad, pad, pad)
        background = pressable(GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) })
        layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 48))
        setOnClickListener { onClick() }
    }

    /** The little pearl that stands for the agent. */
    fun pearl(context: Context, size: Int = 26) = View(context).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(Color.WHITE, Color.rgb(150, 196, 255), Color.rgb(70, 92, 240)),
        ).apply { shape = GradientDrawable.OVAL }
        layoutParams = LinearLayout.LayoutParams(dp(context, size), dp(context, size))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

/** A moving light drawn by the graphics chip. Holds still if the user has turned animations off. */
@SuppressLint("ViewConstructor")
class LightView(context: Context, source: String, private val framesPerSecond: Int = 60) : View(context) {
    private val shader = RuntimeShader(COMMON + source)
    private val paint = Paint().also { it.shader = shader }
    private val began = SystemClock.uptimeMillis()
    private var shown = 0f

    /** 0 to 1: how loud the user is speaking. */
    @Volatile var level = 0f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        shown += (level - shown) * 0.18f
        val radius = rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius ?: Look.dp(context, 28)
        shader.setFloatUniform("size", width.toFloat(), height.toFloat())
        shader.setFloatUniform("time", (SystemClock.uptimeMillis() - began) / 1000f)
        shader.setFloatUniform("level", shown)
        shader.setFloatUniform("corner", radius.toFloat())
        shader.setFloatUniform("unit", resources.displayMetrics.density)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        if (ValueAnimator.areAnimatorsEnabled() && isShown) {
            if (framesPerSecond >= 60) postInvalidateOnAnimation() else postInvalidateDelayed(1000L / framesPerSecond)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }

    companion object {
        private const val COMMON = """
            uniform float2 size;
            uniform float time;
            uniform float level;
            uniform float corner;
            uniform float unit;

            // A little grain, so wide dark gradients don't show bands.
            float grain(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453) - 0.5; }

            // Distance inwards from the rounded edge of the screen.
            float inside(float2 p) {
                float2 q = abs(p - size * 0.5) - size * 0.5 + corner;
                return -(length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner);
            }

            float3 rim(float2 p) {
                float2 d = (p - size * 0.5) / size;
                float a = atan(d.y, d.x) + time * 0.35;
                float3 warm = float3(1.0, 0.66, 0.36);
                float3 pink = float3(0.94, 0.42, 0.78);
                float3 blue = float3(0.24, 0.56, 1.0);
                float3 lime = float3(0.62, 0.86, 0.36);
                float3 c = mix(warm, pink, 0.5 + 0.5 * sin(a));
                c = mix(c, blue, smoothstep(0.15, 1.0, sin(a * 2.0 + 1.3)));
                return mix(c, lime, 0.65 * smoothstep(0.55, 1.0, sin(a * 1.0 - 2.2)));
            }
        """

        /** Home: blue daylight falling from the top of the screen into night. */
        const val HOME = """
            half4 main(float2 p) {
                float2 u = p / size;
                float aspect = size.y / size.x;
                float2 sun = float2(0.62 + 0.07 * sin(time * 0.21), -0.10 + 0.03 * sin(time * 0.17));
                float d = length((u - sun) * float2(0.80, 0.52 * aspect));
                float2 low = float2(1.05, 0.34 + 0.03 * sin(time * 0.13));
                float e = length((u - low) * float2(1.0, 0.8 * aspect));
                float3 c = float3(0.012, 0.022, 0.066);
                c = mix(c, float3(0.02, 0.13, 0.56), smoothstep(0.95, 0.15, d));
                c = mix(c, float3(0.06, 0.40, 0.86), smoothstep(0.66, 0.05, d));
                c = mix(c, float3(0.20, 0.66, 0.97), smoothstep(0.42, 0.0, d));
                c += float3(0.03, 0.05, 0.30) * smoothstep(0.7, 0.0, e);
                return half4(half3(c + grain(p) * 0.012), 1.0);
            }
        """

        /** Listening: light gathers round the edge and a bright core swells with the voice. */
        const val LISTENING = """
            float blob(float2 u, float2 at, float2 r) { return exp(-dot((u - at) / r, (u - at) / r)); }

            half4 main(float2 p) {
                float2 u = p / size;
                // Each side glows on its own and they blend, which leaves no crease in the corners.
                float2 side = min(p, size - p) / min(size.x, size.y);
                float3 c = mix(float3(0.45, 0.40, 0.60), float3(0.015, 0.05, 0.05), smoothstep(0.30, 0.86, u.y));
                float swell = 1.0 + 0.55 * level + 0.05 * sin(time * 1.7);
                c = mix(c, float3(0.80, 0.70, 0.46), 0.6 * blob(u, float2(0.5, 0.60), float2(0.50, 0.09)));
                c = mix(c, float3(1.0), blob(u, float2(0.5, 0.50 + 0.006 * sin(time)), float2(0.27, 0.125) * swell));
                float2 base = float2(0.5 + 0.03 * sin(time * 0.9), 0.80);
                c = mix(c, float3(0.42, 0.16, 0.92), blob(u, base, float2(0.36, 0.085) * swell));
                c = mix(c, float3(0.80, 0.48, 0.98), 0.75 * blob(u, base + float2(0.0, 0.012), float2(0.22, 0.045) * swell));
                float width = 0.10 + 0.05 * level;
                float2 near = exp(-side * side / (width * width));
                float glow = 1.0 - (1.0 - near.x) * (1.0 - near.y);
                c = mix(c, rim(p), 0.95 * glow);
                // Keeps white text readable at the top whatever the light is doing.
                c *= 1.0 - 0.34 * smoothstep(0.42, 0.10, u.y) * (1.0 - glow);
                return half4(half3(c + grain(p) * 0.014), 1.0);
            }
        """

        /** Working in another app: only the rim, so the app stays visible. */
        const val RIM = """
            half4 main(float2 p) {
                float edge = max(inside(p), 0.0) / unit;
                float breathe = 0.80 + 0.20 * sin(time * 2.2);
                float a = breathe * (0.85 * exp(-edge / 5.0) + 0.40 * exp(-edge / 17.0));
                if (inside(p) < 0.0) a = breathe;
                a = clamp(a, 0.0, 1.0);
                return half4(half3(rim(p) * a), a);
            }
        """
    }
}
