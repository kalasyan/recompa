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
import io.github.kalasyan.recompa.core.epic.EpicContent
import io.github.kalasyan.recompa.core.epic.EpicSignIn
import io.github.kalasyan.recompa.core.sources.FileSource
import io.github.kalasyan.recompa.epic.EpicAccount
import io.github.kalasyan.recompa.epic.EpicException
import io.github.kalasyan.recompa.epic.EpicLibraryWorker
import kotlinx.coroutines.launch

/** Accounts and sources > Epic Games: Epic's own login page in a web view, the account, refresh, sign out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EpicSection() {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val login by app.epic.login.collectAsStateWithLifecycle()
    val games by app.epic.library.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var showingLogin by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.epic_err_failed)
    val unreachable = stringResource(R.string.epic_err_unreachable)
    val actionNeeded = stringResource(R.string.epic_err_action)
    val refreshed = stringResource(R.string.steam_library_updated)
    val signedOut = stringResource(R.string.epic_signed_out)
    fun message(e: Throwable) = if (e is EpicException && e.reason == EpicException.Reason.UNREACHABLE) unreachable else failed

    Text("Epic Games", style = MaterialTheme.typography.titleMedium)
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    val current = login
    if (current == null || current.expired) {
        if (current?.expired == true) Text(stringResource(R.string.epic_expired), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.epic_help), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(enabled = !busy, onClick = { note = null; showingLogin = true }, modifier = Modifier.focusRing()) {
            Text(stringResource(R.string.epic_sign_in))
        }
    } else {
        Text(stringResource(R.string.epic_connected, current.name, games.count { !it.dlc }))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    note = runCatching { app.epic.refreshLibrary() }.fold({ refreshed }, ::message)
                    busy = false
                }
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_refresh)) }
            TextButton(enabled = !busy, onClick = {
                app.epic.signOut()
                app.epicDownloads.signOut()
                app.sourceMatches.updateEpic(emptyList(), emptyList())
                EpicLibraryWorker.cancel(context)
                note = signedOut
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_out)) }
        }
    }
    if (showingLogin) {
        WebLoginDialog(
            url = EpicAccount.LOGIN_URL,
            isEnd = app.epic::isLoginEnd,
            onEndPage = { text ->
                val answer = EpicContent.signIn(text)
                // The page can finish loading more than once: the code is good for one use.
                if (answer != null && showingLogin) {
                    showingLogin = false
                    when (answer) {
                        EpicSignIn.ActionNeeded -> note = actionNeeded
                        is EpicSignIn.Code -> {
                            busy = true
                            scope.launch {
                                note = runCatching { app.epic.finishLogin(answer.code) }.fold({ null }, ::message)
                                if (app.epic.login.value != null) EpicLibraryWorker.schedule(context)
                                busy = false
                            }
                        }
                    }
                }
            },
            onDismiss = { showingLogin = false },
        )
    }
}

/** Whether [port]'s game is surely in the player's Epic library (the catalog names it, not just a title that looks the same). */
@Composable
fun inEpic(port: Port): Boolean {
    val context = LocalContext.current
    val sources by remember(context) { (context.applicationContext as RecompaApplication).sourceMatches.sources }.collectAsStateWithLifecycle()
    return port.id in sources[FileSource.EPIC.id].orEmpty()
}
