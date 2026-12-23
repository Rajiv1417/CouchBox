package app.couchbox.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.net.URLEncoder

private const val HOST = "rajiv1417.github.io"

/**
 * This phone's side of a party game (its cards, dice, aim...). The page comes from Neon Arcade in
 * CouchBox mode and joins the TV's room by itself, with the code the TV sent over the home network.
 */
@Composable
fun PartyPad(code: String, name: String, onName: (String) -> Unit, onHome: (first: Boolean) -> Unit) {
    var ready by remember(code) { mutableStateOf(false) }
    var failed by remember(code) { mutableStateOf(false) }
    var page by remember(code) { mutableStateOf<WebView?>(null) }

    BackHandler {
        val w = page
        if (ready && w != null) w.evaluateJavascript("goBack()", null) else onHome(true)
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                partyPage(context, onName, onHome, onReady = { ready = true }, onFail = { failed = true }).also {
                    page = it
                    it.loadUrl("https://$HOST/Neon-Arcade/?cb=1&room=$code&name=" + URLEncoder.encode(name.take(12), "UTF-8"))
                }
            },
            onRelease = { it.destroy() },
        )
        if (failed) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(28.dp)) {
                Text("Internet nahi mil raha. Is game ke liye phone aur TV dono par internet chahiye.", color = Look.navy, fontSize = 17.sp, textAlign = TextAlign.Center)
                Button(onClick = {
                    failed = false
                    page?.reload()
                }) { Text("Dobara koshish karo") }
            }
        } else if (!ready) {
            Text("TV ke game se jud rahe hain...", color = Look.navy, fontSize = 18.sp)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun partyPage(
    context: Context,
    onName: (String) -> Unit,
    onHome: (Boolean) -> Unit,
    onReady: () -> Unit,
    onFail: () -> Unit,
): WebView = WebView(context).apply {
    val main = Handler(Looper.getMainLooper())
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    setBackgroundColor(AndroidColor.TRANSPARENT)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.textZoom = 100
    isVerticalScrollBarEnabled = false
    addJavascriptInterface(
        object {
            @JavascriptInterface
            fun home(first: Boolean) {
                main.post { onHome(first) }
            }

            @JavascriptInterface
            fun setName(name: String) {
                main.post { onName(name.take(12)) }
            }
        },
        "CouchBoxApp",
    )
    webViewClient = object : WebViewClient() {
        private var broken = false

        /** Only the game's own site opens here. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != HOST

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            broken = false
        }

        override fun onPageFinished(view: WebView, url: String?) {
            view.visibility = if (broken) android.view.View.INVISIBLE else android.view.View.VISIBLE
            if (!broken) onReady()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            broken = true
            view.visibility = android.view.View.INVISIBLE
            onFail()
        }
    }
}
