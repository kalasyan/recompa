package io.github.kalasyan.recompa.ui

import android.annotation.SuppressLint
import android.text.format.DateUtils
import android.text.format.Formatter
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun GogLoginDialog(onCode: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    fun wipe() {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
    Dialog(onDismissRequest = { wipe(); onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(12.dp)) {
            Column {
                Text(stringResource(R.string.gog_typing_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(8.dp))
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true   // GOG's login page needs it; no interface to the app is added
                            settings.domStorageEnabled = true
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val url = request.url.toString()
                                    if (app.gog.isLoginRedirect(url)) {
                                        wipe()
                                        onCode(url)
                                        return true
                                    }
                                    return false
                                }
                            }
                            loadUrl(GogAccount.LOGIN_URL)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
                TextButton(onClick = { wipe(); onDismiss() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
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

/** "Download from GOG · size" on a file's card, when the player owns the game on GOG. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GogTake(port: Port, asset: Asset) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    if (!inGog(port)) return
    val login by app.gog.login.collectAsStateWithLifecycle()
    val folder by app.prefs.gamesFolder.collectAsStateWithLifecycle()
    val downloads by app.gameDownloads.items.collectAsStateWithLifecycle()
    val key = "${port.id}/${asset.id}"
    val item = downloads[key]?.takeIf { it.plan.source == "gog" }
    val scope = rememberCoroutineScope()
    var planned by remember(key) { mutableStateOf<GogDownloads.Planned?>(null) }
    var error by remember(key) { mutableStateOf<GogException.Reason?>(null) }
    var planning by remember(key) { mutableStateOf(false) }
    var showingSettings by remember { mutableStateOf(false) }
    val language = remember { Locale.getDefault().toLanguageTag() }

    LaunchedEffect(key, login) {
        if (login == null || login?.expired == true || item != null) return@LaunchedEffect
        planning = true
        error = null
        planned = try {
            app.gogDownloads.plan(port, null, asset, language)
        } catch (e: GogException) {
            error = e.reason; null
        } catch (e: Exception) {
            error = GogException.Reason.FAILED; null
        }
        planning = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (login?.expired == true) {
            Text(stringResource(R.string.gog_expired), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { showingSettings = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
        }
        when (val st = item?.status) {
            is GameDownloads.Status.Running -> {
                val fraction = st.total?.takeIf { it > 0 }?.let { st.bytes.toFloat() / it }
                Text(stringResource(R.string.gog_downloading), style = MaterialTheme.typography.bodySmall)
                if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                val left = st.total?.let { t -> if (st.bytesPerSecond > 0) (t - st.bytes) / st.bytesPerSecond else null }
                Text(listOfNotNull(
                    Formatter.formatShortFileSize(context, st.bytes) + (st.total?.let { " / " + Formatter.formatShortFileSize(context, it) } ?: ""),
                    st.bytesPerSecond.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) + "/s" },
                    left?.let { DateUtils.formatElapsedTime(it) },
                ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.gameDownloads.pause(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_pause)) }
                    TextButton(onClick = { app.gameDownloads.cancel(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
                return@Column
            }
            GameDownloads.Status.Queued -> { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            is GameDownloads.Status.Paused -> {
                Text(stringResource(R.string.gog_paused), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.gameDownloads.resume(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_resume)) }
                    TextButton(onClick = { app.gameDownloads.cancel(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
                return@Column
            }
            GameDownloads.Status.Done -> {
                val target = item.target as? GameDownloads.Target.Tree
                Text(stringResource(R.string.gog_done), color = Color(0xFF2E7D32))
                if (target != null && asset.delivery.mode != DeliveryMode.SHARED_FOLDER) {
                    Text(stringResource(R.string.gn_pick_path, gamesFolderLabel(context, target.uri.toUri()) + " > " + target.base),
                        style = MaterialTheme.typography.bodySmall)
                }
                return@Column
            }
            is GameDownloads.Status.NoSpace -> Text(stringResource(R.string.romm_no_space, Formatter.formatShortFileSize(context, st.neededBytes)),
                color = MaterialTheme.colorScheme.error)
            is GameDownloads.Status.Failed -> Text(stringResource(R.string.gog_err_download), color = MaterialTheme.colorScheme.error)
            else -> Unit
        }
        error?.let { Text(stringResource(gogReason(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (planning) {
            Text(stringResource(R.string.gog_planning), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val p = planned ?: return@Column
        if (folder == null) {
            Text(stringResource(R.string.steam_need_folder), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { showingSettings = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
            return@Column
        }
        val size = Formatter.formatShortFileSize(context, p.plan.totalBytes ?: 0)
        OutlinedButton(onClick = {
            scope.launch {
                port.gogIdFor(null)?.let { app.gog.recordInstall(it, p.buildId) }
                app.gameDownloads.start(p.plan, GameDownloads.Target.Tree(folder!!, p.installDirectory))
            }
        }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.gog_download, size)) }
    }
    if (showingSettings) GameSourcesDialog(onDismiss = { showingSettings = false })
}

private fun gogReason(r: GogException.Reason): Int = when (r) {
    GogException.Reason.UNREACHABLE -> R.string.gog_err_unreachable
    GogException.Reason.SIGNED_OUT -> R.string.gog_expired
    GogException.Reason.NOT_OWNED -> R.string.gog_err_not_owned
    GogException.Reason.OLD_BUILD -> R.string.gog_err_old_build
    GogException.Reason.NO_BUILD -> R.string.gog_err_no_build
    GogException.Reason.FAILED -> R.string.gog_err_failed
}
