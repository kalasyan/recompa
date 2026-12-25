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
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background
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
import io.github.kalasyan.recompa.sdk.SdkApps
import io.github.kalasyan.recompa.sdk.SdkFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File

/** True where the page's header already shows the "You have it on…" chips (the port's detail screen). */
val LocalSourceChipsInHeader = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Where the user is in preparing one of a port's files. */
private sealed interface AssetStep {
    data object Idle : AssetStep
    data object Working : AssetStep
    data class Ready(
        val file: File, val fileName: String, val verified: Boolean, val sha1: String?,
        /** Kept for recompa-sdk: Recompa hands it to the port when it opens it ([SdkFiles]). */
        val keptForSdk: Boolean = false,
        /** The copy for recompa-sdk did not fit: how much it needed. */
        val sdkNoSpace: Long? = null,
    ) : AssetStep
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
                if (inEpic(port)) Pill(stringResource(R.string.epic_have_chip), color = OkGreen, textColor = Color.White)
                if (inRomm(port)) Pill(stringResource(R.string.romm_have_chip), color = OkGreen, textColor = Color.White)
                if (inGameNative(port)) Pill(stringResource(R.string.gn_have_chip), color = OkGreen, textColor = Color.White)
            }
        }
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
    // A file prepared or handed over before is still there: the card starts from it.
    var step by remember(port.id, asset.id) { mutableStateOf(ReadyStore.load(files.workDir(port), asset) ?: AssetStep.Idle) }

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
        if (uri != null) launchStep {
            val match = files.prepare(port, asset, uri)
            // A port that uses recompa-sdk gets the file when Recompa opens it: keep it for that.
            if (match is RomMatch.Accepted && SdkApps.usesSdk(context, port, manager.packageName(port))) {
                try {
                    SdkFiles(context).keep(port.id, asset.id, match, uri)
                    AssetStep.Ready(match.file, match.fileName, verified = true, sha1 = null, keptForSdk = true)
                } catch (e: SdkFiles.NoSpaceException) {
                    AssetStep.Ready(match.file, match.fileName, verified = true, sha1 = null, sdkNoSpace = e.needed)
                }
            } else {
                stepOf(match)
            }
        }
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
    val epicGames by app.epic.library.collectAsStateWithLifecycle()
    val epicChoices by app.epic.choices.collectAsStateWithLifecycle()
    // In a collection, Epic may have one of its games and not this one.
    val have = sourcesWith(port).let { all ->
        if (port.isCollection && remember(port, asset, epicGames, epicChoices) { app.epic.match(port, asset) } == null) all - FileSource.EPIC else all
    }
    var searchRomm by remember(key) { mutableStateOf(false) }
    var searchLocal by remember(key) { mutableStateOf(false) }
    var showingSettings by remember { mutableStateOf(false) }
    var choosingEpic by remember(key) { mutableStateOf(false) }
    val onFileReady: (File, String) -> Unit = { file, name -> step = AssetStep.Ready(file, name, verified = false, sha1 = null) }
    // A file prepared or handed over counts for "Ready to play".
    LaunchedEffect(step) {
        if (step is AssetStep.Ready || step is AssetStep.Delivered) app.filesReady.mark(port.id, true)
        ReadyStore.save(files.workDir(port), asset, step)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(asset.label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                // Extras (a DLC): the game plays without them.
                if (asset.optional) Pill(stringResource(R.string.asset_optional))
            }

            UpdateNotice(port, asset)
            // Downloaded from Steam, GOG or Epic into a folder: ready, and nothing else to choose.
            val stored = downloads[key]?.takeIf { (it.plan.source == "steam" || it.plan.source == "gog" || it.plan.source == "epic") && it.zip == null }
            if (stored?.status == GameDownloads.Status.Done) {
                ReadyFromStore(port, asset, stored)
                return@Column
            }

            if (!asset.manual) when (val current = step) {
                AssetStep.Idle -> Unit
                AssetStep.Working -> {
                    Text(stringResource(R.string.asset_working))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is AssetStep.Ready -> ReadyBox {
                    if (current.verified) {
                        Text(stringResource(R.string.asset_verified, current.fileName), color = OkGreen, style = MaterialTheme.typography.titleSmall)
                    } else {
                        Text(stringResource(R.string.asset_unverifiable, current.fileName), style = MaterialTheme.typography.titleSmall)
                        current.sha1?.let { Sha1(it) }
                    }
                    if (current.keptForSdk) {
                        Text(stringResource(R.string.sdk_kept, port.name), style = MaterialTheme.typography.bodySmall, color = OkGreen)
                    }
                    current.sdkNoSpace?.let {
                        Text(stringResource(R.string.sdk_no_space, android.text.format.Formatter.formatFileSize(context, it)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
                is AssetStep.Delivered -> ReadyBox {
                    Text(stringResource(R.string.asset_delivered, current.ready.fileName), color = OkGreen, style = MaterialTheme.typography.titleSmall)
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
                        // A .zip made from a Steam, GOG or Epic download: that job goes too.
                        downloads[key]?.let { app.gameDownloads.deleteFiles(it.key, keepFolder = false) }
                        app.filesReady.mark(port.id, false)
                        step = AssetStep.Idle
                        size
                    }
                }
            }

            // Where the player has the game: Steam, GOG, Epic, RomM, the local folder; only those that have it.
            val card = FileSources.card(have, connected)
            if (ready == null && !working) {
                val pc = PcSourceRules.canTakeFromInstall(port, asset)
                card.shown.forEach { source ->
                    when (source) {
                        FileSource.STEAM, FileSource.GOG, FileSource.EPIC -> if (pc) StoreTake(source, port, asset, onFileReady)
                        FileSource.ROMM -> if (rommFits(asset)) {
                            RommSuggestion(port, asset, files.workDir(port))
                            RommTake(port, asset, files.workDir(port)) { file, name -> launchStep { stepOf(files.prepareFile(port, asset, file, name)) } }
                        }
                        FileSource.LOCAL -> if (gameNativeOffered(port, asset)) GameNativeTake(port, asset, onFileReady)
                    }
                }
                // A download already started from a store that no longer shows (signed out...): its progress.
                stored?.let { s -> FileSource.entries.firstOrNull { it.id == s.plan.source }?.takeIf { it !in card.shown }?.let { StoreTake(it, port, asset, onFileReady) } }
                if (searchRomm) RommTake(port, asset, files.workDir(port)) { file, name -> launchStep { stepOf(files.prepareFile(port, asset, file, name)) } }
                if (searchLocal) GameNativeTake(port, asset, onFileReady)
                if (card.connectHint) {
                    Text(stringResource(R.string.sources_connect_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // The port's own steps: open when nothing here can do it for the player.
            val instructions = instructionsText(asset)
            val sourceCanDoIt = card.shown.isNotEmpty() || stored != null
            var instructionsOpen by remember(key, ready == null && !sourceCanDoIt) { mutableStateOf(ready == null && !sourceCanDoIt) }
            // The quieter ways, in one row: search a source that isn't known to have it, pick by hand, the steps.
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (ready == null && !working) {
                    if (FileSource.ROMM in connected && FileSource.ROMM !in card.shown && rommFits(asset) && !searchRomm) {
                        TextButton(onClick = { searchRomm = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_search_in)) }
                    }
                    if (FileSource.LOCAL in connected && FileSource.LOCAL !in card.shown && gameNativeOffered(port, asset) && !searchLocal) {
                        TextButton(onClick = { searchLocal = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.local_search_in)) }
                    }
                    if (FileSource.EPIC in connected && PcSourceRules.canTakeFromInstall(port, asset) && !PcSourceRules.needsLinuxBuild(asset) && stored == null) {
                        TextButton(onClick = { choosingEpic = true }, modifier = Modifier.focusRing()) {
                            Text(stringResource(if (FileSource.EPIC in card.shown) R.string.epic_choose_other else R.string.epic_choose))
                        }
                    }
                    if (card.connectHint) {
                        TextButton(onClick = { showingSettings = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
                    }
                }
                if (!asset.manual) {
                    val pickLabel = stringResource(if (ready == null) R.string.asset_pick else R.string.asset_pick_other)
                    TextButton(onClick = { pickFile.launch(arrayOf("*/*")) }, enabled = !working, modifier = Modifier.focusRing()) { Text(pickLabel) }
                }
                if (instructions.isNotEmpty()) {
                    TextButton(onClick = { instructionsOpen = !instructionsOpen }, modifier = Modifier.focusRing()) {
                        Text((if (instructionsOpen) "▾ " else "▸ ") + stringResource(R.string.asset_instructions))
                    }
                }
            }
            if (instructionsOpen && instructions.isNotEmpty()) {
                Text(markdownLite(instructions), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (showingSettings) GameSourcesDialog(onDismiss = { showingSettings = false })
    if (choosingEpic) EpicChooser(port, asset, onChosen = { app.storePlans.request(FileSource.EPIC, port, asset, again = true) }, onDismiss = { choosingEpic = false })
}

private val OkGreen = Color(0xFF2E7D32)

/** A file that is ready, in a soft green box. */
@Composable
internal fun ReadyBox(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OkGreen.copy(alpha = 0.14f)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        content = content,
    )
}

/** The port's steps for the file, and Recompa's own note on picking it. */
@Composable
private fun instructionsText(asset: Asset): String = listOfNotNull(
    if (!asset.manual) stringResource(R.string.asset_pick_help) else null,
    asset.instructionsMd?.trim()?.takeIf { it.isNotEmpty() },
).joinToString("\n\n")

/** **bold** and `code` of the catalog's instructions, without the marks. */
internal fun markdownLite(text: String): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val pattern = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")
    var at = 0
    for (m in pattern.findAll(text)) {
        append(text.substring(at, m.range.first))
        val bold = m.groups[1]?.value
        if (bold != null) {
            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)); append(bold); pop()
        } else {
            pushStyle(androidx.compose.ui.text.SpanStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                background = Color.White.copy(alpha = 0.08f)))
            append(m.groups[2]!!.value); pop()
        }
        at = m.range.last + 1
    }
    append(text.substring(at))
}

/** What a file's card was at, kept next to the prepared file so the card shows it when opened again. */
private object ReadyStore {
    private fun file(dir: File, asset: Asset) = File(dir, "${asset.id}.ready.json")

    fun save(dir: File, asset: Asset, step: AssetStep) {
        val ready = (step as? AssetStep.Ready) ?: (step as? AssetStep.Delivered)?.ready
        runCatching {
            when {
                ready != null -> file(dir, asset).apply { parentFile?.mkdirs() }.writeText(
                    org.json.JSONObject().put("path", ready.file.path).put("name", ready.fileName).put("verified", ready.verified)
                        .put("sha1", ready.sha1 ?: "").put("delivered", step is AssetStep.Delivered).toString(),
                )
                step == AssetStep.Idle -> file(dir, asset).delete()
            }
        }
    }

    fun load(dir: File, asset: Asset): AssetStep? = runCatching {
        val o = org.json.JSONObject(file(dir, asset).readText())
        val prepared = File(o.getString("path")).takeIf { it.exists() } ?: return null
        val ready = AssetStep.Ready(prepared, o.getString("name"), o.optBoolean("verified"), o.optString("sha1").ifEmpty { null })
        if (o.optBoolean("delivered")) AssetStep.Delivered(ready) else ready
    }.getOrNull()
}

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
