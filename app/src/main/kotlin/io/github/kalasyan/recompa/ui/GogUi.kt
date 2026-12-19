package io.github.kalasyan.recompa.ui

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.format.DateUtils
import android.text.format.Formatter
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.gog.GogAccount
import io.github.kalasyan.recompa.gog.GogDownloads
import io.github.kalasyan.recompa.gog.GogException
import io.github.kalasyan.recompa.gog.GogLibraryWorker
import io.github.kalasyan.recompa.sources.GameDownloads
import kotlinx.coroutines.launch
import java.util.Locale

/** Accounts and sources > GOG: GOG's own login page in a web view, the account, refresh, sign out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GogSection() {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val login by app.gog.login.collectAsStateWithLifecycle()
    val games by app.gog.library.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showingLogin by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.gog_err_failed)
    val unreachable = stringResource(R.string.gog_err_unreachable)
    val refreshed = stringResource(R.string.steam_library_updated)
    val signedOut = stringResource(R.string.gog_signed_out)

    Text("GOG", style = MaterialTheme.typography.titleMedium)
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val current = login
    if (current == null || current.expired) {
        if (current?.expired == true) Text(stringResource(R.string.gog_expired), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.gog_help), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(onClick = { note = null; showingLogin = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.gog_sign_in)) }
    } else {
        Text(stringResource(R.string.gog_connected, current.name, games.size))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = {
                scope.launch { note = runCatching { app.gog.refreshLibrary() }.fold({ refreshed }, { if (it is GogException && it.reason == GogException.Reason.UNREACHABLE) unreachable else failed }) }
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_refresh)) }
            TextButton(onClick = {
                app.gog.signOut()
                app.sourceMatches.updateGog(emptyList(), emptySet())
                GogLibraryWorker.cancel(context)
                note = signedOut
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_out)) }
        }
    }
    if (showingLogin) {
        GogLoginDialog(
            onCode = { url ->
                showingLogin = false
                busy = true
                scope.launch {
                    note = runCatching { app.gog.finishLogin(url) }.fold({ GogLibraryWorker.schedule(context); null }, { failed })
                    busy = false
                }
            },
            onDismiss = { showingLogin = false },
        )
    }
}

/**
 * GOG's own login page, in a web view inside Recompa: no JavaScript bridge to the app, and its
 * cookies and storage are wiped once the code arrives (Recompa only keeps GOG's token).
 *
 * "Continue with Google" (and Discord, Apple, Xbox) opens a pop-up window that hands its result
 * back to the login page with window.opener.postMessage, so the web view must open real second
 * windows: loaded in the same view the pop-up has no opener and ends on a blank page. Google also
 * refuses to sign in inside anything that calls itself an Android web view ("; wv" in the user agent).
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GogLoginDialog(onCode: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    var popup by remember { mutableStateOf<WebView?>(null) }
    fun wipe() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
    val code by rememberUpdatedState(onCode)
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
                val url = request.url.toString()
                if (app.gog.isLoginRedirect(url)) {
                    closePopup()
                    wipe()
                    code(url)
                    return true
                }
                return false
            }
        }
    }
    fun WebView.setUp() {
        // Not WRAP_CONTENT (AndroidView's default): the page's height: 100% would be 0 and
        // GOG's login box comes out empty.
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true   // GOG's login page needs it; no interface to the app is added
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
    DisposableEffect(Unit) { onDispose { closePopup() } }
    // GOG's fields live inside the web view, where Compose can't see their focus: step aside while the page is up.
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
                                loadUrl(GogAccount.LOGIN_URL)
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

/** Whether [port]'s game is in the player's GOG library. */
@Composable
fun inGog(port: Port): Boolean {
    val context = LocalContext.current
    val sources by remember(context) { (context.applicationContext as RecompaApplication).sourceMatches.sources }.collectAsStateWithLifecycle()
    return port.id in sources["gog"].orEmpty()
}
