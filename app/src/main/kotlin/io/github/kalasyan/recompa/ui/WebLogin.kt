package io.github.kalasyan.recompa.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.kalasyan.recompa.R
import org.json.JSONTokener

/**
 * A store's own login page (GOG, Epic) at [url], in a web view inside Recompa: no JavaScript bridge
 * to the app, and its cookies and storage are wiped once it closes (Recompa only keeps the store's
 * token). It ends at the page [isEnd] knows: [onEnd] gets its address, or, when the store writes its
 * answer in the page itself, [onEndPage] gets the text of the page.
 *
 * "Continue with Google" (and Discord, Apple, Xbox) opens a pop-up window that hands its result
 * back to the login page with window.opener.postMessage, so the web view must open real second
 * windows: loaded in the same view the pop-up has no opener and ends on a blank page. Google also
 * refuses to sign in inside anything that calls itself an Android web view ("; wv" in the user agent).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLoginDialog(
    url: String,
    isEnd: (String) -> Boolean,
    onEnd: (String) -> Unit = {},
    onEndPage: ((String) -> Unit)? = null,
    /** A new number loads the current page again. */
    reload: Int = 0,
    onDismiss: () -> Unit,
) {
    var popup by remember { mutableStateOf<WebView?>(null) }
    var page by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(reload) { if (reload > 0) page?.reload() }
    fun wipe() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
    val end by rememberUpdatedState(onEnd)
    val endPage by rememberUpdatedState(onEndPage)
    fun closePopup() {
        val window = popup ?: return
        popup = null
        window.stopLoading()
        // Once Compose has taken it off the screen.
        Handler(Looper.getMainLooper()).post { window.destroy() }
    }
    fun finish() { closePopup(); wipe(); onDismiss() }
    val client = remember {
        object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val next = request.url.toString()
                if (endPage != null || !isEnd(next)) return false
                closePopup()
                wipe()
                end(next)
                return true
            }

            override fun onPageFinished(view: WebView, finished: String) {
                if (endPage == null || !isEnd(finished)) return
                view.evaluateJavascript("document.body ? document.body.innerText : ''") { result ->
                    // The value comes as JSON: a quoted string.
                    val text = runCatching { JSONTokener(result).nextValue() as? String }.getOrNull() ?: return@evaluateJavascript
                    endPage?.invoke(text)
                }
            }
        }
    }
    fun WebView.setUp() {
        // Not WRAP_CONTENT (AndroidView's default): the page's height: 100% would be 0 and
        // the login box (GOG) comes out empty.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true   // the login pages need it; no interface to the app is added
        settings.domStorageEnabled = true
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.userAgentString = settings.userAgentString.replace("; wv", "")
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
        webViewClient = client
    }
    val chrome = remember {
        object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                closePopup()
                val chrome = this
                val window = WebView(view.context).apply {
                    setUp()
                    webChromeClient = chrome
                }
                popup = window
                (resultMsg.obj as WebView.WebViewTransport).webView = window
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                if (window == popup) closePopup()
            }
        }
    }
    DisposableEffect(Unit) { onDispose { closePopup(); wipe() } }
    // The page's fields live inside the web view, where Compose can't see their focus: step aside while the page is up.
    HoldSecondScreen()
    Dialog(onDismissRequest = { if (popup != null) closePopup() else finish() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp)) {
            Column {
                Text(stringResource(R.string.gog_typing_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                setUp()
                                webChromeClient = chrome
                                loadUrl(url)
                                page = this
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // The pop-up (Google, Discord...) covers the login page until it closes itself.
                    popup?.let { window ->
                        key(window) { AndroidView(factory = { window }, modifier = Modifier.fillMaxSize()) }
                    }
                }
                if (popup != null) {
                    TextButton(onClick = { closePopup() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.back)) }
                } else {
                    TextButton(onClick = { finish() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
            }
        }
    }
}
