package app.couchbox.tv

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Choreographer
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.annotation.TargetApi
import app.couchbox.core.Air
import app.couchbox.core.AirServer
import app.couchbox.core.AirSink

/**
 * The TV end of the Wi-Fi Magic Remote. Once switched on in the TV's accessibility settings it
 * runs all the time, even when the CouchBox app is closed: it draws a pointer over everything,
 * taps where the pointer is, scrolls by swiping, and does Back, Home, volume, play/pause and
 * the arrow keys. Only phones that know the room code are listened to.
 */
class CursorService : AccessibilityService(), AirSink {

    companion object {
        /** True while the service is switched on and running (same process as the TV app). */
        @Volatile var running = false
            private set

        /** Phones currently connected over Wi-Fi, for the lobby. */
        @Volatile var phones = 0
            private set

        fun isEnabled(context: Context): Boolean {
            if (running) return true
            val list = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val full = ComponentName(context, CursorService::class.java)
            return list.split(':').any {
                val c = ComponentName.unflattenFromString(it.trim())
                c != null && c.packageName == full.packageName && c.className == full.className
            }
        }

        private var cachedAt = 0L
        private var cached = false

        /** [isEnabled] for drawing code: asks the system at most every 2 seconds. */
        fun isEnabledCached(context: Context): Boolean {
            if (running) return true
            val now = SystemClock.elapsedRealtime()
            if (now - cachedAt > 2_000) {
                cached = isEnabled(context)
                cachedAt = now
            }
            return cached
        }

        private const val HIDE_AFTER_MS = 5_000L
        private const val YOUTUBE_TV = "com.google.android.youtube.tv"
    }

    private val main = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var audio: AudioManager? = null
    private var cursor: CursorView? = null
    private var params: WindowManager.LayoutParams? = null
    private var server: AirServer? = null

    private var screenW = 1920
    private var screenH = 1080
    private var x = 960f
    private var y = 540f
    private var frameQueued = false
    private var scrollSteps = 0
    private var scrollQueued = false

