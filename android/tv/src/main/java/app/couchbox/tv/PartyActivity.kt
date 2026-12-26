package app.couchbox.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import app.couchbox.core.Game
import app.couchbox.core.PartyCode
import app.couchbox.core.Proto

/**
 * One of the games that run from Neon Arcade's pages (Ludo, Carrom, Teen Patti...), in CouchBox mode:
 * the page shows only that game, in CouchBox's look. This screen makes the room's code and passes it
 * to connected phones through [TvLink], so CouchBox phones join by themselves; guests scan the QR.
 */
class PartyActivity : Activity() {
    private var web: WebView? = null
    private lateinit var root: FrameLayout
    private lateinit var note: TextView
    private val main = Handler(Looper.getMainLooper())
    private var failed = false
    private var game = Game.LUDO
    private var lastTick = 0L

    /** Keeps the phones' connection alive while the home screen is covered, and hears "back to home". */
    private val tick = object : Runnable {
        override fun run() {
            val now = System.nanoTime()
            TvLink.server?.let { s ->
                s.update(((now - lastTick) / 1e9f).coerceIn(0.001f, 0.2f))
                s.drainPresses()
                if (s.drainLaunches().any { it.gameId == Game.HOME }) leave()
            }
            lastTick = now
            clock.postDelayed(this, 50)
        }
    }
    private val clock = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        game = Game.byId(intent.getIntExtra(EXTRA_GAME, 0))?.takeIf { it.web != null } ?: Game.LUDO
        root = FrameLayout(this).apply { setBackgroundResource(R.drawable.home_bg) }
        note = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 24f
            typeface = Typeface.createFromAsset(assets, "baloo.ttf")
            setTextColor(Color.parseColor("#1B1F63"))
        }
        root.addView(note, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        open()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open() {
        failed = false
        closeWeb()
        showNote("${game.title} khul raha hai...")
        val w = try {
            WebView(this)
        } catch (e: Exception) {
            fail("Is TV mein Android System WebView nahi hai.\nPlay Store se install ya enable karke dobara kholo.")
            return
        }
        web = w
        w.setBackgroundColor(if (game == Game.BOWLING || game == Game.CYBER_DRIFT) Color.parseColor("#070516") else Color.TRANSPARENT)
        w.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false   // game sounds play without a click
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            allowFileAccess = false
            allowContentAccess = false
        }
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.webViewClient = Client()
        root.addView(w, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        w.addJavascriptInterface(Bridge(), "CouchBoxApp")
        w.loadUrl("https://$HOST/Neon-Arcade/?tv=1&cb=1&game=${game.web}&code=$roomCode")
        w.requestFocus()
    }

    /** What the page may call. */
    private inner class Bridge {
        @JavascriptInterface
        fun home(@Suppress("UNUSED_PARAMETER") first: Boolean) = clock.post { leave() }.let { }
    }

    private inner class Client : WebViewClient() {
        /** Only the game's own site opens here. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = request.url.host != HOST

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            main.removeCallbacksAndMessages(null)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            if (failed || view !== web) return
            // An old WebView loads the page but cannot run it: say so instead of leaving a blank screen.
            main.postDelayed({
                if (view !== web) return@postDelayed
                view.evaluateJavascript("typeof tvBack") { r ->
                    if (failed || view !== web) return@evaluateJavascript
                    if (r == "\"function\"") {
                        note.visibility = View.GONE
                        view.requestFocus()
                    } else {
                        fail("Game is TV ke browser par nahi chala.\nPlay Store se \"Android System WebView\" update karke dobara kholo.")
                    }
                }
            }, 300)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame && view === web) fail("Internet se connect nahi ho paya.\nOK dabao, dobara koshish hogi.")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === web) fail("Game band ho gaya (TV ki memory kam padi).\nOK dabao, dobara khulega.")
            return true
        }
    }

    private fun showNote(s: String) {
        note.text = s
        note.visibility = View.VISIBLE
    }

    private fun fail(s: String) {
        failed = true
        closeWeb()
        showNote("$s\n\nBack: home")
    }

    private fun closeWeb() {
        val w = web ?: return
        web = null
        root.removeView(w)
        w.destroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (failed) {
                if (event.action == KeyEvent.ACTION_UP) open()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** The page handles Back first (close a dialog, end a game); on its home screen it lets us leave. */
    private fun back() {
        val w = web
        if (w == null || note.visibility == View.VISIBLE) {
            leave()
            return
        }
        w.evaluateJavascript("typeof tvBack==='function'?tvBack():false") { r -> if (r != "true") main.postDelayed({ leave() }, 150) }
    }

    @Suppress("DEPRECATION")
    private fun leave() {
        if (isFinishing) return
        finish()
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun onResume() {
        super.onResume()
        TvLink.front = this
        web?.onResume()
        TvLink.server?.setScreen(Proto.SCREEN_PARTY, PartyCode.pack(roomCode))
        lastTick = System.nanoTime()
        clock.removeCallbacks(tick)
        clock.post(tick)
    }

    override fun onPause() {
        super.onPause()
        if (TvLink.front === this) TvLink.front = null
        clock.removeCallbacks(tick)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        clock.removeCallbacksAndMessages(null)
        closeWeb()
        super.onDestroy()
    }

    companion object {
        private const val HOST = "rajiv1417.github.io"
        const val EXTRA_GAME = "game"

        /** One room for as long as the app runs, so phones find it again after switching games. */
        private val roomCode: String by lazy { PartyCode.new() }
    }
}
