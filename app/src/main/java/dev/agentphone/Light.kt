package dev.agentphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.os.SystemClock
import android.view.RoundedCorner
import android.view.View
import java.time.LocalTime

/** A moving light drawn by the graphics chip. Holds still if the user has turned animations off. */
@SuppressLint("ViewConstructor")
class LightView(context: Context, source: String, private val framesPerSecond: Int = 60) : View(context) {
    private val shader = RuntimeShader(COMMON + source)
    private val paint = Paint().also { it.shader = shader }
    private val began = SystemClock.uptimeMillis()
    private var shown = 0f

    /** 0 to 1: how loud the user is speaking. */
    @Volatile var level = 0f

    /** The home sky, matched to the time of day whenever the screen comes back. */
    private var sky = Sky.at(LocalTime.now())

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
        shader.setFloatUniform("high", sky.high)
        shader.setFloatUniform("mid", sky.mid)
        shader.setFloatUniform("deep", sky.deep)
        shader.setFloatUniform("side", sky.side)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        if (ValueAnimator.areAnimatorsEnabled() && isShown) {
            if (framesPerSecond >= 60) postInvalidateOnAnimation() else postInvalidateDelayed(1000L / framesPerSecond)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) return
        sky = Sky.at(LocalTime.now())
        invalidate()
    }

    companion object {
        /** Frames a second for the home light, which drifts too slowly for more to be seen. */
        const val SLOW = 12

        private const val COMMON = """
            uniform float2 size;
            uniform float time;
            uniform float level;
            uniform float corner;
            uniform float unit;
            uniform float3 high;
            uniform float3 mid;
            uniform float3 deep;
            uniform float3 side;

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

        /** Home: daylight falling from the top of the screen into night, in the colours of the hour. */
        const val HOME = """
            half4 main(float2 p) {
                float2 u = p / size;
                // On a nearly square unfolded screen the light would otherwise reach the cards and wash them out.
                float aspect = max(size.y / size.x, 2.1);
                float2 sun = float2(0.62 + 0.07 * sin(time * 0.21), -0.10 + 0.03 * sin(time * 0.17));
                float d = length((u - sun) * float2(0.80, 0.52 * aspect));
                float2 low = float2(1.05, 0.34 + 0.03 * sin(time * 0.13));
                float e = length((u - low) * float2(1.0, 0.8 * aspect));
                float3 c = float3(0.012, 0.022, 0.066);
                c = mix(c, deep, smoothstep(0.95, 0.15, d));
                c = mix(c, mid, smoothstep(0.66, 0.05, d));
                c = mix(c, high, smoothstep(0.42, 0.0, d));
                c += side * smoothstep(0.7, 0.0, e);
                return half4(half3(c + grain(p) * 0.012), 1.0);
            }
        """

        /** Listening: light gathers round the edge and a bright core swells with the voice. */
        const val LISTENING = """
            float blob(float2 u, float2 at, float2 r) { return exp(-dot((u - at) / r, (u - at) / r)); }

            half4 main(float2 p) {
                float2 u = p / size;
                // Each side glows on its own and they blend, which leaves no crease in the corners.
                float2 edge = min(p, size - p) / min(size.x, size.y);
                float3 c = mix(float3(0.45, 0.40, 0.60), float3(0.015, 0.05, 0.05), smoothstep(0.30, 0.86, u.y));
                float swell = 1.0 + 0.55 * level + 0.05 * sin(time * 1.7);
                c = mix(c, float3(0.80, 0.70, 0.46), 0.6 * blob(u, float2(0.5, 0.60), float2(0.50, 0.09)));
                c = mix(c, float3(1.0), blob(u, float2(0.5, 0.50 + 0.006 * sin(time)), float2(0.27, 0.125) * swell));
                float2 base = float2(0.5 + 0.03 * sin(time * 0.9), 0.80);
                c = mix(c, float3(0.42, 0.16, 0.92), blob(u, base, float2(0.36, 0.085) * swell));
                c = mix(c, float3(0.80, 0.48, 0.98), 0.75 * blob(u, base + float2(0.0, 0.012), float2(0.22, 0.045) * swell));
                float width = 0.10 + 0.05 * level;
                float2 near = exp(-edge * edge / (width * width));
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

/** The colours of the light at one time of day. */
class Sky(val high: FloatArray, val mid: FloatArray, val deep: FloatArray, val side: FloatArray) {
    private fun towards(other: Sky, part: Float): Sky {
        fun mix(a: FloatArray, b: FloatArray) = FloatArray(3) { a[it] + (b[it] - a[it]) * part }
        return Sky(mix(high, other.high), mix(mid, other.mid), mix(deep, other.deep), mix(side, other.side))
    }

    companion object {
        private fun rgb(r: Double, g: Double, b: Double) = floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat())

        private val NIGHT = Sky(rgb(0.24, 0.38, 0.86), rgb(0.09, 0.16, 0.58), rgb(0.03, 0.06, 0.30), rgb(0.05, 0.02, 0.18))
        private val DAWN = Sky(rgb(0.99, 0.74, 0.60), rgb(0.42, 0.45, 0.90), rgb(0.05, 0.14, 0.52), rgb(0.14, 0.05, 0.26))
        private val DAY = Sky(rgb(0.20, 0.66, 0.97), rgb(0.06, 0.40, 0.86), rgb(0.02, 0.13, 0.56), rgb(0.03, 0.05, 0.30))
        private val DUSK = Sky(rgb(0.98, 0.55, 0.52), rgb(0.44, 0.26, 0.82), rgb(0.07, 0.09, 0.48), rgb(0.12, 0.03, 0.26))
        private val DIAL = listOf(0f to NIGHT, 5f to NIGHT, 6.5f to DAWN, 9f to DAY, 16f to DAY, 18.5f to DUSK, 21f to NIGHT, 24f to NIGHT)

        fun at(time: LocalTime): Sky {
            val hour = time.hour + time.minute / 60f
            val next = DIAL.indexOfFirst { it.first > hour }
            val (from, before) = DIAL[next - 1]
            val (to, after) = DIAL[next]
            return before.towards(after, (hour - from) / (to - from))
        }
    }
}
