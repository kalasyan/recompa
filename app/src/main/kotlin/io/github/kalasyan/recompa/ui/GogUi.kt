package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.gog.GogAccount
import io.github.kalasyan.recompa.gog.GogException
import io.github.kalasyan.recompa.gog.GogLibraryWorker
import kotlinx.coroutines.launch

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
        WebLoginDialog(
            url = GogAccount.LOGIN_URL,
            isEnd = app.gog::isLoginRedirect,
            onEnd = { url ->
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

/** Whether [port]'s game is in the player's GOG library. */
@Composable
fun inGog(port: Port): Boolean {
    val context = LocalContext.current
    val sources by remember(context) { (context.applicationContext as RecompaApplication).sourceMatches.sources }.collectAsStateWithLifecycle()
    return port.id in sources["gog"].orEmpty()
}
