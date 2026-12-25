package io.github.kalasyan.recompa.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.epic.EpicContent
import io.github.kalasyan.recompa.core.epic.EpicIds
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
    /** Terms already accepted in this visit, by continuation. */
    val accepted = remember { mutableSetOf<String>() }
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
                app.sourceMatches.clearEpic()
                EpicLibraryWorker.cancel(context)
                note = signedOut
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_out)) }
        }
    }
    // Terms Epic wants accepted first: asked over its page, which stays signed in meanwhile.
    var terms by remember { mutableStateOf<EpicSignIn.ActionNeeded?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    if (showingLogin) {
        WebLoginDialog(
            url = EpicAccount.LOGIN_URL,
            isEnd = app.epic::isLoginEnd,
            reload = reload,
            onEndPage = { text ->
                val answer = EpicContent.signIn(text)
                // The page can finish loading more than once: the code is good for one use.
                if (answer != null && showingLogin) {
                    when (answer) {
                        is EpicSignIn.ActionNeeded -> when {
                            terms == answer -> Unit
                            answer.acceptPath != null && answer.continuation !in accepted -> terms = answer
                            // Something else, or Epic still asks after a yes: only its website can tell.
                            else -> { showingLogin = false; note = actionNeeded }
                        }
                        is EpicSignIn.Code -> {
                            showingLogin = false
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
    terms?.let { asked ->
        EpicTermsDialog(asked, onAccept = {
            scope.launch {
                runCatching { app.epic.acceptTerms(asked.acceptPath!!, asked.continuation) }.fold({
                    accepted += asked.continuation
                    terms = null
                    reload++
                }, { terms = null; showingLogin = false; note = if (message(it) == unreachable) unreachable else actionNeeded })
            }
        }, onCancel = { terms = null; showingLogin = false })
    }
}

/** Epic's terms, to read on its website and accept or not: nothing is accepted without the player saying so. */
@Composable
private fun EpicTermsDialog(asked: EpicSignIn.ActionNeeded, onAccept: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val privacy = asked.acceptPath == "acceptPrivacyPolicy"
    var sending by remember(asked) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!sending) onCancel() },
        title = { Text(stringResource(if (privacy) R.string.epic_privacy_title else R.string.epic_eula_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (privacy) R.string.epic_privacy_text else R.string.epic_eula_text))
                TextButton(onClick = {
                    context.startSafely(Intent(Intent.ACTION_VIEW, (if (privacy) EpicAccount.PRIVACY_URL else EpicAccount.EULA_URL).toUri()))
                }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.epic_terms_read)) }
                if (sending) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = !sending, onClick = { sending = true; onAccept() }, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.epic_terms_accept))
            }
        },
        dismissButton = {
            TextButton(enabled = !sending, onClick = onCancel, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/**
 * Which of the player's Epic games [port] takes: all of them, the likeliest first, with a search;
 * "None of these" when Recompa found one that isn't it. Remembered for the port.
 */
@Composable
fun EpicChooser(port: Port, asset: Asset, onChosen: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val games by app.epic.library.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    val shown = remember(games, query) { EpicContent.search(port, app.epic.owned(), query) }
    val current = remember(games) { app.epic.match(port, asset)?.game?.appName }
    val choices by app.epic.choices.collectAsStateWithLifecycle()
    val automatic = EpicIds.key(port, asset) !in choices
    fun choose(appName: String?) {
        app.epic.choose(EpicIds.key(port, asset), appName)
        val match = app.epic.match(port, asset)
        app.sourceMatches.updateEpic(port, EpicContent.matches(port, app.epic.owned(), app.epic.choices.value))
        if (match != null) onChosen()
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.epic_choose_title, port.game)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.epic_choose_text), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().freesSecondScreen(), singleLine = true,
                    label = { Text(stringResource(R.string.epic_choose_search)) })
                if (shown.isEmpty()) Text(stringResource(R.string.epic_choose_nothing), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(shown, key = { it.appName }) { game ->
                        TextButton(onClick = { choose(game.appName) }, modifier = Modifier.fillMaxWidth().focusRing()) {
                            Text((if (game.appName == current) "✓ " else "") + game.title, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (current != null) TextButton(onClick = { choose("") }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.epic_choose_none)) }
            if (!automatic) TextButton(onClick = { choose(null) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.epic_choose_auto)) }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) } },
    )
}

/** What to check about the Epic game found for [asset]: that it's the right edition, or that the port takes Epic's build. */
@Composable
fun epicNote(port: Port, asset: Asset): String? {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val games by app.epic.library.collectAsStateWithLifecycle()
    val choices by app.epic.choices.collectAsStateWithLifecycle()
    val match = remember(port, asset, games, choices) { app.epic.match(port, asset) } ?: return null
    return when {
        match.untested -> stringResource(R.string.epic_untested, match.game.title)
        !match.sure -> stringResource(R.string.epic_by_title, match.game.title)
        else -> null
    }
}

/** Whether [port]'s game is surely in the player's Epic library (the catalog names it, not just a title that looks the same). */
@Composable
fun inEpic(port: Port): Boolean {
    val context = LocalContext.current
    val sources by remember(context) { (context.applicationContext as RecompaApplication).sourceMatches.sources }.collectAsStateWithLifecycle()
    return port.id in sources[FileSource.EPIC.id].orEmpty()
}
