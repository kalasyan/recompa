package io.github.kalasyan.recompa.ui

import android.os.SystemClock
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.display.SecondScreen
import io.github.kalasyan.recompa.install.InstallPhase
import io.github.kalasyan.recompa.ui.theme.Night
import kotlinx.coroutines.delay

/** How long without input before the second screen turns into a slideshow. */
private const val IDLE_MS = 90_000L
private const val SLIDE_MS = 9_000L
private const val SHOT_MS = 5_000L

/**
 * The second screen: the selected port in full, its screenshots and the files it needs when its
 * page is open, the downloads at the bottom, and the catalog's art when nobody is playing.
 */
@Composable
fun SecondScreenContent(screen: SecondScreen) {
    val selected by screen.selected.collectAsStateWithLifecycle()
    val opened by screen.opened.collectAsStateWithLifecycle()
    val items by screen.items.collectAsStateWithLifecycle()
    val lastInput by screen.lastInput.collectAsStateWithLifecycle()
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(lastInput) {
        idle = false
        delay(IDLE_MS - (SystemClock.uptimeMillis() - lastInput))
        idle = true
    }
    val slides = remember(items) { items.filter { it.port.art?.backdrops.orEmpty().isNotEmpty() }.shuffled() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val queueHeight = maxHeight / 3
            // The downloads sit below the rest and take their room from it, so they never cover the port.
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val item = opened ?: selected
                    when {
                        idle && slides.isNotEmpty() -> Slideshow(slides)
                        item != null -> Showcase(item, open = opened != null)
                        else -> Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.displayMedium,
                            modifier = Modifier.align(Alignment.Center),
                        )
                    }
                }
                Downloads(screen, maxHeight = queueHeight)
            }
        }
    }
}

