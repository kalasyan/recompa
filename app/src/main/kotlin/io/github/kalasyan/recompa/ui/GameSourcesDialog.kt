package io.github.kalasyan.recompa.ui

import android.content.Intent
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
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.sources.GameNativeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One line for the settings list: how GameNative stands. */
@Composable
fun gameSourcesSummary(): String {
    val context = LocalContext.current
    val source = remember(context) { (context.applicationContext as RecompaApplication).gameNative }
    val state by source.state.collectAsStateWithLifecycle()
    val status = when (val s = state) {
        is GameNativeSource.State.Connected ->
            "GameNative: " + pluralStringResource(R.plurals.sources_gn_found, s.games.size, s.games.size)
        GameNativeSource.State.Scanning -> "GameNative: " + stringResource(R.string.sources_gn_scanning)
        else -> "GameNative: " + stringResource(R.string.sources_off)
    }
    return stringResource(R.string.sources_help) + " " + status
}

/**
 * Settings > Game sources: where Recompa looks for the player's own copies of games. GameNative
 * now; a RomM server later, in the same dialog. Every control is a button, so a gamepad reaches all.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GameSourcesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val source = remember(context) { (context.applicationContext as RecompaApplication).gameNative }
    val state by source.state.collectAsStateWithLifecycle()
    val installed = remember(state) { source.isInstalled() }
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
                Text("GameNative", style = MaterialTheme.typography.titleMedium)
                val connected = state as? GameNativeSource.State.Connected
                val message = when {
                    connected != null ->
                        pluralStringResource(R.plurals.sources_gn_found, connected.games.size, connected.games.size)
                    state == GameNativeSource.State.Scanning -> stringResource(R.string.sources_gn_scanning)
                    state == GameNativeSource.State.FolderLost -> stringResource(R.string.sources_gn_lost)
                    !installed -> stringResource(R.string.sources_gn_not_installed)
                    else -> stringResource(R.string.sources_gn_no_folder)
                }
                Text(message)
                if (wrongFolder) Text(stringResource(R.string.sources_gn_wrong), color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    var focusSet = false
                    fun Modifier.firstFocus(): Modifier =
                        if (!focusSet) { focusSet = true; focusRequester(first) } else this
                    if (connected != null) {
                        TextButton(onClick = { source.rescan(force = true) }, modifier = Modifier.firstFocus().focusRing()) {
                            Text(stringResource(R.string.sources_gn_rescan))
                        }
                        TextButton(onClick = { source.forget(); wrongFolder = false }, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.sources_gn_remove))
                        }
                    } else if (!installed && state != GameNativeSource.State.FolderLost) {
                        TextButton(
                            onClick = { context.startSafely(Intent(Intent.ACTION_VIEW, GameNativeSource.WEBSITE.toUri())) },
                            modifier = Modifier.firstFocus().focusRing(),
                        ) { Text(stringResource(R.string.sources_gn_get)) }
                    }
                    if (connected == null && (installed || state == GameNativeSource.State.FolderLost)) {
                        TextButton(
                            onClick = { wrongFolder = false; pickFolder.launch(source.pickFolderIntent()) },
                            modifier = Modifier.firstFocus().focusRing(),
                        ) { Text(stringResource(R.string.sources_gn_pick)) }
                    }
                    source.launchIntent()?.let { launch ->
                        TextButton(onClick = { context.startSafely(launch) }, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.sources_gn_open))
                        }
                    }
                }
                if (connected != null) {
                    Text(stringResource(R.string.sources_gn_sync_help), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { pickSync.launch(null) }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.sources_gn_sync))
                    }
                }
                HorizontalDivider()
                Text(stringResource(R.string.sources_romm), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.sources_romm_soon), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.gallery_close)) }
        },
    )
}
