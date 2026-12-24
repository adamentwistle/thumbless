package dev.agentphone

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** A tool could not do what was asked. The message goes back to the model. */
class ToolError(message: String) : Exception(message)

/** The agent's eyes and hands: reads the screen, and taps, types and scrolls on it. */
class PhoneService : AccessibilityService() {
    class Element(val node: AccessibilityNodeInfo, val label: String, val pkg: String)

    lateinit var overlay: Overlay
        private set
    lateinit var agent: Agent
        private set
    lateinit var desk: DeskServer
        private set

    @Volatile private var lastEventAt = 0L
    private var elements = mapOf<Int, Element>()
    private var nextId = 1

    override fun onServiceConnected() {
        overlay = Overlay(this)
        val store = Store(this)
        agent = Agent(this, store)
        desk = DeskServer(this, store)
        instance = this
        if (store.deskOn) desk.start()
    }

    /** Someone the user is waiting on has written. */
    fun replyArrived(message: Message) {
        val who = if (message.sender == message.chat) message.sender else "${message.sender} in ${message.chat}"
        agent.tellLater("$who wrote in ${message.app}: “${message.text}”")
        // Don't read private messages aloud from a locked phone, or cover a running command's Stop button.
        when {
            locked -> overlay.speak("${message.sender} replied")
            agent.busy || overlay.question != null -> overlay.speak("${message.sender} replied")
            else -> overlay.result("$who replied: ${message.text}")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName != packageName) lastEventAt = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        desk.stop()
        agent.stop()
        overlay.destroy()
        return super.onUnbind(intent)
    }

    // ---- Seeing ----

    val locked get() = getSystemService(KeyguardManager::class.java).isKeyguardLocked

    fun currentPackage(): String? = appWindows().firstOrNull { it.isActive }?.root?.packageName?.toString()
        ?: rootInActiveWindow?.packageName?.toString()

    private fun appWindows() = windows.filter {
        it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
            it.type != AccessibilityWindowInfo.TYPE_INPUT_METHOD
    }

    /** Waits until the screen has stopped changing, but never longer than [maxMs]. */
    fun settle(maxMs: Long = 4000, quietMs: Long = 400) {
        val start = SystemClock.uptimeMillis()
        Thread.sleep(minOf(350, quietMs))
        while (true) {
            val now = SystemClock.uptimeMillis()
            if (now - lastEventAt > quietMs || now - start > maxMs) return
            Thread.sleep(80)
        }
    }

