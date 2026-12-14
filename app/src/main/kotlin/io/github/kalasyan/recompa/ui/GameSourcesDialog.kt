package io.github.kalasyan.recompa.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.sources.FileSource
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.sources.LocalFolderSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One line for the settings list: what the sources are, and which are connected. */
@Composable
fun gameSourcesSummary(): String {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val local by app.localFolder.state.collectAsStateWithLifecycle()
    val connected = connectedSources()
    val names = buildList {
        if (FileSource.STEAM in connected) add("Steam")
        if (FileSource.GOG in connected) add("GOG")
        if (FileSource.ROMM in connected) add("RomM")
        (local as? LocalFolderSource.State.Connected)?.let { s ->
            add(stringResource(R.string.local_title) + ": " + pluralStringResource(R.plurals.sources_gn_found, s.games.size, s.games.size))
        }
    }
    return stringResource(R.string.sources_help) + " " + names.joinToString(" · ").ifEmpty { stringResource(R.string.sources_off) }
}

/**
 * Settings > Accounts and sources: where Recompa gets the player's own copies of games. Steam and
 * GOG, the player's RomM server, a local folder of PC games, and the games folder where
 * what Recompa brings is written. Every control is a button, so a gamepad reaches all.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GameSourcesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val source = app.localFolder
    val state by source.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var wrongFolder by remember { mutableStateOf(false) }
    val first = remember { FocusRequester() }

    LaunchedEffect(Unit) { source.rescan() }
    LaunchedEffect(Unit) {
        delay(250)
        runCatching { first.requestFocus() }
    }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        scope.launch { wrongFolder = !source.usePickedFolder(uri) }
    }
    val pickSync = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { scope.launch { source.useSyncFolder(it) } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sources_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sources_accounts_notice), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                SteamSection()
                HorizontalDivider()
                GogSection()
                HorizontalDivider()
                RommSection()
                HorizontalDivider()

                Text(stringResource(R.string.local_title), style = MaterialTheme.typography.titleMedium)
                val connected = state as? LocalFolderSource.State.Connected
                val message = when {
                    connected != null ->
                        pluralStringResource(R.plurals.sources_gn_found, connected.games.size, connected.games.size)
                    state == LocalFolderSource.State.Scanning -> stringResource(R.string.sources_gn_scanning)
                    state == LocalFolderSource.State.FolderLost -> stringResource(R.string.sources_gn_lost)
                    else -> stringResource(R.string.sources_gn_no_folder)
                }
                Text(message, style = MaterialTheme.typography.bodySmall)
                if (wrongFolder) Text(stringResource(R.string.sources_gn_wrong), color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (connected != null) {
                        TextButton(onClick = { source.rescan(force = true) }, modifier = Modifier.focusRequester(first).focusRing()) {
                            Text(stringResource(R.string.sources_gn_rescan))
                        }
                        TextButton(onClick = { source.forget(); wrongFolder = false }, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.sources_gn_remove))
                        }
                    } else {
                        TextButton(
                            onClick = { wrongFolder = false; pickFolder.launch(source.pickFolderIntent()) },
                            modifier = Modifier.focusRequester(first).focusRing(),
                        ) { Text(stringResource(R.string.sources_gn_pick)) }
                    }
                }
                if (connected != null) {
                    Text(stringResource(R.string.sources_gn_sync_help), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { pickSync.launch(null) }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.sources_gn_sync))
                    }
                }
                HorizontalDivider()
                GamesFolderSection()
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.gallery_close)) }
        },
    )
}

/**
 * The games folder: where game files brought from Steam, GOG or RomM are written, one subfolder per
 * game, in internal storage or on an SD card. Chosen with the system's folder picker (it opens at
 * `Juegos`); its free space is shown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GamesFolderSection() {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val folder by app.prefs.gamesFolder.collectAsStateWithLifecycle()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        app.prefs.gamesFolder.value?.takeIf { it != uri.toString() }?.let { old ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(old.toUri(),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        }
        app.prefs.setGamesFolder(uri.toString())
    }
    Text(stringResource(R.string.games_folder_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.games_folder_help), style = MaterialTheme.typography.bodySmall)
    val current = folder?.toUri()
    if (current == null) {
        Text(stringResource(R.string.games_folder_none), style = MaterialTheme.typography.bodySmall)
    } else {
        val free = remember(current) { io.github.kalasyan.recompa.sources.SafWriter.freeBytesOf(current) }
        val where = remember(current) { gamesFolderLabel(context, current) }
        Text(
            if (free != null) stringResource(R.string.games_folder_free, where, android.text.format.Formatter.formatShortFileSize(context, free))
            else where,
        )
    }
    TextButton(onClick = { pick.launch(gamesFolderPicker()) }, modifier = Modifier.focusRing()) {
        Text(stringResource(if (current == null) R.string.games_folder_pick else R.string.games_folder_change))
    }
}

/** The folder picker for the games folder, opened at `Juegos` in internal storage. */
fun gamesFolderPicker(): android.content.Intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
    putExtra(
        android.provider.DocumentsContract.EXTRA_INITIAL_URI,
        android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Juegos"),
    )
    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

/** "Internal storage > Juegos" (or the SD card's name) for a picked folder. */
fun gamesFolderLabel(context: android.content.Context, tree: android.net.Uri): String {
    val id = android.provider.DocumentsContract.getTreeDocumentId(tree)
    val volume = id.substringBefore(':')
    val label = if (volume == "primary") context.getString(R.string.gn_internal)
    else (context.applicationContext as RecompaApplication).storage.sdLabel() ?: volume
    return (listOf(label) + id.substringAfter(':').split('/').filter { it.isNotEmpty() }).joinToString(" > ")
}
