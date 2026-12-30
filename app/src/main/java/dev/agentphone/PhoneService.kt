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
    class Element(val node: AccessibilityNodeInfo, val label: String, val pkg: String, val window: Int = -1)

    lateinit var overlay: Overlay
        private set
    lateinit var agent: Agent
        private set
    lateinit var desk: DeskServer
        private set
    lateinit var wake: Wake
        private set

    @Volatile private var lastEventAt = 0L
    @Volatile private var systemEventAt = 0L
    private var elements = mapOf<Int, Element>()
    private var nextId = 1

    override fun onServiceConnected() {
        overlay = Overlay(this)
        val store = Store(this)
        agent = Agent(this, store)
        desk = DeskServer(this, store)
        wake = Wake(this, store)
        instance = this
        if (store.deskOn) desk.start()
        wake.begin()
        Routines.schedule(this) // Android drops alarms when an app is force-stopped.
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

    /** The agent started or finished, which decides whether to listen for the wake phrase. */
    fun wakeChanged() = mainExecutor.execute { if (instance != null) wake.update() }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        when (event.packageName) {
            packageName -> {}
            // The status bar never keeps still, which says nothing about the app below it.
            SYSTEM_UI -> systemEventAt = SystemClock.uptimeMillis()
            else -> lastEventAt = SystemClock.uptimeMillis()
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        wake.end()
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

    /**
     * Waits until the screen has stopped changing, but never longer than [maxMs]. Something that has already
     * reacted only needs a short pause; something that hasn't gets [quietMs] to begin.
     */
    fun settle(maxMs: Long = 4000, quietMs: Long = 400) {
        val start = SystemClock.uptimeMillis()
        var shape = ""
        var shapedAt = start + 700
        while (true) {
            Thread.sleep(50)
            val now = SystemClock.uptimeMillis()
            if (now - start > maxMs) return
            // A running timer or a progress bar never goes quiet. Once only its numbers change, there is nothing to wait for.
            if (now - shapedAt > 300) {
                val next = glance().filterNot(Char::isDigit)
                if (next.isNotEmpty() && next == shape) return
                shape = next
                shapedAt = SystemClock.uptimeMillis()
            }
            val last = if (now - lastEventAt > 200 && currentPackage() == SYSTEM_UI) maxOf(lastEventAt, systemEventAt) else lastEventAt
            val quiet = if (last >= start) minOf(quietMs, 280) else quietMs
            val still = now - maxOf(last, start) - quiet
            if (still > 0 && (readable() || still > 900)) return
        }
    }

    /** The window that turned out to be one Android doesn't let us read, such as its page of Wi-Fi networks. */
    private var hidden = -1

    /**
     * Whether the window in front can be read, or is known not to be, so that waiting is no use. Just after an app
     * opens Android may hand over an empty one, and go on doing so from its cache for as long as nobody clears that.
     */
    private fun readable(): Boolean {
        val front = appWindows().firstOrNull { it.isActive } ?: return false
        if (front.id == hidden || front.root != null) return true
        clearCache()
        return false
    }

    /** What is on screen, without giving its elements new numbers. */
    private fun glance(): String {
        val numbered = elements
        return try {
            screenText()
        } finally {
            elements = numbered
        }
    }

    /** How many things on screen say [text] already, apart from the box it is typed in. */
    fun shown(text: String): Int {
        val numbered = elements
        return try {
            describeScreen()
            elements.values.count { !it.node.isEditable && text.trim() in it.label }
        } finally {
            elements = numbered
        }
    }

    /** Whether a message that was just sent is now in the chat and no longer in the box, with nothing there about it going wrong. */
    fun landed(text: String, before: Int): Boolean {
        val numbered = elements
        return try {
            describeScreen()
            val fields = typedText()
            Sent.landed(text, fields, elements.values.filterNot { it.node.isEditable }.map { it.label }, before)
        } finally {
            elements = numbered
        }
    }

    /** Waits for [text] to show up in a field of [pkg], for an app that opens with it already typed. False if it never does. */
    fun settleTyped(text: String, pkg: String?): Boolean {
        settle()
        val start = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < 4000) {
            describeScreen()
            if (typedText().trim() == text.trim() && (pkg == null || currentPackage() == pkg)) return true
            Thread.sleep(150)
        }
        return false
    }

    /** After something was sent: apps show it as on its way for a moment, which says nothing yet. */
    fun settleSent() {
        settle()
        val start = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - start < 3000 && Regex("\\bsending\\b", RegexOption.IGNORE_CASE).containsMatchIn(glance())) Thread.sleep(150)
    }

    // Whether a web page is on screen, and whether anything is on it yet.
    private var pageSeen = false
    private var pageText = false
    private var pageEmpty = false

    /** Waits for something to appear on a web page that is still loading. */
    fun settlePage(expected: Boolean = false) {
        val start = SystemClock.uptimeMillis()
        describeScreen()
        while ((pageEmpty || !pageSeen && expected) && SystemClock.uptimeMillis() - start < 6000) {
            Thread.sleep(150)
            describeScreen()
        }
        if (SystemClock.uptimeMillis() - start > 300) settle(2000, 250) // The rest comes in right behind.
    }

    /** The whole address of the page in front, which a browser only shows while its address bar is in use. */
    fun pageLink(): String {
        describeScreen()
        val bar = elements.values.firstOrNull { Safety.addressBar(it.node.viewIdResourceName) && '.' in it.label && ' ' !in it.label } // Not the padlock beside it.
            ?: throw ToolError("There is no browser page in front, or this browser doesn't show its address. Use the browser's own share or menu > copy link.")
        val before = bar.label
        bar.node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        bar.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        var link: String? = null
        var editing = false
        val start = SystemClock.uptimeMillis()
        while (link == null && SystemClock.uptimeMillis() - start < 2500) {
            Thread.sleep(120)
            describeScreen()
            link = elements.values.filter { it.node.isEditable && it.node.isFocused }.map { it.node.text?.toString()?.trim().orEmpty() }
                .firstOrNull { Links.whole(it, before) }
            // Chrome empties the bar, and has a button that puts the address in it.
            if (link == null && !editing) elements.values.firstOrNull { it.label.startsWith("Edit URL", ignoreCase = true) }?.let { editing = it.node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
        // Back to the page: the first may only put the keyboard away.
        for (press in 1..2) {
            performGlobalAction(GLOBAL_ACTION_BACK)
            settle(1200, 200)
            describeScreen()
            if (pageSeen) break
        }
        // Chrome only leaves out the start, so with a path after it nothing else is missing.
        return link ?: "https://$before".takeIf { bar.node.viewIdResourceName.orEmpty().endsWith("/url_bar") && '/' in before && Links.whole(it, before) }
            ?: throw ToolError("The browser didn't show the whole address. Use its own share or menu > copy link.")
    }

    /** Waits for our own window to give way to the app behind it. */
    fun stepBack() {
        val start = SystemClock.uptimeMillis()
        while (currentPackage() == packageName) {
            if (SystemClock.uptimeMillis() - start > 500) return
            Thread.sleep(40)
        }
        settle(600, 120)
    }

    /** The app in front shows nothing that can be read, so only a picture says what is there. */
    val blind get() = (elements.isEmpty() || frontHidden) && !locked && currentPackage() != packageName

    /** Android hides some windows from apps like this one, such as a box asking whether to delete a contact. */
    private var frontHidden = false

    /**
     * The screen as text, one element per line. Numbers are never reused within a session, so a
     * number from an older screen can only fail, not hit the wrong thing.
     */
    fun describeScreen(): String {
        if (locked) return "The phone is locked. Only the user can unlock it."
        var waits = 0
        while (!readable()) {
            if (++waits > 8) {
                hidden = appWindows().firstOrNull { it.isActive }?.id ?: -1
                break
            }
            Thread.sleep(80)
        }
        val found = LinkedHashMap<Int, Element>()
        val out = StringBuilder()
        pageSeen = false
        pageText = false
        frontHidden = false
        for (window in appWindows()) {
            val root = window.root
            if (root == null) {
                if (window.isActive) frontHidden = true
                continue
            }
            val pkg = root.packageName?.toString() ?: "unknown"
            if (window.type == AccessibilityWindowInfo.TYPE_SYSTEM && !window.isActive) continue
            out.append("== ${appLabel(pkg)} ($pkg)${if (window.isActive) ", in front" else ""}\n")
            if (pkg == packageName) {
                out.append("(this is the agent's own app; open another app)\n")
                continue
            }
            val before = found.size
            walk(root, 0, pkg, found, out, window.id)
            if (window.isActive && found.size == before) frontHidden = true
        }
        elements = found
        pageEmpty = pageSeen && !pageText
        if (found.isEmpty()) out.append("(no readable elements; use look to see the screen)\n")
        return out.toString()
    }

    private fun walk(node: AccessibilityNodeInfo, depth: Int, pkg: String, found: MutableMap<Int, Element>, out: StringBuilder, window: Int) {
        if (depth > 60 || found.size >= MAX_ELEMENTS) return
        // Some apps (Google Messages for one) report a typing box that is plainly on screen as
        // invisible. Look inside "invisible" parts, but only believe text fields found there.
        if (!node.isVisibleToUser && !(node.isEditable && onScreen(node))) {
            for (i in 0 until node.childCount) node.getChild(i)?.let { if (hasField(it)) walk(it, depth + 1, pkg, found, out, window) }
            return
        }
        val actionable = node.isClickable || node.isLongClickable || node.isEditable || node.isScrollable || node.isCheckable
        val isPage = node.className == "android.webkit.WebView"
        if (isPage) pageSeen = true
        val own = ownText(node).ifEmpty { if (node.isCheckable) rowText(node) else "" }
        // A clickable row often has its text in children; give the row that text and skip them.
        val merged = if (own.isEmpty() && actionable && !node.isScrollable) childText(node) else ""
        val label = own.ifEmpty { merged }
        if (label.isNotEmpty() || node.isEditable || node.isScrollable || (actionable && node.viewIdResourceName != null)) {
            val id = nextId++
            found[id] = Element(node, label, pkg, window)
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
        val before = found.size
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (merged.isNotEmpty() && !hasActionable(child)) continue
            walk(child, depth + 1, pkg, found, out, window)
        }
        // Its own title comes first, while there is nothing on it yet.
        if (isPage && found.size > before) pageText = true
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

    /** A switch often has no name of its own, only that of the row it sits in. */
    private fun rowText(node: AccessibilityNodeInfo): String {
        var row = node.parent
        for (level in 1..3) {
            val here = row ?: return ""
            if (here.isScrollable) return ""
            ownText(here).ifEmpty { childText(here) }.substringBefore(" | ").let { if (it.isNotEmpty()) return it }
            row = here.parent
        }
        return ""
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
        .filter { it.isEditable && !it.isPassword && !Safety.addressBar(it.viewIdResourceName) && it.refresh() && !it.isShowingHintText }
        .mapNotNull { it.text?.toString()?.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")

    /** Whether pressing this could send what has been typed, judged by where it is rather than what it is called. */
    fun mightSend(target: Element): Boolean {
        if (target.node.isEditable) return false
        val fields = elements.values.map { it.node }.filter { it.isEditable && !Safety.addressBar(it.viewIdResourceName) && it.refresh() && !it.isShowingHintText && !it.text.isNullOrBlank() }
        return Safety.sitsWhereSendDoes(target.label, visibleBox(target.node), fields.map(::visibleBox))
    }

    /** Apps redraw while the user is deciding. Finds the same button again, or null if unsure. */
    fun findAgain(old: Element): Element? {
        if (old.node.refresh()) return old
        describeScreen()
        return elements.values.singleOrNull {
            it.pkg == old.pkg && it.label == old.label && it.node.viewIdResourceName == old.node.viewIdResourceName
        }
    }

    /** Puts the switch that [page] of Settings is about the way it is wanted. Null if there is no telling which switch that is. */
    fun turn(page: String, on: Boolean): String? {
        val end = SystemClock.uptimeMillis() + 2500
        fun find(): Element? {
            describeScreen()
            val switches = elements.values.filter { it.node.isCheckable }
            return Direct.switchFor(page, switches.map { it.label })?.let { switches[it] }
        }
        var found = find()
        while (found == null && SystemClock.uptimeMillis() < end) { Thread.sleep(150); found = find() }
        if (Direct.isOn(this, page) == null && found?.node?.isChecked == on) return "It is ${if (on) "on" else "off"} already, so nothing was changed."
        for (attempt in 1..2) {
            tap(found ?: return null, long = false)
            if (becomes(on) { Direct.isOn(this, page) ?: find()?.node?.isChecked }) return "Done, and checked: ${page.replace('_', ' ')} is ${if (on) "on" else "off"}."
            found = find()
            // It may only have been slow, and another tap would undo it.
            if ((Direct.isOn(this, page) ?: found?.node?.isChecked) == on) return "Done, and checked: ${page.replace('_', ' ')} is ${if (on) "on" else "off"}."
        }
        return null
    }

    /** Whether a switch that was tapped ends up [on] and stays so. Some spring back when the phone won't have it. */
    fun becomes(on: Boolean, now: () -> Boolean?): Boolean {
        val end = SystemClock.uptimeMillis() + 3000
        while (SystemClock.uptimeMillis() < end) {
            Thread.sleep(200)
            if (now() != on) continue
            Thread.sleep(500)
            if (now() == on) return true
        }
        return false
    }

    /** Lately do not disturb is one of several modes, behind a tile named after them or after the one that is on. */
    private fun turnMode(on: Boolean): String? {
        fun press(name: Regex): Boolean {
            describeScreen()
            val found = elements.values.firstOrNull { it.node.isClickable && !it.node.isCheckable && name.containsMatchIn(it.label.substringBefore(" | ")) } ?: return false
            tap(found, long = false)
            settle(2500)
            return true
        }
        val disturb = Regex("\\bdisturb\\b", RegexOption.IGNORE_CASE)
        // Never just anything with “mode” in it, which could be airplane mode.
        if (!press(disturb) && !press(Regex("^modes?( and routines)?$", RegexOption.IGNORE_CASE))) return null
        // Some phones turn it straight from the tile.
        if (Direct.isOn(this, "do_not_disturb") != on && !press(disturb)) return null
        return if (becomes(on) { Direct.isOn(this, "do_not_disturb") }) "Done, and checked: do not disturb is ${if (on) "on" else "off"}." else null
    }

    /** The same by the switch in quick settings, for a page we can't read. */
    fun turnTile(page: String, on: Boolean): String? {
        performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
        settle(2500)
        try {
            return if (page == "do_not_disturb") turnMode(on) ?: turn(page, on) else turn(page, on)
        } finally {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
            settle(1500, 200)
        }
    }

    /** Waits for a named thing to appear, for when a route runs ahead of the screen. */
    fun waitFor(target: String, id: String, field: Boolean, lookFurther: Boolean = false, last: Boolean = false, maxMs: Long = 8000): Element {
        val began = SystemClock.uptimeMillis()
        var end = began + maxMs
        var scrolls = 0
        while (true) {
            describeScreen()
            val now = elements.values.toList()
            val candidates = now.map {
                Targets.Candidate(it.label, it.node.viewIdResourceName?.substringAfterLast('/').orEmpty(), it.node.isEditable, it.node.isClickable, it.node.isCheckable)
            }
            Targets.pick(candidates, target, id, field, last)?.let { return now[it] }
            val idle = SystemClock.uptimeMillis().let { it - began > 900 && it - lastEventAt > 500 || it - began > 1800 }
            if (lookFurther && scrolls < 8 && idle) {
                // It has had time to load, so it is probably further down.
                try {
                    scroll(null, "down")
                    scrolls++
                    end = maxOf(end, SystemClock.uptimeMillis() + 1500)
                    continue
                } catch (e: ToolError) {
                    scrolls = 8 // Reached the bottom.
                }
            }
            // Waiting only helps while something is still changing.
            val still = SystemClock.uptimeMillis().let { it - began > 2500 && it - lastEventAt > 1500 }
            if (still || SystemClock.uptimeMillis() > end) {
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
        // What is behind a box isn't what a tap on the box would press, even when the box itself can't be read.
        val top = appWindows().firstOrNull { it.getBoundsInScreen(bounds); bounds.contains(px, py) }?.id ?: return null
        return elements.values.filter { it.window == top }.filter { it.node.getBoundsInScreen(bounds); bounds.contains(px, py) }
            .minByOrNull { it.node.getBoundsInScreen(bounds); bounds.width().toLong() * bounds.height() }
    }

    fun tap(element: Element, long: Boolean) {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var node: AccessibilityNodeInfo? = element.node
        while (node != null && !(if (long) node.isLongClickable else node.isClickable)) node = node.parent
        visibleBox(node ?: element.node).let { if (it.size > 0) overlay.touched((it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }
        if (node?.performAction(action) == true) return
        val seen = visibleBox(element.node)
        if (seen.size == 0L) throw ToolError("That element is not on screen. Scroll to it first.")
        val x = (seen.left + seen.right) / 2f
        val y = (seen.top + seen.bottom) / 2f
        gesture(x, y, x, y, if (long) 700 else 60)
    }

    fun tapAt(x: Int, y: Int) = (x * shotScale to y * shotScale).let { (px, py) ->
        gesture(px, py, px, py, 60)
        overlay.touched(px, py)
    }

    // Our own card must not catch a touch meant for the app underneath.
    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) =
        overlay.whileHidden { touch(x1, y1, x2, y2, ms) }

    private fun touch(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        // Android throws on touches outside the screen, so tell the model instead.
        val screen = screenBox()
        if (minOf(x1, x2) < screen.left || maxOf(x1, x2) >= screen.right || minOf(y1, y2) < screen.top || maxOf(y1, y2) >= screen.bottom) {
            throw ToolError("That point is off the screen.")
        }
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
        // Others, such as the one in Google Messages, take text only once they have the keyboard.
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val start = SystemClock.uptimeMillis()
        while (inputMethod?.currentInputConnection == null && SystemClock.uptimeMillis() - start < 2000) Thread.sleep(50)
        settle(800, 150)
        if (node.refresh() && node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return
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
        val action = when (direction) {
            "down" -> AccessibilityAction.ACTION_SCROLL_DOWN
            "up" -> AccessibilityAction.ACTION_SCROLL_UP
            "left" -> AccessibilityAction.ACTION_SCROLL_LEFT
            "right" -> AccessibilityAction.ACTION_SCROLL_RIGHT
            else -> throw ToolError("direction must be up, down, left or right")
        }
        val before = screenText()
        // Biggest visible first. A page often holds several: a pager that only goes sideways, a list inside it.
        val targets = if (element != null) listOf(element.node) else elements.values.map { it.node }
            .filter { it.isScrollable && it.refresh() }.sortedByDescending { visibleBox(it).size }
        val target = targets.firstOrNull { action in it.actionList }
        if (target?.performAction(action.id) == true) {
            settle(1500)
            if (screenText() != before) return
        }
        // The app didn't say it can scroll that way, or said so and didn't, so swipe like a finger would.
        val box = (element?.node ?: target)?.let(::visibleBox)?.takeIf { it.size > 0 } ?: screenBox()
        val swipe = Swipe.within(box, screenBox(), direction) ?: Swipe.within(screenBox(), screenBox(), direction)!!
        gesture(swipe.x1, swipe.y1, swipe.x2, swipe.y2, 350)
        settle(1500)
        if (screenText() == before) throw ToolError("Nothing moved. It may already be at the end, or a different part of the screen scrolls.")
    }

    private fun screenText(): String {
        describeScreen()
        return elements.values.joinToString("\n") { it.label }
    }

    private fun screenBox() = getSystemService(android.view.WindowManager::class.java).maximumWindowMetrics.bounds
        .let { Box(it.left, it.top, it.right, it.bottom) }

    private fun visibleBox(node: AccessibilityNodeInfo) =
        Rect().also { node.getBoundsInScreen(it) }.let { Box(it.left, it.top, it.right, it.bottom) }.inside(screenBox())

    fun press(button: String) {
        val action = when (button) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "screenshot" -> GLOBAL_ACTION_TAKE_SCREENSHOT
            "lock" -> GLOBAL_ACTION_LOCK_SCREEN
            else -> throw ToolError("button must be back, home, recents, notifications, screenshot or lock")
        }
        val done = if (button == "screenshot") overlay.whileHidden { performGlobalAction(action).also { Thread.sleep(900) } } else performGlobalAction(action)
        if (!done) throw ToolError("The phone refused that button.")
    }

    /** Every app that can be opened, by the name under its icon. */
    private fun apps(): List<Pair<String, String>> =
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinct()

    /** The one app that is called exactly this, give or take capitals, "the" and "app". */
    fun appCalled(name: String): String? {
        val wanted = setOf(name, name.removePrefix("the ").removePrefix("my ").removeSuffix(" app"))
        return apps().filter { Plain.words(it.first) in wanted }.singleOrNull()?.first
    }

    /** [fromStart] opens the app's first screen, where Android would otherwise resume wherever it was left. */
    fun openApp(name: String, fromStart: Boolean = false): String {
        val apps = apps()
        val match = AppMatcher.find(name, apps)
            ?: throw ToolError("No app matches \"$name\". Installed: " + apps.map { it.first }.sorted().joinToString(", "))
        val intent = packageManager.getLaunchIntentForPackage(match) ?: throw ToolError("That app can't be opened.")
        if (fromStart) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return match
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
        private const val SYSTEM_UI = "com.android.systemui"

        /** Set while the user has the accessibility service switched on. */
        @Volatile var instance: PhoneService? = null
            private set
    }
}

object Sent {
    private val trouble = Regex("\\b(not sent|not delivered|failed|couldn['’]?t send|sending|tap to (retry|resend)|try again|waiting for|pending|queued)\\b", RegexOption.IGNORE_CASE)

    /** [before] is how many of [labels] had these words already, since people say the same thing twice. */
    fun landed(text: String, inFields: String, labels: List<String>, before: Int): Boolean {
        val words = text.trim()
        if (words.isEmpty() || words in inFields) return false
        return labels.count { words in it } > before && labels.none { label -> trouble.containsMatchIn(label.replace(words, "")) }
    }
}

object Links {
    /** Whether [text] is a full web address, and of the same page that was shortened to [shown]. */
    fun whole(text: String, shown: String): Boolean {
        if (!Regex("https?://\\S+").matches(text)) return false
        val site = shown.removePrefix("https://").removePrefix("http://").substringBefore('/').removePrefix("www.").removePrefix("m.")
        return site.isNotEmpty() && text.substringAfter("://").substringBefore('/').endsWith(site)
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

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = maxOf(0, right - left)
    val height get() = maxOf(0, bottom - top)
    val size get() = width.toLong() * height

    fun inside(other: Box) = Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
}

data class Swipe(val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
    companion object {
        /**
         * A swipe inside the part of [area] that is on screen. Apps report areas that run past the
         * screen, and touches near its edges belong to the phone (back, home, notifications).
         */
        fun within(area: Box, screen: Box, direction: String): Swipe? {
            val marginX = screen.width / 12
            val marginY = screen.height / 12
            val safe = area.inside(Box(screen.left + marginX, screen.top + marginY, screen.right - marginX, screen.bottom - marginY))
            if (safe.width < 40 || safe.height < 40) return null
            val x = (safe.left + safe.right) / 2f
            val y = (safe.top + safe.bottom) / 2f
            val dx = safe.width * 0.35f
            val dy = safe.height * 0.35f
            return when (direction) {
                "down" -> Swipe(x, y + dy, x, y - dy)
                "up" -> Swipe(x, y - dy, x, y + dy)
                "right" -> Swipe(x + dx, y, x - dx, y)
                else -> Swipe(x - dx, y, x + dx, y)
            }
        }
    }
}
