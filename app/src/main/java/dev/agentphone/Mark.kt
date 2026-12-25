package dev.agentphone

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The hand with no thumb, and the app's one moving part. Its four fingers rise with the user's voice,
 * drum while it is working, and fill in one at a time during setup.
 */
@SuppressLint("ViewConstructor")
class Mark(context: Context, private val sizeDp: Int) : View(context) {
    enum class Mood { STILL, LISTENING, WORKING }

    var mood = Mood.STILL
        set(value) {
            if (field == value) return
            field = value
            since = SystemClock.uptimeMillis()
            invalidate()
        }

    /** 0 to 1: how loud the user is speaking. */
    @Volatile var level = 0f

    /** How many fingers are lit, from the left. */
    var lit = 4
        set(value) { field = value; invalidate() }

    private var since = 0L
    private var loud = 0f
    private var drawnAt = 0L

    /** How far each finger is from rest, in icon units. Down is positive. */
    private val bend = FloatArray(4)
    private val glow = FloatArray(4) { 1f }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val alive = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 72f, 26f, COLOURS, null, Shader.TileMode.REPEAT)
    }
    private val turn = Matrix()
    private val shape = Path()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(width: Int, height: Int) = setMeasuredDimension(Look.dp(context, sizeDp), Look.dp(context, sizeDp))

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val moving = ValueAnimator.areAnimatorsEnabled()
        // Real time, not frames, so it moves the same on a 60 and a 120 Hz screen.
        val passed = min(50L, now - drawnAt) / 1000f
        drawnAt = now
        val time = (now - since) / 1000f
        loud += (level - loud) * (1 - exp(-passed * 14))
        var busy = mood != Mood.STILL
        for (i in 0..3) {
            val wanted = if (!moving) 0f else when (mood) {
                Mood.STILL -> 0f
                Mood.LISTENING -> 7f - loud * (11f + 2f * sin(time * 9f + i * 1.9f)) - 1.6f * sin(time * 2.4f + i * 0.9f)
                // One finger after the other, little finger first, the way people drum on a table.
                Mood.WORKING -> 11f * max(0f, sin(time * 5.4f + i * 0.75f)).let { it * it * it }
            }
            bend[i] += (wanted - bend[i]) * (1 - exp(-passed * 18))
            val light = if (i < lit) 1f else 0.2f
            glow[i] = if (moving) glow[i] + (light - glow[i]) * (1 - exp(-passed * 5)) else light
            if (kotlin.math.abs(bend[i] - wanted) > 0.05f || kotlin.math.abs(glow[i] - light) > 0.01f) busy = true
        }

        val scale = min(width, height) / 58f
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(scale, scale)
        canvas.translate(-CENTRE_X, -CENTRE_Y)
        val paint = if (mood == Mood.WORKING) alive.also {
            turn.setTranslate(time * 34f % 72f, 0f)
            it.shader.setLocalMatrix(turn)
        } else solid
        if (glow.all { it > 0.99f }) {
            shape.rewind()
            for (i in 0..3) finger(i, PALM + 2)
            palm(LEFT, RIGHT)
            canvas.drawPath(shape, paint)
        } else {
            // Each finger with its own quarter of the palm, so it can light up separately.
            for (i in 0..3) {
                shape.rewind()
                val from = if (i == 0) LEFT else FINGERS[i] - 0.95f
                val to = if (i == 3) RIGHT else FINGERS[i + 1] - 0.95f
                canvas.save()
                canvas.clipRect(from, 0f, to, 108f)
                finger(i, PALM + 2)
                palm(LEFT, RIGHT)
                solid.alpha = (glow[i] * 255).toInt()
                canvas.drawPath(shape, solid)
                canvas.restore()
            }
            solid.alpha = 255
        }
        if (busy && moving && isShown) postInvalidateOnAnimation()
    }

    private fun finger(i: Int, bottom: Float) {
        val top = min(TOPS[i] + bend[i], PALM - 3)
        val r = WIDE / 2
        shape.addRoundRect(FINGERS[i], top, FINGERS[i] + WIDE, bottom, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
    }

    private fun palm(from: Float, to: Float) =
        shape.addRoundRect(from, PALM, to, 77.5f, floatArrayOf(0f, 0f, 0f, 0f, 13f, 13f, 13f, 13f), Path.Direction.CW)

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }

    companion object {
        // The same drawing as ic_hand.xml.
        private val FINGERS = floatArrayOf(36f, 45.5f, 55f, 64.5f)
        private val TOPS = floatArrayOf(38.5f, 31f, 33f, 42f)
        private const val WIDE = 7.6f
        private const val PALM = 58f
        private const val LEFT = 36f
        private const val RIGHT = 72.1f
        private const val CENTRE_X = 54.05f
        private const val CENTRE_Y = 54.25f

        /** Only used while it is doing something, so colour always means "I am working". */
        private val COLOURS = intArrayOf(
            Color.rgb(140, 196, 255), Color.rgb(196, 160, 255), Color.rgb(255, 158, 196), Color.rgb(255, 200, 146), Color.rgb(140, 196, 255),
        )
    }
}