@Composable
private fun Showcase(item: PortItem, open: Boolean) {
    val port = item.port
    if (port.isExternal) {
        AppShowcase(port)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight
        PortBackdrop(port, Modifier.fillMaxSize())
        val screenshots = port.art?.screenshots.orEmpty()
        val side: (@Composable (Modifier) -> Unit) = { modifier ->
            // A collection: its own files and those of every game.
            val assets = if (port.isCollection) port.assets + port.games.flatMap { gameAssets(it) }
            else port.assetsFor(pickedFork(port))
            when {
                open && assets.isNotEmpty() -> FilesHelp(port.id, assets, modifier)
                open && screenshots.isNotEmpty() -> Screenshots(screenshots, modifier)
                else -> Reports(port, modifier)
            }
        }
        val padding = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(28.dp)
        if (wide) {
            Row(padding, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Info(item, Modifier.weight(1f))
                side(Modifier.weight(1f))
            }
        } else {
            Column(padding, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Info(item, Modifier.fillMaxWidth())
                side(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** Logo, labels, compatibility and the whole description. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Info(item: PortItem, modifier: Modifier) {
    val port = item.port
    val manager = rememberInstallManager()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val status = remember(port, revision) { manager.status(port) }
    Column(
        modifier.background(Panel, RoundedCornerShape(16.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PortTitle(port, logoHeight = 112.dp, style = MaterialTheme.typography.headlineMedium)
        Text(
            stringResource(R.string.original_game, port.game),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Pill(platformLabel(port))
            Pill(typeName(port))
            StatusPill(item, status)
        }
        item.issues.forEach { issue ->
            Text(issueText(issue), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        port.description?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                maxLines = 10,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** How the port runs on players' devices, this one first. Reporting stays on the port's page. */
@Composable
private fun Reports(port: Port, modifier: Modifier) {
    val device = remember { AndroidDevice.modelName() }
    val reports = port.reports.sortedByDescending { it.device.equals(device, ignoreCase = true) }
    Column(
        modifier.background(Panel, RoundedCornerShape(16.dp)).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.section_reports), style = MaterialTheme.typography.titleMedium)
        if (reports.isEmpty()) {
            Text(stringResource(R.string.reports_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        reports.take(6).forEach { report ->
            val mine = report.device.equals(device, ignoreCase = true)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (mine) stringResource(R.string.reports_this_device, report.device) else report.device,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (report.great > 0) Pill(stringResource(R.string.reports_great, report.great), color = MaterialTheme.colorScheme.secondary, textColor = Night)
                    if (report.playable > 0) Pill(stringResource(R.string.reports_playable, report.playable), color = MaterialTheme.colorScheme.primary, textColor = Night)
                    if (report.broken > 0) {
                        Pill(
                            stringResource(R.string.reports_broken, report.broken),
                            color = MaterialTheme.colorScheme.errorContainer,
                            textColor = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
        }
    }
}

/** What the files the port needs are and where they go, while the player picks them on the main screen. */
@Composable
private fun FilesHelp(portId: String, assets: List<io.github.kalasyan.recompa.core.catalog.Asset>, modifier: Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val choices = androidx.compose.runtime.remember(context) { (context.applicationContext as io.github.kalasyan.recompa.RecompaApplication).sourceChoices }
    val rommChoices = androidx.compose.runtime.remember(context) { (context.applicationContext as io.github.kalasyan.recompa.RecompaApplication).rommChoices }
    Column(
        modifier
            .background(Panel, RoundedCornerShape(16.dp))
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.section_files), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.second_screen_files_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        assets.forEach { asset ->
            Spacer(Modifier.height(4.dp))
            Text(asset.label, style = MaterialTheme.typography.titleSmall)
            asset.accepted.forEach { file ->
                listOfNotNull(file.label, file.format).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    stringResource(R.string.asset_sha1, file.sha1),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val hint = if (asset.manual) null else when (asset.delivery.mode) {
                DeliveryMode.IN_APP_PICKER -> stringResource(R.string.asset_hint_picker)
                DeliveryMode.SHARED_FOLDER -> asset.delivery.path?.let { stringResource(R.string.asset_hint_folder, it) }
                DeliveryMode.INTENT -> null
            }
            hint?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            // Found on the player's RomM after installing: bring it from the main screen.
            rommChoices.get(portId, asset.id)?.takeIf { it.suggested }?.let { s ->
                Text(stringResource(R.string.romm_suggest, s.name, s.acceptedLabel ?: s.fileName), style = MaterialTheme.typography.bodyLarge)
            }
            // Taken from GameNative: the folder to choose in the port, big enough to read from the main screen.
            choices.get(portId, asset.id)?.takeIf { asset.delivery.mode == DeliveryMode.IN_APP_PICKER }?.let { choice ->
                Text(stringResource(R.string.gn_pick_path, folderPath(context, choice)), style = MaterialTheme.typography.bodyLarge)
            }
            asset.instructionsMd?.let { Text(it.trim(), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

/** The port's screenshots, one after another. */
@Composable
private fun Screenshots(urls: List<String>, modifier: Modifier) {
    var index by remember(urls) { mutableIntStateOf(0) }
    LaunchedEffect(urls) {
        while (true) {
            delay(SHOT_MS)
            index = (index + 1) % urls.size
        }
    }
    Box(modifier) {
        Crossfade(targetState = urls[index % urls.size], animationSpec = tween(800), label = "screenshot") { url ->
            FallbackImage(
                listOf(url),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** The catalog's hero art with a slow zoom, for when the device sits idle. */
@Composable
private fun Slideshow(slides: List<PortItem>) {
    var index by remember(slides) { mutableIntStateOf(0) }
    LaunchedEffect(slides) {
        while (true) {
            delay(SLIDE_MS)
            index = (index + 1) % slides.size
        }
    }
    Crossfade(targetState = slides[index % slides.size], animationSpec = tween(1200), label = "slideshow") { item ->
        val zoom = remember(item) { Animatable(1f) }
        LaunchedEffect(item) { zoom.animateTo(1.08f, tween((SLIDE_MS + 1200).toInt(), easing = LinearEasing)) }
        Box(Modifier.fillMaxSize().background(Night)) {
            FallbackImage(
                item.port.art?.backdrops.orEmpty(),
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    scaleX = zoom.value
                    scaleY = zoom.value
                },
            )
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Night.copy(alpha = 0f), 1f to Night.copy(alpha = 0.85f))))
            PortTitle(
                item.port,
                logoHeight = 80.dp,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(32.dp),
            )
        }
    }
}

/** How long the download list stays open after the last touch on it. */
private const val QUEUE_OPEN_MS = 10_000L

/**
 * Every port that is downloading, installing or failed. Folded, it is one line with the count
 * and the overall progress; a touch unfolds the list, in the order the downloads started, with
 * buttons to pause or resume. Unfolded it takes at most [maxHeight], scrolls to the newest
 * download, and folds again after a few seconds untouched.
 */
@Composable
private fun Downloads(screen: SecondScreen, maxHeight: Dp) {
    val manager = rememberInstallManager()
    val phases by manager.phases.collectAsStateWithLifecycle()
    val activeIds = phases.filterValues { it != InstallPhase.Idle }.keys
    // The phases map keeps the order a port first downloaded in this session; this keeps the order of this download.
    val order = remember { mutableListOf<String>() }
    order.retainAll(activeIds)
    activeIds.filterNot { it in order }.let { order.addAll(it) }
    var open by remember { mutableStateOf(false) }
    var touchedAt by remember { mutableLongStateOf(0L) }
    LaunchedEffect(open, touchedAt) {
        if (open) {
            delay(QUEUE_OPEN_MS)
            open = false
        }
    }
    if (order.isEmpty()) return
    val list = rememberLazyListState()
    LaunchedEffect(order.size, open) { if (open) list.animateScrollToItem(order.size - 1) }
    // A touch here may take the gamepad's focus with it; give it back to the library.
    fun act(action: () -> Unit) {
        action()
        touchedAt = SystemClock.uptimeMillis()
        screen.refocusLibrary()
    }
    val progresses = order.mapNotNull {
        when (val phase = phases[it]) {
            is InstallPhase.Downloading -> phase.progress
            is InstallPhase.Paused -> phase.progress
            else -> null
        }
    }
    val failed = order.count { phases[it] is InstallPhase.Failed }
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .background(Night)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { act { open = !open } }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val summary = buildList {
                add("${stringResource(R.string.downloads_channel)} · ${order.size}")
                if (progresses.isNotEmpty()) add("${(progresses.average() * 100).toInt()} %")
                if (failed > 0) add(stringResource(R.string.second_screen_failed, failed))
            }.joinToString(" · ")
            Text(summary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Icon(
                if (open) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                contentDescription = stringResource(if (open) R.string.second_screen_fold else R.string.second_screen_unfold),
            )
        }
        if (!open) {
            if (progresses.isNotEmpty()) {
                LinearProgressIndicator(progress = { progresses.average().toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
            }
            return@Column
        }
        LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            items(order.toList(), key = { it }) { portId ->
                val phase = phases[portId] ?: InstallPhase.Idle
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                manager.label(portId),
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                phaseText(phase),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (phase is InstallPhase.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        when (phase) {
                            is InstallPhase.Downloading -> OutlinedButton(onClick = { act { manager.pause(portId) } }) {
                                Text(stringResource(R.string.action_pause))
                            }
                            is InstallPhase.Paused -> {
                                TextButton(onClick = { act { manager.cancelDownload(portId) } }) { Text(stringResource(R.string.cancel)) }
                                Button(onClick = { act { manager.resume(portId) } }) { Text(stringResource(R.string.action_resume)) }
                            }
                            is InstallPhase.Failed -> TextButton(onClick = { act { manager.dismiss(portId) } }) {
                                Text(stringResource(R.string.dismiss))
                            }
                            else -> Unit
                        }
                    }
                    when (phase) {
                        is InstallPhase.Downloading -> phase.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                            ?: LinearProgressIndicator(Modifier.fillMaxWidth())
                        is InstallPhase.Paused -> phase.progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                        InstallPhase.Verifying, InstallPhase.Installing -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun phaseText(phase: InstallPhase): String = when (phase) {
    InstallPhase.Idle -> ""
    is InstallPhase.Downloading -> phase.progress?.let { "${stringResource(R.string.phase_downloading)} ${(it * 100).toInt()} %" }
        ?: stringResource(R.string.phase_downloading)
    is InstallPhase.Paused -> stringResource(R.string.phase_paused)
    InstallPhase.Verifying -> stringResource(R.string.phase_verifying)
    InstallPhase.Installing -> stringResource(R.string.phase_installing)
    InstallPhase.AwaitingUser -> stringResource(R.string.phase_awaiting_user)
    InstallPhase.NeedsPermission -> stringResource(R.string.needs_permission)
    is InstallPhase.ReadyToReplace -> ""
    is InstallPhase.Failed -> errorText(phase.error)
}

/** An app of the Apps section: its cover and name, with no reports or catalog details. */
@Composable
private fun AppShowcase(port: Port) {
    Box(Modifier.fillMaxSize()) {
        PortBackdrop(port, Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.Center).padding(28.dp),
            horizontalArrangement = Arrangement.spacedBy(28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PortCover(port, Modifier.width(200.dp))
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(port.name, style = MaterialTheme.typography.headlineMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(platformName(port.originalPlatform))
                    Pill(stringResource(R.string.apps_type))
                }
            }
        }
    }
}
