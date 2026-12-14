package io.github.kalasyan.recompa.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.core.sources.FileSource
import io.github.kalasyan.recompa.core.sources.FileSources
import io.github.kalasyan.recompa.core.sources.PcSourceRules
import io.github.kalasyan.recompa.sources.GameDownloads
import androidx.compose.runtime.Composable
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
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.assets.AssetFiles
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.rom.RomMatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** True where the page's header already shows the "You have it on…" chips (the port's detail screen). */
val LocalSourceChipsInHeader = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Where the user is in preparing one of a port's files. */
private sealed interface AssetStep {
    data object Idle : AssetStep
    data object Working : AssetStep
    data class Ready(val file: File, val fileName: String, val verified: Boolean, val sha1: String?) : AssetStep
    data class WrongVersion(val sha1: String) : AssetStep
    data object BadArchive : AssetStep
    data object Failed : AssetStep
    data class Delivered(val ready: Ready) : AssetStep
}

/** Lets the user pick their own copy of each file a port needs, checks it and hands it to the port. */
@Composable
fun AssetWizard(port: Port, assets: List<Asset> = port.assets) {
    val context = LocalContext.current
    val files = remember {
        val app = context.applicationContext as RecompaApplication
        AssetFiles(app) { port -> app.storage.baseDir(app.prefs.storageFor(port.id)) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Where the player has the game, in one row; not again when the page's header shows it.
        if (!LocalSourceChipsInHeader.current) {
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (inSteam(port)) Pill(stringResource(R.string.steam_have_chip), color = OkGreen, textColor = Color.White)
                if (inGog(port)) Pill(stringResource(R.string.gog_have_chip), color = OkGreen, textColor = Color.White)
                if (inRomm(port)) Pill(stringResource(R.string.romm_have_chip), color = OkGreen, textColor = Color.White)
                if (inGameNative(port)) Pill(stringResource(R.string.gn_have_chip), color = OkGreen, textColor = Color.White)
            }
        }
        StoreOfferBanner(port)
        assets.forEach { AssetCard(port, it, files) }
        Text(
            stringResource(R.string.files_disclaimer),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AssetCard(port: Port, asset: Asset, files: AssetFiles) {
    val context = LocalContext.current
    val manager = rememberInstallManager()
    val scope = rememberCoroutineScope()
    var step by remember(port.id, asset.id) { mutableStateOf<AssetStep>(AssetStep.Idle) }

    fun launchStep(block: suspend () -> AssetStep) {
        val previous = step
        step = AssetStep.Working
        scope.launch {
            step = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (previous is AssetStep.Ready) previous else AssetStep.Failed
            }
        }
    }

    fun stepOf(match: RomMatch): AssetStep = when (match) {
        is RomMatch.Accepted -> AssetStep.Ready(match.file, match.fileName, verified = true, sha1 = null)
        is RomMatch.Unverifiable -> AssetStep.Ready(match.file, match.fileName, verified = false, sha1 = match.sha1)
        is RomMatch.WrongVersion -> AssetStep.WrongVersion(match.sha1)
        RomMatch.BadArchive -> AssetStep.BadArchive
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) launchStep { stepOf(files.prepare(port, asset, uri)) }
    }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val ready = step as? AssetStep.Ready
        if (uri != null && ready != null) launchStep { files.saveTo(ready.file, uri); AssetStep.Delivered(ready) }
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val ready = step as? AssetStep.Ready
        if (uri != null && ready != null) launchStep { files.saveToFolder(ready.file, ready.fileName, uri); AssetStep.Delivered(ready) }
    }

    val app = remember(context) { context.applicationContext as RecompaApplication }
    val downloads by app.gameDownloads.items.collectAsStateWithLifecycle()
    val key = "${port.id}/${asset.id}"
    val connected = connectedSources()
    val have = sourcesWith(port)
    var searchRomm by remember(key) { mutableStateOf(false) }
    var searchLocal by remember(key) { mutableStateOf(false) }
    var showingSettings by remember { mutableStateOf(false) }
    val onFileReady: (File, String) -> Unit = { file, name -> step = AssetStep.Ready(file, name, verified = false, sha1 = null) }
    // A file prepared or handed over counts for "Ready to play".
    LaunchedEffect(step) {
        if (step is AssetStep.Ready || step is AssetStep.Delivered) app.filesReady.mark(port.id, true)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(asset.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                // Extras (a DLC): the game plays without them.
                if (asset.optional) Pill(stringResource(R.string.asset_optional))
            }
            // Nothing to pick: the player follows the steps by hand (or a source brings the files).
            if (asset.manual) asset.instructionsMd?.let { Text(it.trim(), style = MaterialTheme.typography.bodySmall) }

            UpdateNotice(port, asset)
            // Downloaded from Steam or GOG into a folder: ready, and nothing else to choose.
            val stored = downloads[key]?.takeIf { (it.plan.source == "steam" || it.plan.source == "gog") && it.zip == null }
            if (stored?.status == GameDownloads.Status.Done) {
                ReadyFromStore(port, asset, stored)
                return@Column
            }

            if (!asset.manual) when (val current = step) {
                AssetStep.Idle -> {
                    Text(stringResource(R.string.asset_pick_help), style = MaterialTheme.typography.bodySmall)
                    asset.instructionsMd?.let { Text(it.trim(), style = MaterialTheme.typography.bodySmall) }
                }
                AssetStep.Working -> {
                    Text(stringResource(R.string.asset_working))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is AssetStep.Ready -> {
                    if (current.verified) {
                        Text(stringResource(R.string.asset_verified, current.fileName), color = OkGreen)
                    } else {
                        Text(stringResource(R.string.asset_unverifiable, current.fileName))
                        current.sha1?.let { Sha1(it) }
                    }
                    deliveryHint(asset)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
                is AssetStep.WrongVersion -> {
                    Text(stringResource(R.string.asset_wrong_version), color = MaterialTheme.colorScheme.error)
                    Sha1(current.sha1)
                }
                AssetStep.BadArchive -> Text(
                    stringResource(if (asset.zipOk) R.string.asset_empty_zip else R.string.asset_no_zip),
                    color = MaterialTheme.colorScheme.error,
                )
                AssetStep.Failed -> Text(stringResource(R.string.asset_failed), color = MaterialTheme.colorScheme.error)
                is AssetStep.Delivered -> {
                    Text(stringResource(R.string.asset_delivered, current.ready.fileName), color = OkGreen)
                    asset.instructionsMd?.let { Text(it.trim(), style = MaterialTheme.typography.bodySmall) }
                }
            }
            val ready = (step as? AssetStep.Ready) ?: (step as? AssetStep.Delivered)?.ready
            val working = step == AssetStep.Working
            if (ready != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(enabled = !working, modifier = Modifier.focusRing(), onClick = {
                        when (asset.delivery.mode) {
                            DeliveryMode.IN_APP_PICKER -> saveFile.launch(ready.fileName)
                            DeliveryMode.SHARED_FOLDER -> pickFolder.launch(null)
                            DeliveryMode.INTENT -> launchStep {
                                context.startSafely(files.shareIntent(port, ready.file, ready.fileName, manager.packageName(port)))
                                AssetStep.Delivered(ready)
                            }
                        }
                    }) { Text(stringResource(deliverLabel(asset.delivery.mode))) }
                    DeleteFilesButton {
                        val size = ready.file.length()
                        ready.file.delete()
                        // A .zip made from a Steam or GOG download: that job goes too.
                        downloads[key]?.let { app.gameDownloads.deleteFiles(it.key, keepFolder = false) }
                        app.filesReady.mark(port.id, false)
                        step = AssetStep.Idle
                        size
                    }
                }
            }

            // Where the player has the game: Steam, GOG, RomM, the local folder; only those that have it.
            if (ready == null && !working) {
                val card = FileSources.card(have, connected)
                val pc = PcSourceRules.canTakeFromInstall(port, asset)
                card.shown.forEach { source ->
                    when (source) {
                        FileSource.STEAM, FileSource.GOG -> if (pc) StoreTake(source, port, asset, onFileReady)
                        FileSource.ROMM -> if (rommFits(asset)) {
                            RommSuggestion(port, asset, files.workDir(port))
                            RommTake(port, asset, files.workDir(port)) { file, name -> launchStep { stepOf(files.prepareFile(port, asset, file, name)) } }
                        }
                        FileSource.LOCAL -> if (gameNativeOffered(port, asset)) GameNativeTake(port, asset, onFileReady)
                    }
                }
                // A download already started from a store that no longer shows (signed out...): its progress.
                stored?.let { s -> FileSource.entries.firstOrNull { it.id == s.plan.source }?.takeIf { it !in card.shown }?.let { StoreTake(it, port, asset, onFileReady) } }
                // Connected but not known to have it: a quieter search.
                if (FileSource.ROMM in connected && FileSource.ROMM !in card.shown && rommFits(asset)) {
                    if (searchRomm) RommTake(port, asset, files.workDir(port)) { file, name -> launchStep { stepOf(files.prepareFile(port, asset, file, name)) } }
                    else TextButton(onClick = { searchRomm = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_search_in)) }
                }
                if (FileSource.LOCAL in connected && FileSource.LOCAL !in card.shown && gameNativeOffered(port, asset)) {
                    if (searchLocal) GameNativeTake(port, asset, onFileReady)
                    else TextButton(onClick = { searchLocal = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.local_search_in)) }
                }
                if (card.connectHint) {
                    Text(stringResource(R.string.sources_connect_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { showingSettings = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
                }
            }

            // By hand, last.
            if (!asset.manual) {
                val pickLabel = stringResource(if (ready == null) R.string.asset_pick else R.string.asset_pick_other)
                OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }, enabled = !working, modifier = Modifier.focusRing()) { Text(pickLabel) }
            }
        }
    }
    if (showingSettings) GameSourcesDialog(onDismiss = { showingSettings = false })
}

private val OkGreen = Color(0xFF2E7D32)

@Composable
private fun Sha1(sha1: String) {
    SelectionContainer {
        Text(
            stringResource(R.string.asset_sha1, sha1),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun deliveryHint(asset: Asset): String? = when (asset.delivery.mode) {
    DeliveryMode.IN_APP_PICKER -> stringResource(R.string.asset_hint_picker)
    DeliveryMode.SHARED_FOLDER -> asset.delivery.path?.let { stringResource(R.string.asset_hint_folder, it) }
    DeliveryMode.INTENT -> null
}

private fun deliverLabel(mode: DeliveryMode): Int = when (mode) {
    DeliveryMode.IN_APP_PICKER -> R.string.asset_save
    DeliveryMode.SHARED_FOLDER -> R.string.asset_save_folder
    DeliveryMode.INTENT -> R.string.asset_send
}
