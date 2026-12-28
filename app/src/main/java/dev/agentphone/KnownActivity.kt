package dev.agentphone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import dev.agentphone.Look.onPress
import dev.agentphone.Look.put

/** Everything it has learned to do quickly: what to say, the steps it follows, and a way to forget it. */
class KnownActivity : Activity() {
    private lateinit var store: Store
    private lateinit var column: LinearLayout
    private var open: String? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        window.setDecorFitsSystemWindows(false)
        column = Look.column(this)
        setContentView(Look.page(this, "What it knows", column, ::finish))
        refresh()
        for (i in 0 until column.childCount) Look.arrive(column.getChildAt(i), i)
    }

    private fun dp(value: Number) = Look.dp(this, value)

    private fun refresh() {
        column.removeAllViews()
        val routes = store.routes().asReversed()
        val apps = store.lessonApps()
        column.put(
            Look.body(
                this,
                if (routes.isEmpty() && apps.isEmpty()) "Nothing yet. After a command works, it saves the quickest way to do it again, and it shows up here."
                else "It worked these out by doing them. Next time it goes straight there.",
            ),
            14,
        )
        routes.forEachIndexed { index, route -> column.put(card(route), if (index == 0) 26 else 12) }
        if (apps.isNotEmpty()) {
            column.put(Look.text(this, "Notes about apps", 14f, 550, Look.MUTED).apply { setPadding(dp(4), 0, 0, 0) }, 34)
            for (app in apps) {
                column.put(
                    Look.column(this) {
                        background = Look.glass(context, 24)
                        setPadding(dp(18), dp(18), dp(18), dp(18))
                        addView(Look.text(context, appName(app), 16.5f, 570))
                        for (lesson in store.lessons(app)) put(Look.body(context, lesson), 10)
                    },
                    12,
                )
            }
        }
        if (routes.isNotEmpty() || apps.isNotEmpty()) column.put(Look.button(this, "Forget everything", Look.Kind.DANGER) { forgetAll() }, 32)
    }

    private fun card(route: Route) = Look.column(this) {
        background = Look.pressable(Look.glass(context, 24))
        setPadding(dp(18), dp(18), dp(18), dp(18))
        addView(Look.text(context, Look.sentence(route.say.ifBlank { route.purpose }), 18f, 560).apply { setLineSpacing(0f, 1.18f) })
        put(Look.text(context, "${route.purpose}  ·  ${route.steps.size} steps" + (if (route.fails > 0) "  ·  went wrong last time" else ""), 14f, 450, Look.MUTED).apply { setLineSpacing(0f, 1.2f) }, 10)
        if (open == route.name) {
            put(steps(context, route.steps.map(::describe)), 18)
            put(
                LinearLayout(context).apply {
                    addView(Look.pill(context, "Forget") { store.removeRoute(route.name); refresh() })
                    if (route.say.isNotBlank()) {
                        addView(
                            Look.pill(context, "Use it", solid = true) { use(route.say) },
                            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) },
                        )
                    }
                },
                18,
            )
        }
        onPress { open = if (open == route.name) null else route.name; refresh() }
    }

    private fun use(say: String) {
        startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_FILL).putExtra("say", say).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    private fun forgetAll() = Sheet(this, "Forget everything?", "Commands will still work, but the first time will be slower again.")
        .button("Forget everything", Look.Kind.DANGER) { store.clearLessons(); store.clearRoutes(); refresh() }
        .button("Keep")
        .show()

    private fun appName(pkg: String) = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }

    private fun describe(step: Step): String {
        val what = step.target.ifEmpty { step.id.replace('_', ' ') }
        val value = step.value.ifEmpty { step.target }
        return when (step.action) {
            "open_app", "open_url" -> "Open $value"
            "open_settings" -> "Open ${value.replace('_', ' ')} in Settings"
            "tap" -> if (step.turns || step.value.startsWith("{")) "Turn $what ${step.value}" else "Tap $what"
            "long_press" -> "Press and hold $what"
            "type" -> "Type ${step.value}"
            "paste" -> "Paste"
            "enter" -> "Press enter"
            "scroll" -> "Scroll ${step.value.ifEmpty { "down" }}"
            "press" -> "Press ${step.value.ifEmpty { "back" }}"
            else -> "Wait"
        }
    }

    companion object {
        /** A list of steps threaded on a line. */
        fun steps(context: Context, steps: List<String>, live: Boolean = false) = Look.column(context) {
            steps.forEachIndexed { index, step ->
                val now = live && index == steps.lastIndex
                addView(
                    LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(Dot(context, index > 0, index < steps.lastIndex, now), LinearLayout.LayoutParams(Look.dp(context, 14), Look.dp(context, 30)))
                        addView(
                            Look.text(context, Look.sentence(step), 14.5f, if (now) 540 else 450, if (now) Color.WHITE else Look.MUTED).apply {
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            },
                            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = Look.dp(context, 12) },
                        )
                    },
                )
            }
        }
    }

    private class Dot(context: Context, private val above: Boolean, private val below: Boolean, private val bright: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val x = width / 2f
            val y = height / 2f
            val unit = resources.displayMetrics.density
            paint.color = Look.LINE
            paint.strokeWidth = 1.5f * unit
            if (above) canvas.drawLine(x, 0f, x, y - 6 * unit, paint)
            if (below) canvas.drawLine(x, y + 6 * unit, x, height.toFloat(), paint)
            paint.color = if (bright) Color.WHITE else Look.SKY
            canvas.drawCircle(x, y, (if (bright) 3.5f else 2.5f) * unit, paint)
        }
    }
}