    private val hide = Runnable { cursor?.visibility = View.GONE }
    private val countPhones = object : Runnable {
        override fun run() {
            phones = server?.phoneCount() ?: 0
            main.postDelayed(this, 1_000)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        running = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        audio = getSystemService(AUDIO_SERVICE) as AudioManager
        readScreenSize()
        x = screenW / 2f
        y = screenH / 2f
        addCursor()
        val name = Build.MODEL?.takeIf { it.isNotBlank() }?.take(16) ?: "CouchBox TV"
        server = AirServer(roomCode = { RoomCode.get(this) }, tvName = name, sink = this).also { it.start() }
        main.post(countPhones)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    // ------------------------------------------------------------ the TV's own remote on the home screen

    // With any accessibility service on, this TV's home screen answers OK on an app with its
    // options menu first (meant for screen-reader users). So on the home screen OK on an app
    // tile opens the app straight away, and holding OK still brings up the options.
    private var okNode: AccessibilityNodeInfo? = null
    private var okLongDone = false
    private var homePackage: String? = null

    override fun onKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) return false
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    okNode = null
                    okLongDone = false
                    val root = rootInActiveWindow ?: return false
                    if (root.packageName?.toString() != home()) return false
                    val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
                    if (appFor(focused) == null) return false
                    okNode = focused
                    return true
                }
                val node = okNode ?: return false
                // Held down: the options menu, as before.
                if (!okLongDone && event.eventTime - event.downTime > 500) {
                    okLongDone = true
                    node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                }
                return true
            }
            KeyEvent.ACTION_UP -> {
                val node = okNode ?: return false
                okNode = null
                if (!okLongDone) main.post { if (!launchAppTile(node)) node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                return true
            }
        }
        return false
    }

    private fun home(): String? {
        homePackage?.let { return it }
        val ri = try {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        } catch (e: Exception) {
            null
        }
        return ri?.activityInfo?.packageName?.also { homePackage = it }
    }

    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        readScreenSize()
    }

    override fun onDestroy() {
        KeyService.instance?.releaseAllGamepadKeys()
        running = false
        phones = 0
        server?.stop()
        server = null
        main.removeCallbacksAndMessages(null)
        cursor?.let {
            try {
                wm?.removeView(it)
            } catch (e: Exception) {
                // already gone
            }
        }
        cursor = null
        super.onDestroy()
    }

    // ------------------------------------------------------------ from phones (network thread)

    override fun move(dx: Int, dy: Int) {
        main.post {
            val scale = screenW / 1920f
            x = (x + dx * scale).coerceIn(0f, screenW - 1f)
            y = (y + dy * scale).coerceIn(0f, screenH - 1f)
            showCursor()
            queueFrame()
        }
    }

    override fun scroll(steps: Int) {
        main.post {
            showCursor()
            scrollSteps += steps
            if (!scrollQueued) {
                scrollQueued = true
                main.postDelayed({ doScroll() }, 70)
            }
        }
    }

    override fun key(key: Int) {
        main.post { onKey(key) }
    }

    private var prevPadButtons = 0
    private var prevPadDpad = 0
    private var prevPadStickL = 0
    private var prevPadStickR = 0

    override fun pad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        main.post { onPad(buttons, hat, lx, ly, rx, ry) }
    }

    private fun onPad(buttons: Int, hat: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        val ks = KeyService.instance
        // Map PS/PSP buttons -> standard keyboard keys (matches PPSSPP defaults and passes through
        // Android's InputConnection reliably — unlike virtual KEYCODE_BUTTON_* events).
        val pairs = arrayOf(
            Air.BTN_CROSS to KeyEvent.KEYCODE_Z,
            Air.BTN_CIRCLE to KeyEvent.KEYCODE_X,
            Air.BTN_SQUARE to KeyEvent.KEYCODE_A,
            Air.BTN_TRIANGLE to KeyEvent.KEYCODE_S,
            Air.BTN_L1 to KeyEvent.KEYCODE_Q,
            Air.BTN_R1 to KeyEvent.KEYCODE_W,
            Air.BTN_L2 to KeyEvent.KEYCODE_1,
            Air.BTN_R2 to KeyEvent.KEYCODE_2,
            Air.BTN_SELECT to KeyEvent.KEYCODE_SPACE,
            Air.BTN_START to KeyEvent.KEYCODE_ENTER,
            Air.BTN_L3 to KeyEvent.KEYCODE_E,
            Air.BTN_R3 to KeyEvent.KEYCODE_R,
        )
        val changed = buttons xor prevPadButtons
        for ((bit, code) in pairs) {
            if ((changed and bit) != 0) {
                ks?.gamepadKey(code, (buttons and bit) != 0)
            }
        }
        if ((changed and Air.BTN_HOME) != 0 && (buttons and Air.BTN_HOME) != 0) {
            performGlobalAction(GLOBAL_ACTION_HOME)
        }
        prevPadButtons = buttons

        // 8-way D-Pad -> Arrow keys (matches PPSSPP default D-Pad)
        val dpad = when (hat) {
            0 -> 1
            1 -> 1 or 2
            2 -> 2
            3 -> 2 or 4
            4 -> 4
            5 -> 4 or 8
            6 -> 8
            7 -> 8 or 1
            else -> 0
        }
        val dChanged = dpad xor prevPadDpad
        if ((dChanged and 1) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_DPAD_UP, (dpad and 1) != 0)
        if ((dChanged and 2) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_DPAD_RIGHT, (dpad and 2) != 0)
        if ((dChanged and 4) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_DPAD_DOWN, (dpad and 4) != 0)
        if ((dChanged and 8) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_DPAD_LEFT, (dpad and 8) != 0)
        prevPadDpad = dpad

        // Left Analog Stick -> I/K/J/L (distinct keys so PPSSPP maps Analog separately from D-Pad)
        var sL = 0
        if (ly < -46) sL = sL or 1
        if (lx > 46) sL = sL or 2
        if (ly > 46) sL = sL or 4
        if (lx < -46) sL = sL or 8
        val lChanged = sL xor prevPadStickL
        if ((lChanged and 1) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_I, (sL and 1) != 0)
        if ((lChanged and 2) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_L, (sL and 2) != 0)
        if ((lChanged and 4) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_K, (sL and 4) != 0)
        if ((lChanged and 8) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_J, (sL and 8) != 0)
        prevPadStickL = sL

        // Right Analog Stick (PS dual mode) -> Num 8/6/2/4 (distinct keys)
        var sR = 0
        if (ry < -46) sR = sR or 1
        if (rx > 46) sR = sR or 2
        if (ry > 46) sR = sR or 4
        if (rx < -46) sR = sR or 8
        val rChanged = sR xor prevPadStickR
        if ((rChanged and 1) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_NUMPAD_8, (sR and 1) != 0)
        if ((rChanged and 2) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_NUMPAD_6, (sR and 2) != 0)
        if ((rChanged and 4) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_NUMPAD_2, (sR and 4) != 0)
        if ((rChanged and 8) != 0) ks?.gamepadKey(KeyEvent.KEYCODE_NUMPAD_4, (sR and 8) != 0)
        prevPadStickR = sR
    }

    // ------------------------------------------------------------ pointer

    private fun readScreenSize() {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm?.defaultDisplay?.getRealMetrics(m)
        if (m.widthPixels > 0 && m.heightPixels > 0) {
            screenW = m.widthPixels
            screenH = m.heightPixels
        }
        val size = cursorSize()
        params?.let {
            it.width = size
            it.height = size
        }
        val c = cursor
        val p = params
        if (c != null && p != null) {
            c.size = size
            c.invalidate()
            try {
                wm?.updateViewLayout(c, p)
            } catch (e: Exception) {
                // not attached yet
            }
        }
    }

    private fun cursorSize(): Int = (screenW * 0.03f).toInt().coerceAtLeast(28)

    private fun addCursor() {
        val size = cursorSize()
        val p = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        p.gravity = Gravity.TOP or Gravity.START
        p.x = x.toInt()
        p.y = y.toInt()
        val v = CursorView(this, size)
        v.visibility = View.GONE
        try {
            wm?.addView(v, p)
            cursor = v
            params = p
        } catch (e: Exception) {
            // Without the overlay the remote still clicks, scrolls and presses keys; there is just no arrow.
            cursor = null
        }
    }

    private fun showCursor() {
        val c = cursor ?: return
        if (c.visibility != View.VISIBLE) {
            placeCursor()
            c.visibility = View.VISIBLE
        }
        main.removeCallbacks(hide)
        main.postDelayed(hide, HIDE_AFTER_MS)
    }

    /** Moves the arrow at most once per screen refresh, however many MOVE packets came in. */
    private fun queueFrame() {
        if (frameQueued) return
        frameQueued = true
        Choreographer.getInstance().postFrameCallback {
            frameQueued = false
            placeCursor()
        }
    }

    private fun placeCursor() {
        hoverSoon()
        val c = cursor ?: return
        val p = params ?: return
        p.x = x.toInt()
        p.y = y.toInt()
        try {
            wm?.updateViewLayout(c, p)
        } catch (e: Exception) {
            // window went away
        }
    }

    // ------------------------------------------------------------ actions

    private fun onKey(key: Int) {
        when (key) {
            Air.KEY_CLICK -> {
                // A click while the arrow is hidden just brings the arrow back, so nothing
                // unseen gets tapped (as on an LG remote).
                val c = cursor
                val wasVisible = c == null || c.visibility == View.VISIBLE
                showCursor()
                if (wasVisible) {
                    c?.pulse()
                    // Press whatever is under the arrow the way OK does; a touch tap only as a
                    // fallback, because TV home screens treat a touch as "highlight" first.
                    clickAtArrow()
                }
            }
            Air.KEY_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            Air.KEY_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            Air.KEY_UP -> if (!press(KeyEvent.KEYCODE_DPAD_UP)) arrow(View.FOCUS_UP, 16)
            Air.KEY_DOWN -> if (!press(KeyEvent.KEYCODE_DPAD_DOWN)) arrow(View.FOCUS_DOWN, 17)
            Air.KEY_LEFT -> if (!press(KeyEvent.KEYCODE_DPAD_LEFT)) arrow(View.FOCUS_LEFT, 18)
            Air.KEY_RIGHT -> if (!press(KeyEvent.KEYCODE_DPAD_RIGHT)) arrow(View.FOCUS_RIGHT, 19)
            Air.KEY_OK -> if (!press(KeyEvent.KEYCODE_DPAD_CENTER)) ok()
            Air.KEY_BACKSPACE -> press(KeyEvent.KEYCODE_DEL)
            Air.KEY_ENTER -> if (!press(KeyEvent.KEYCODE_ENTER)) ok()
            Air.KEY_VOL_UP -> volume(AudioManager.ADJUST_RAISE)
            Air.KEY_VOL_DOWN -> volume(AudioManager.ADJUST_LOWER)
            Air.KEY_MUTE -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            Air.KEY_PLAY_PAUSE -> media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            // The TV's own power menu (turn off / restart), as long-pressing power does.
            Air.KEY_POWER -> performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)
        }
    }

    /** A real key press through CouchBox keyboard, if it is the TV's current keyboard. */
    private fun press(code: Int): Boolean {
        // CouchBox's own screens take the key directly, so arrows work there without the keyboard.
        TvLink.front?.let { app ->
            app.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            app.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
            return true
        }
        return KeyService.instance?.key(code) ?: false
    }

    override fun text(text: String) {
        main.post { KeyService.instance?.text(text) }
    }

    /** Spoken words from the phone: into the open text box if there is one, otherwise a search. */
    override fun voice(text: String) {
        main.post {
            val keys = KeyService.instance
            if (keys != null && keys.editing) {
                keys.text(text)
                return@post
            }
            val inYouTube = rootInActiveWindow?.packageName?.toString() == YOUTUBE_TV
            val tries = buildList {
                if (inYouTube) add(Intent(Intent.ACTION_SEARCH).setPackage(YOUTUBE_TV).putExtra(android.app.SearchManager.QUERY, text))
                add(Intent("android.search.action.GLOBAL_SEARCH").putExtra(android.app.SearchManager.QUERY, text))
                add(Intent(Intent.ACTION_SEARCH).setPackage(YOUTUBE_TV).putExtra(android.app.SearchManager.QUERY, text))
            }
            for (i in tries) {
                try {
                    startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    return@post
                } catch (e: Exception) {
                    // next
                }
            }
        }
    }

    private fun tap(px: Float, py: Float) {
        if (Build.VERSION.SDK_INT < 24) return
        gesture(px, py, px, py, 50)
    }

    @TargetApi(24)
    private fun gesture(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val path = Path()
        path.moveTo(x1, y1)
        if (x2 != x1 || y2 != y1) path.lineTo(x2, y2)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms))
            .build()
        try {
            dispatchGesture(g, null, null)
        } catch (e: Exception) {
            // The system refused this gesture; the next one may still work.
        }
    }

    /** Wheel up (positive) drags the content down, like a finger on a phone. */
    private fun doScroll() {
        scrollQueued = false
        val steps = scrollSteps
        scrollSteps = 0
        if (steps == 0) return
        // With CouchBox keyboard on, scroll like an LG remote's wheel: arrow up/down presses,
        // which every TV app understands (YouTube ignores swipes).
        val keys = KeyService.instance
        if (keys != null) {
            val code = if (steps > 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            repeat(kotlin.math.abs(steps).coerceAtMost(10)) { if (!keys.key(code)) return }
            return
        }
        if (Build.VERSION.SDK_INT < 24) return
        val stepPx = screenH * 0.12f
        val distance = (steps * stepPx).coerceIn(-screenH * 0.6f, screenH * 0.6f)
        val startY = y.coerceIn(screenH * 0.1f, screenH * 0.9f)
        val endY = (startY + distance).coerceIn(4f, screenH - 4f)
        if (kotlin.math.abs(endY - startY) < 20f) return
        gesture(x, startY, x, endY, 280)
    }

    /**
     * Arrow keys. Android 13+ has system actions for them; older TVs (like this Android 11 one)
     * move the selection through the accessibility tree, which most TV apps support.
     */
    private fun arrow(direction: Int, globalAction: Int) {
        if (Build.VERSION.SDK_INT >= 33) {
            performGlobalAction(globalAction)
            return
        }
        val root = rootInActiveWindow ?: return
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused == null) {
            firstFocusable(root)?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            return
        }
        focused.focusSearch(direction)?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    private fun ok() {
        if (Build.VERSION.SDK_INT >= 33) {
            performGlobalAction(20)   // GLOBAL_ACTION_DPAD_CENTER
            return
        }
        val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            if (focused.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            val r = Rect()
            focused.getBoundsInScreen(r)
            if (!r.isEmpty) {
                tap(r.exactCenterX(), r.exactCenterY())
                return
            }
        }
        tap(x, y)
    }

    // ------------------------------------------------------------ LG-style hover and click

    private var lastHoverMs = 0L
    private var hoverQueued = false
    private val hoverRun = Runnable {
        hoverQueued = false
        lastHoverMs = SystemClock.uptimeMillis()
        hover()
    }

    /** Hover at most ~8 times a second, plus once when the arrow stops. */
    private fun hoverSoon() {
        if (hoverQueued) return
        hoverQueued = true
        val wait = (120 - (SystemClock.uptimeMillis() - lastHoverMs)).coerceIn(0, 120)
        main.postDelayed(hoverRun, wait)
    }

    /** Highlights (focuses) the item under the arrow, like an LG pointer does on the home screen. */
    private fun hover() {
        // YouTube tells Android nothing about its tiles, and a touch there opens the video, so
        // there is no safe way to highlight from outside: no hover in YouTube.
        if (rootInActiveWindow?.packageName?.toString() == YOUTUBE_TV) return
        val node = focusableAt(x.toInt(), y.toInt()) ?: return
        if (!node.isFocused) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    }

    /**
     * Click = what OK on the normal remote does to the item under the arrow: highlight it, then
     * press OK (a real key through CouchBox keyboard when it's on). Touch taps only where there
     * is nothing to highlight (games, YouTube's own screens).
     */
    private fun clickAtArrow() {
        val pkg = rootInActiveWindow?.packageName?.toString()
        // YouTube draws its own screen with nothing to highlight: there a touch only selects a
        // tile, so touch it and then press OK, which is what opens it.
        // YouTube: a touch opens the tile under it, which is exactly a click.
        if (pkg == YOUTUBE_TV) {
            tap(x, y)
            return
        }
        val node = focusableAt(x.toInt(), y.toInt())
        if (node == null) {
            if (!clickNodeAt(x.toInt(), y.toInt())) tap(x, y)
            return
        }
        // An app tile on the home screen: start that app directly (the home screen answers a
        // pointer click with its options menu).
        if (launchAppTile(node)) return
        if (!node.isFocused) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        main.postDelayed({
            if (!press(KeyEvent.KEYCODE_DPAD_CENTER)) {
                if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK) && !clickNodeAt(x.toInt(), y.toInt())) tap(x, y)
            }
        }, 40)
    }

    /** If [node] (or something inside it) is labelled with an installed app's name, opens that app. */
    private fun launchAppTile(node: AccessibilityNodeInfo): Boolean {
        val pkgName = appFor(node) ?: return false
        val pm = packageManager
        val launch = pm.getLeanbackLaunchIntentForPackage(pkgName) ?: pm.getLaunchIntentForPackage(pkgName) ?: return false
        return try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: Exception) {
            false
        }
    }

    /** The installed app whose name labels [node] (or something inside it), if any. */
    private fun appFor(node: AccessibilityNodeInfo): String? {
        val labels = HashSet<String>()
        collectLabels(node, labels, 0)
        if (labels.isEmpty()) return null
        val pm = packageManager
        val apps = try {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0) +
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        } catch (e: Exception) {
            return null
        }
        val match = apps.firstOrNull { ri ->
            val name = ri.loadLabel(pm)?.toString()?.trim()?.lowercase() ?: return@firstOrNull false
            name.isNotEmpty() && name in labels
        } ?: return null
        return match.activityInfo.packageName
    }

    private fun collectLabels(n: AccessibilityNodeInfo, out: MutableSet<String>, depth: Int) {
        n.text?.toString()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        n.contentDescription?.toString()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        if (depth >= 3) return
        for (i in 0 until n.childCount) n.getChild(i)?.let { collectLabels(it, out, depth + 1) }
    }

    /** The smallest visible focusable item containing (px, py), not counting full-screen surfaces. */
    private fun focusableAt(px: Int, py: Int): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        var best: AccessibilityNodeInfo? = null
        var bestArea = screenW.toLong() * screenH.toLong() * 8 / 10
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < 500) {
            val n = queue.removeFirst()
            seen++
            n.getBoundsInScreen(r)
            if (!r.contains(px, py) || !n.isVisibleToUser) continue
            if (n.isFocusable && n.isEnabled) {
                val area = r.width().toLong() * r.height().toLong()
                if (area in 1 until bestArea) {
                    best = n
                    bestArea = area
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    /** Clicks the smallest clickable item on screen that contains (px, py). False if none took it. */
    private fun clickNodeAt(px: Int, py: Int): Boolean {
        val root = rootInActiveWindow ?: return false
        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        val r = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < 600) {
            val n = queue.removeFirst()
            seen++
            n.getBoundsInScreen(r)
            if (!r.contains(px, py) || !n.isVisibleToUser) continue
            if (n.isClickable && n.isEnabled) {
                val area = r.width().toLong() * r.height().toLong()
                if (area in 1 until bestArea) {
                    best = n
                    bestArea = area
                }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        val target = best ?: return false
        // A full-screen "clickable" is usually the app's whole surface (games, YouTube): touch instead.
        if (bestArea >= screenW.toLong() * screenH.toLong() * 8 / 10) return false
        return target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun firstFocusable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen < 300) {
            val n = queue.removeFirst()
            seen++
            if (n.isFocusable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private fun volume(direction: Int) {
        try {
            audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        } catch (e: SecurityException) {
            // Do Not Disturb can block mute changes.
        }
    }

    private fun media(code: Int) {
        val a = audio ?: return
        val t = SystemClock.uptimeMillis()
        a.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        a.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    // ------------------------------------------------------------ the arrow on screen

    /** A white arrow with a dark outline; its tip is the view's top-left corner, where taps land. */
    private class CursorView(context: Context, var size: Int) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 20, 22, 28)
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
        }
        private val arrow = Path()
        private var pulseUntil = 0L

        fun pulse() {
            pulseUntil = SystemClock.uptimeMillis() + 220
            invalidate()
            postDelayed({ invalidate() }, 240)
        }

        override fun onDraw(canvas: Canvas) {
            val s = size.toFloat()
            val stroke = (s * 0.06f).coerceAtLeast(2f)
            edge.strokeWidth = stroke
            val o = stroke   // keep the outline inside the view
            arrow.reset()
            arrow.moveTo(o, o)
            arrow.lineTo(o, s * 0.78f)
            arrow.lineTo(s * 0.26f, s * 0.6f)
            arrow.lineTo(s * 0.42f, s * 0.92f)
            arrow.lineTo(s * 0.56f, s * 0.85f)
            arrow.lineTo(s * 0.41f, s * 0.54f)
            arrow.lineTo(s * 0.7f, s * 0.54f)
            arrow.close()
            // Flashes yellow for a moment on each click.
            fill.color = if (SystemClock.uptimeMillis() < pulseUntil) Color.rgb(255, 210, 63) else Color.WHITE
            canvas.drawPath(arrow, fill)
            canvas.drawPath(arrow, edge)
        }
    }
}
