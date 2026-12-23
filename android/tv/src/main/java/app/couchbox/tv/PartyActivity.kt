package app.couchbox.tv

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Party Games: Neon Arcade's TV mode (Ludo, Carrom, Teen Patti, Nagar Seth...) full screen.
 * The page hosts the room and shows the QR code; phones join from their browser or the Neon Arcade
 * app, so nothing here talks to CouchBox's own phone connection. New games arrive with the website.
 */
class PartyActivity : Activity() {
    private var web: WebView? = null
    private lateinit var root: FrameLayout
    private lateinit var note: TextView
    private val main = Handler(Looper.getMainLooper())
    private var failed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#E6E5FA")) }
        note = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 22f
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
        showNote("Party Games khul raha hai...")
        val w = try {
            WebView(this)
        } catch (e: Exception) {
            fail("Is TV mein Android System WebView nahi hai.\nPlay Store se install ya enable karke dobara kholo.")
            return
        }
        web = w
        w.setBackgroundColor(Color.TRANSPARENT)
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
        w.loadUrl(URL)
        w.requestFocus()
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
        showNote("$s\n\nBack: CouchBox")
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
            finish()
            return
        }
        w.evaluateJavascript("typeof tvBack==='function'?tvBack():false") { r -> if (r != "true") main.postDelayed({ finish() }, 200) }
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        closeWeb()
        super.onDestroy()
    }

    companion object {
        private const val HOST = "rajiv1417.github.io"
        private const val URL = "https://$HOST/Neon-Arcade/?tv=1"
    }
}
