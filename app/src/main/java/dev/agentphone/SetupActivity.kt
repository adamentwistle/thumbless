package dev.agentphone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import dev.agentphone.Look.onPress
import dev.agentphone.Look.put
import dev.agentphone.Look.space

/** Four things to switch on, one for each finger. The hand fills in as they are done. */
class SetupActivity : Activity() {
    private lateinit var store: Store
    private lateinit var connect: Connect
    private lateinit var mark: Mark
    private lateinit var list: LinearLayout
    private lateinit var foot: LinearLayout
    private var doneBefore = -1

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        store = Store(this)
        connect = Connect(this, store, ::refresh)
        window.setDecorFitsSystemWindows(false)
        mark = Mark(this, 104).apply { lit = 0 }
        list = Look.column(this)
        foot = Look.column(this)
        val page = Look.column(this) {
            space()
            addView(mark, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = -dp(19) }) // Lines the hand up with the text.
            put(Look.headline(context, "Your phone,\nhands free."), 26)
            put(Look.body(context, "Say what you want done and Thumbless does the tapping. Switch on one thing for each finger."), 14)
            put(list, 30)
            space()
            put(foot, 24)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(page)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val side = Look.gutter(context, 520)
                view.setPadding(bars.left + side, bars.top + dp(24), bars.right + side, bars.bottom + dp(16))
                insets
            }
        }
        setContentView(
            FrameLayout(this).apply {
                addView(LightView(context, LightView.HOME, LightView.SLOW), MATCH_PARENT, MATCH_PARENT)
                addView(scroll, MATCH_PARENT, MATCH_PARENT)
            },
        )
        for (i in 0 until page.childCount) Look.arrive(page.getChildAt(i), i)
    }

    private fun dp(value: Number) = Look.dp(this, value)

    override fun onResume() {
        super.onResume()
        store.welcomed = true
        refresh()
        // Android can take a moment to start phone control after it is switched on.
        list.postDelayed({ if (!isDestroyed) refresh() }, 1200)
    }

    private class Item(val title: String, val why: String, val done: Boolean, val needed: Boolean, val act: () -> Unit)

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val items = listOf(
            Item("Phone control", "Lets it tap and type for you", PhoneService.instance != null, true, connect::phoneControl),
            Item("AI connection", "The model that works out each step", store.apiKey != null, true, connect::connection),
            Item("Microphone", "Talk instead of typing", granted(Manifest.permission.RECORD_AUDIO), false) { askForMicrophone() },
            Item("Contacts", "Asks which Sam when you know two", People.allowed(this), false, connect::contacts),
        )
        val done = items.count { it.done }
        mark.lit = done
        if (doneBefore in 0 until done) mark.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        doneBefore = done

        list.removeAllViews()
        list.background = Look.glass(this, 26)
        list.clipToOutline = true
        items.forEachIndexed { index, item ->
            if (index > 0) list.addView(View(this).apply { setBackgroundColor(Look.LINE) }, LinearLayout.LayoutParams(MATCH_PARENT, 1).apply { leftMargin = dp(18); rightMargin = dp(18) })
            list.addView(row(item))
        }
        foot.removeAllViews()
        val ready = items.none { it.needed && !it.done }
        val next = items.firstOrNull { !it.done && (it.needed || ready) }
        if (ready) foot.addView(Look.button(this, "Start", Look.Kind.SOLID) { finish() })
        else foot.addView(Look.button(this, "Turn on ${next!!.title.lowercase().replace("ai ", "AI ")}", Look.Kind.SOLID, next.act))
        foot.put(Look.button(this, "Later") { finish() }.apply { visibility = if (ready) View.GONE else View.VISIBLE }, 10)
    }

    private fun row(item: Item) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(70)
        setPadding(dp(18), dp(12), dp(14), dp(12))
        addView(
            Look.column(context) {
                addView(Look.text(context, item.title, 16.5f, 570))
                put(Look.text(context, item.why, 14f, 430, Look.MUTED), 5)
            },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        contentDescription = "${item.title}, ${if (item.done) "on" else item.why}"
        if (item.done) {
            addView(ImageView(context).apply { setImageResource(R.drawable.ic_check) }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(6) })
        } else {
            addView(Look.text(context, if (item.needed) "Turn on" else "Optional", 14.5f, 560, if (item.needed) Look.SKY else Look.MUTED), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(12); rightMargin = dp(6) })
            background = Look.pressable(Look.rounded(context, 0, 0))
            onPress(item.act)
        }
    }

    private fun askForMicrophone() = requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        val refused = results.firstOrNull() == PackageManager.PERMISSION_DENIED
        // After two refusals Android stops asking, so the only way left is its settings page.
        if (refused && !shouldShowRequestPermissionRationale(permissions[0])) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        refresh()
    }
}
