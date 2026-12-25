package io.github.kalasyan.recompa.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
        if (FileSource.EPIC in connected) add("Epic Games")
        if (FileSource.ROMM in connected) add("RomM")
        (local as? LocalFolderSource.State.Connected)?.let { s ->
            add(stringResource(R.string.local_title) + ": " + pluralStringResource(R.plurals.sources_gn_found, s.games.size, s.games.size))
        }
    }
    // What is connected; before anything is, what this is for.
    return names.joinToString(" · ").ifEmpty { stringResource(R.string.sources_help) }
}

/**
 * Settings > Accounts and sources: where Recompa gets the player's own copies of games. Steam,
 * GOG, Epic Games, the player's RomM server, a local folder of PC games, and the games folder where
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

    var pane by remember { mutableStateOf(SourcePane.STEAM) }
    var showingDetail by remember { mutableStateOf(false) }
    // One source's controls: the same ones as before, now on their own page.
    val detail: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // How the sign-in works, where the player signs in.
            if (pane == SourcePane.STEAM || pane == SourcePane.GOG || pane == SourcePane.EPIC) {
                Text(stringResource(R.string.sources_privacy), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            when (pane) {
                SourcePane.STEAM -> SteamSection()
                SourcePane.GOG -> GogSection()
                SourcePane.EPIC -> EpicSection()
                SourcePane.ROMM -> RommSection()
                SourcePane.LOCAL -> {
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
                            TextButton(onClick = { source.rescan(force = true) }, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.sources_gn_rescan))
                            }
                            TextButton(onClick = { source.forget(); wrongFolder = false }, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.sources_gn_remove))
                            }
                        } else {
                            TextButton(
                                onClick = { wrongFolder = false; pickFolder.launch(source.pickFolderIntent()) },
                                modifier = Modifier.focusRing(),
                            ) { Text(stringResource(R.string.sources_gn_pick)) }
                        }
                    }
                    if (connected != null) {
                        Text(stringResource(R.string.sources_gn_sync_help), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { pickSync.launch(null) }, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.sources_gn_sync))
                        }
                    }
                }
                SourcePane.GAMES -> GamesFolderSection()
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                val wide = maxWidth >= 700.dp
                BackHandler(enabled = !wide && showingDetail) { showingDetail = false }
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!wide && showingDetail) {
                            IconButton(onClick = { showingDetail = false }, modifier = Modifier.focusRing()) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                            }
                        }
                        Text(stringResource(R.string.sources_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.gallery_close)) }
                    }
                    Text(stringResource(R.string.sources_accounts_notice), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val list: @Composable (Modifier) -> Unit = { mod ->
                        SourceList(pane, wide, first, mod) { picked ->
                            pane = picked
                            if (!wide) showingDetail = true
                        }
                    }
                    when {
                        wide -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            list(Modifier.width(300.dp).fillMaxHeight())
                            Box(Modifier.weight(1f).fillMaxHeight()) { detail() }
                        }
                        showingDetail -> detail()
                        else -> list(Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
}

private enum class SourcePane { STEAM, GOG, EPIC, ROMM, LOCAL, GAMES }

/**
 * The sources, one per line with how each stands ("Connected as …", "Not connected"): choosing one
 * shows its page. Moving the focus over them with a gamepad shows each page at once on a wide screen.
 */
@Composable
private fun SourceList(selected: SourcePane, wide: Boolean, first: FocusRequester, modifier: Modifier, onPick: (SourcePane) -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val steam by app.steam.login.collectAsStateWithLifecycle()
    val gog by app.gog.login.collectAsStateWithLifecycle()
    val epic by app.epic.login.collectAsStateWithLifecycle()
    val romm by app.romm.connection.collectAsStateWithLifecycle()
    val local by app.localFolder.state.collectAsStateWithLifecycle()
    val games by app.prefs.gamesFolder.collectAsStateWithLifecycle()
    val off = stringResource(R.string.sources_not_connected)
    val expired = stringResource(R.string.sources_expired)
    val rows = listOf(
        Triple(SourcePane.STEAM, "Steam", steam?.let { if (it.expired) expired else stringResource(R.string.sources_connected_as, it.accountName) } ?: off),
        Triple(SourcePane.GOG, "GOG", gog?.let { if (it.expired) expired else stringResource(R.string.sources_connected_as, it.name) } ?: off),
        Triple(SourcePane.EPIC, "Epic Games", epic?.let { if (it.expired) expired else stringResource(R.string.sources_connected_as, it.name) } ?: off),
        Triple(SourcePane.ROMM, stringResource(R.string.sources_romm), romm?.let { it.url.substringAfter("://").substringBefore('/') } ?: off),
        Triple(SourcePane.LOCAL, stringResource(R.string.local_title), (local as? LocalFolderSource.State.Connected)?.let {
            pluralStringResource(R.plurals.sources_gn_found, it.games.size, it.games.size)
        } ?: off),
        Triple(SourcePane.GAMES, stringResource(R.string.games_folder_title), games?.let { gamesFolderLabel(context, it.toUri()) }
            ?: stringResource(R.string.games_folder_none)),
    )
    val on = mapOf(
        SourcePane.STEAM to (steam?.expired == false), SourcePane.GOG to (gog?.expired == false), SourcePane.EPIC to (epic?.expired == false), SourcePane.ROMM to (romm != null),
        SourcePane.LOCAL to (local is LocalFolderSource.State.Connected), SourcePane.GAMES to (games != null),
    )
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEachIndexed { i, (pane, title, status) ->
            val isSelected = wide && pane == selected
            Surface(
                onClick = { onPick(pane) },
                shape = RoundedCornerShape(14.dp),
                color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
                    .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                    .onFocusChanged { if (it.isFocused && wide) onPick(pane) }
                    .focusRing(RoundedCornerShape(14.dp)),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Green: connected or chosen; grey: not yet.
                    Box(Modifier.size(10.dp).background(if (on[pane] == true) Color(0xFF43A047) else MaterialTheme.colorScheme.outline, CircleShape))
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(title, style = MaterialTheme.typography.titleSmall)
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/**
 * The games folder: where game files brought from Steam, GOG, Epic or RomM are written, one subfolder per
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