    /**
     * The screen as text, one element per line. Numbers are never reused within a session, so a
     * number from an older screen can only fail, not hit the wrong thing.
     */
    fun describeScreen(): String {
        if (locked) return "The phone is locked. Only the user can unlock it."
        val found = LinkedHashMap<Int, Element>()
        val out = StringBuilder()
        for (window in appWindows()) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString() ?: "unknown"
            if (window.type == AccessibilityWindowInfo.TYPE_SYSTEM && !window.isActive) continue
            out.append("== ${appLabel(pkg)} ($pkg)${if (window.isActive) ", in front" else ""}\n")
            if (pkg == packageName) {
                out.append("(this is the agent's own app; open another app)\n")
                continue
            }
            walk(root, 0, pkg, found, out)
        }
        elements = found
        if (found.isEmpty()) out.append("(no readable elements; use look to see the screen)\n")
        return out.toString()
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int, pkg: String, found: MutableMap<Int, Element>, out: StringBuilder) {
        if (depth > 60 || found.size >= MAX_ELEMENTS) return
        // Some apps (Google Messages for one) report a typing box that is plainly on screen as
        // invisible. Look inside "invisible" parts, but only believe text fields found there.
        if (!node.isVisibleToUser && !(node.isEditable && onScreen(node))) {
            for (i in 0 until node.childCount) node.getChild(i)?.let { if (hasField(it)) walk(it, depth + 1, pkg, found, out) }
            return
        }
        val actionable = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
        val own = ownText(node)
        // A clickable row often has its text in children; give the row that text and skip them.
        val merged = if (own.isEmpty() && actionable && !node.isScrollable) childText(node) else ""
        val label = own.ifEmpty { merged }
        if (label.isNotEmpty() || node.isEditable || node.isScrollable || (actionable && node.viewIdResourceName != null)) {
            val id = nextId++
            found[id] = Element(node, label, pkg)
            out.append("[$id] ").append(kind(node))
            if (label.isNotEmpty()) out.append(" \"").append(label.take(300).replace('\n', ' ')).append('"')
            if (own.isEmpty() || node.isEditable) node.viewIdResourceName?.let { out.append(" id=").append(it.substringAfterLast('/')) }
            if (node.isCheckable) out.append(if (node.isChecked) " on" else " off")
            if (node.isSelected) out.append(" selected")
            if (node.isFocused && node.isEditable) out.append(" focused")
            if (!node.isEnabled) out.append(" disabled")
            out.append('\n')
            if (found.size == MAX_ELEMENTS) out.append("(more not shown; scroll to see it)\n")
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (merged.isNotEmpty() && !hasActionable(child)) continue
            walk(child, depth + 1, pkg, found, out)
        }
    }

    private fun hasField(node: AccessibilityNodeInfo, depth: Int = 0): Boolean =
        (node.isEditable && onScreen(node)) ||
            (depth < 10 && (0 until node.childCount).any { i -> node.getChild(i)?.let { hasField(it, depth + 1) } == true })

    private fun onScreen(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        val screen = getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        return !bounds.isEmpty && Rect.intersects(bounds, screen)
    }

    private fun ownText(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return if (node.text.isNullOrEmpty()) "password field, empty" else "password field, filled"
        val text = node.text?.toString()?.trim().orEmpty()
        val description = node.contentDescription?.toString()?.trim().orEmpty()
        return when {
            node.isShowingHintText -> "hint: $text"
            text.isEmpty() -> description.ifEmpty { node.hintText?.let { "hint: $it" }.orEmpty() }
            description.isEmpty() || description == text -> text
            else -> "$text ($description)"
        }
    }

    private fun childText(node: AccessibilityNodeInfo, depth: Int = 0): String {
        if (depth > 6) return ""
        return (0 until node.childCount).mapNotNull { node.getChild(it) }
            .filter { it.isVisibleToUser && !(it.isClickable || it.isEditable) }
            .map { child -> ownText(child).ifEmpty { childText(child, depth + 1) } }
            .filter { it.isNotEmpty() }
            .joinToString(" | ")
    }

    private fun hasActionable(node: AccessibilityNodeInfo, depth: Int = 0): Boolean =
        node.isClickable || node.isEditable || node.isScrollable || node.isCheckable ||
            (depth < 6 && (0 until node.childCount).any { i -> node.getChild(i)?.let { hasActionable(it, depth + 1) } == true })

    private fun kind(node: AccessibilityNodeInfo): String {
        val name = node.className?.toString()?.substringAfterLast('.').orEmpty()
        return when {
            node.isEditable -> "field"
            node.isCheckable -> "switch"
            node.isScrollable -> "scrollable"
            node.isClickable -> "button"
            name.contains("Image") -> "image"
            else -> "text"
        }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: android.content.pm.PackageManager.NameNotFoundException) {
        pkg
    }

    class Shot(val jpeg: ByteArray, val scale: Float)

    /** Coordinates the model reads off the last picture are multiplied by this to get pixels. */
    @Volatile private var shotScale = 1f

    fun screenshot(): Shot = overlay.whileHidden { capture() }

    private fun capture(): Shot {
        val result = CompletableFuture<Bitmap>()
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                val hardware = Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)!!
                result.complete(hardware.copy(Bitmap.Config.ARGB_8888, false))
                shot.hardwareBuffer.close()
            }

            override fun onFailure(code: Int) {
                result.completeExceptionally(
                    ToolError(
                        if (code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) "This app blocks screenshots."
                        else "Screenshot failed (code $code). Try again in a second.",
                    ),
                )
            }
        })
        val full = try {
            result.get(8, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause as? ToolError ?: ToolError("Screenshot failed: ${e.cause?.message}")
        } catch (e: java.util.concurrent.TimeoutException) {
            throw ToolError("Screenshot timed out.")
        }
        val scale = maxOf(1f, maxOf(full.width, full.height) / 1400f)
        val small = Bitmap.createScaledBitmap(full, (full.width / scale).toInt(), (full.height / scale).toInt(), true)
        shotScale = scale
        val bytes = ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, 75, it) }.toByteArray()
        return Shot(bytes, scale)
    }

    // ---- Acting ----

    fun element(id: Int): Element {
        val element = elements[id] ?: throw ToolError("There is no element $id on the current screen. Use the numbers in the latest screen.")
        if (!element.node.refresh()) throw ToolError("Element $id is gone; the screen changed.")
        return element
    }

    /** Everything typed into fields on screen right now: what a Send button would send. */
    fun typedText(): String = elements.values.map { it.node }
        .filter { it.isEditable && !it.isPassword && it.refresh() && !it.isShowingHintText }
        .mapNotNull { it.text?.toString()?.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    /** Apps redraw while the user is deciding. Finds the same button again, or null if unsure. */
    fun findAgain(old: Element): Element? {
        if (old.node.refresh()) return old
        describeScreen()
        return elements.values.singleOrNull {
            it.pkg == old.pkg && it.label == old.label && it.node.viewIdResourceName == old.node.viewIdResourceName
        }
    }

    /** Waits for a named thing to appear, for when a route runs ahead of the screen. */
    fun waitFor(target: String, id: String, field: Boolean, maxMs: Long = 8000): Element {
        val end = SystemClock.uptimeMillis() + maxMs
        while (true) {
            describeScreen()
            val now = elements.values.toList()
            val candidates = now.map {
                Targets.Candidate(it.label, it.node.viewIdResourceName?.substringAfterLast('/').orEmpty(), it.node.isEditable)
            }
            Targets.pick(candidates, target, id, field)?.let { return now[it] }
            if (SystemClock.uptimeMillis() > end) {
                throw ToolError("Could not find one clear match for \"${target.ifEmpty { id }}\".")
            }
            Thread.sleep(150)
        }
    }

    /** The smallest thing at a point on the last picture, so taps there get the same safety check. */
    fun elementAt(x: Int, y: Int): Element? {
        val px = (x * shotScale).toInt()
        val py = (y * shotScale).toInt()
        val bounds = Rect()
        return elements.values.filter { it.node.getBoundsInScreen(bounds); bounds.contains(px, py) }
            .minByOrNull { it.node.getBoundsInScreen(bounds); bounds.width().toLong() * bounds.height() }
    }

    fun tap(element: Element, long: Boolean) {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var node: AccessibilityNodeInfo? = element.node
        while (node != null && !(if (long) node.isLongClickable else node.isClickable)) node = node.parent
        if (node?.performAction(action) == true) return
        val bounds = Rect().also { element.node.getBoundsInScreen(it) }
        if (bounds.isEmpty) throw ToolError("That element is not on screen.")
        gesture(bounds.exactCenterX(), bounds.exactCenterY(), bounds.exactCenterX(), bounds.exactCenterY(), if (long) 700 else 60)
    }

    fun tapAt(x: Int, y: Int) = (x * shotScale to y * shotScale).let { (px, py) -> gesture(px, py, px, py, 60) }

    // Our own card must not catch a touch meant for the app underneath.
    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) =
        overlay.whileHidden { touch(x1, y1, x2, y2, ms) }

    private fun touch(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val done = CompletableFuture<Boolean>()
        val started = dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(g: GestureDescription) { done.complete(true) }
                override fun onCancelled(g: GestureDescription) { done.complete(false) }
            },
            null,
        )
        val ok = started && try {
            done.get(ms + 3000, TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            false
        }
        if (!ok) throw ToolError("The touch did not go through.")
    }

    fun type(element: Element, text: String) {
        val node = element.node
        if (node.isPassword) throw ToolError("Password fields are off limits. Ask the user to fill it in.")
        if (!node.isEditable) throw ToolError("That is not a text field. Tap it first if it opens one.")
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return
        // Some fields (often in web pages and games) only accept text the way a keyboard sends it.
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        settle(1500)
        val keyboard = inputMethod?.currentInputConnection ?: throw ToolError("That field does not accept text.")
        keyboard.commitText(text, 1, null)
    }

    fun paste(element: Element) {
        element.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!element.node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
            throw ToolError("Nothing was pasted. Copy something first, or type the text instead.")
        }
    }

    fun enter(element: Element) {
        element.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!element.node.performAction(AccessibilityAction.ACTION_IME_ENTER.id)) {
            throw ToolError("This field has no enter action. Tap the on-screen button instead.")
        }
    }

    fun scroll(element: Element?, direction: String) {
        val target = element?.node
            ?: elements.values.map { it.node }.filter { it.isScrollable }.maxByOrNull { node ->
                Rect().also { node.getBoundsInScreen(it) }.let { it.width().toLong() * it.height() }
            }
        val action = when (direction) {
            "down" -> AccessibilityAction.ACTION_SCROLL_DOWN
            "up" -> AccessibilityAction.ACTION_SCROLL_UP
            "left" -> AccessibilityAction.ACTION_SCROLL_LEFT
            "right" -> AccessibilityAction.ACTION_SCROLL_RIGHT
            else -> throw ToolError("direction must be up, down, left or right")
        }
        if (target?.performAction(action.id) == true) return
        val area = Rect()
        if (target != null) target.getBoundsInScreen(area) else rootInActiveWindow?.getBoundsInScreen(area)
        if (area.isEmpty) throw ToolError("Nothing to scroll here.")
        val dx = area.width() * 0.3f
        val dy = area.height() * 0.3f
        val (sx, sy) = when (direction) {
            "down" -> 0f to dy
            "up" -> 0f to -dy
            "right" -> dx to 0f
            else -> -dx to 0f
        }
        val cx = area.exactCenterX()
        val cy = area.exactCenterY()
        gesture(cx + sx, cy + sy, cx - sx, cy - sy, 350)
    }

    fun press(button: String) {
        val action = when (button) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> throw ToolError("button must be back, home, recents or notifications")
        }
        if (!performGlobalAction(action)) throw ToolError("The phone refused that button.")
    }

    /** [fromStart] opens the app's first screen, where Android would otherwise resume wherever it was left. */
    fun openApp(name: String, fromStart: Boolean = false) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinct()
        val match = AppMatcher.find(name, apps)
            ?: throw ToolError("No app matches \"$name\". Installed: " + apps.map { it.first }.sorted().joinToString(", "))
        val intent = packageManager.getLaunchIntentForPackage(match) ?: throw ToolError("That app can't be opened.")
        if (fromStart) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun openUrl(url: String) {
        val uri = Uri.parse(if ("://" in url) url else "https://$url")
        if (uri.scheme !in setOf("http", "https")) throw ToolError("Only web addresses can be opened.")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            throw ToolError("No browser is installed.")
        }
    }

    companion object {
        private const val MAX_ELEMENTS = 250

        /** Set while the user has the accessibility service switched on. */
        @Volatile var instance: PhoneService? = null
            private set
    }
}

object AppMatcher {
    /** [apps] is label to package. Exact label or package first, then prefix, then contains. */
    fun find(name: String, apps: List<Pair<String, String>>): String? {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return null
        val tests = listOf<(Pair<String, String>) -> Boolean>(
            { it.first.lowercase() == wanted || it.second == wanted },
            { it.first.lowercase().startsWith(wanted) },
            { it.first.lowercase().contains(wanted) },
        )
        return tests.firstNotNullOfOrNull { test -> apps.filter(test).minByOrNull { it.first.length }?.second }
    }
}
