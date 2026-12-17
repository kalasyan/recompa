package io.github.kalasyan.recompa.ui

import android.view.KeyEvent as AndroidKeyEvent
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.core.catalog.Driver
import io.github.kalasyan.recompa.core.catalog.DriverFit
import io.github.kalasyan.recompa.core.catalog.DriverVersion
import io.github.kalasyan.recompa.core.catalog.Gpu
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.install.PortStatus
import io.github.kalasyan.recompa.data.AppStyle
import io.github.kalasyan.recompa.data.DriverError
import io.github.kalasyan.recompa.data.DriverManager
import io.github.kalasyan.recompa.data.KeptDriver
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.LocalAppStyle
import io.github.kalasyan.recompa.ui.theme.LocalPalette
import io.github.kalasyan.recompa.ui.theme.Night

private enum class SectionFilter(val emulatorLabel: Int, val driverLabel: Int, val toolsOnly: Boolean = false) {
    ALL(R.string.filter_all, R.string.filter_all),
    HAVE(R.string.filter_installed, R.string.section_filter_downloaded),
    COMPATIBLE(R.string.filter_compatible, R.string.filter_compatible),
    UPDATES(R.string.section_filter_updates, R.string.section_filter_updates),
    // Tools only, and only for the kinds the catalog has when it has more than one.
    EMULATORS(R.string.section_filter_emulators, 0, toolsOnly = true),
    PORT_BUILDERS(R.string.section_filter_port_builders, 0, toolsOnly = true),
    UTILITIES(R.string.section_filter_utilities, 0, toolsOnly = true),
}

/** The kind filter that matches [port], a tool of the section; also the order they are listed in. */
private fun toolFilter(port: Port): SectionFilter = when {
    port.isUtility -> SectionFilter.UTILITIES
    port.isPortBuilder -> SectionFilter.PORT_BUILDERS
    else -> SectionFilter.EMULATORS
}

/** Where an emulator or a driver stands, for its card and its button. */
private sealed interface EntryState {
    data object Missing : EntryState
    data class Working(val progress: Float) : EntryState
    data object Current : EntryState
    data object Outdated : EntryState
}

/** One emulator or driver, as the section lists it. */
private class Entry(
    val id: String,
    val name: String,
    val by: String,
    /** Systems or GPUs, and whether each is this device's. */
    val tags: List<Pair<String, Boolean>>,
    val version: String?,
    val size: Long?,
    val fit: DriverFit,
    val state: EntryState,
    val emulator: PortItem? = null,
    val driver: Driver? = null,
)

/**
 * The Emulators or the Drivers section: a header with the menu button beside the RECOMPA name,
 * filters (L1/R1), and a grid of wide cards in landscape or a list in portrait. An emulator opens
 * its port page, where it installs and updates like any port. A driver opens a page with all its
 * published versions, any of which can be downloaded to Download/Recompa/drivers/<id>/.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SectionScreen(
    section: AppSection,
    state: CatalogState,
    onHub: () -> Unit,
    onSettings: () -> Unit,
    onOpenEmulator: (PortItem) -> Unit,
    initialDetail: String? = null,
) {
    val ready = state as? CatalogState.Ready
    val skin = hubSkin()
    val drivers = section == AppSection.DRIVERS
    val portrait = isPortrait()
    val style = LocalAppStyle.current
    var filter by rememberSaveable(section) { mutableStateOf(SectionFilter.ALL) }
    var detail by rememberSaveable(section) { mutableStateOf(initialDetail) }
    LaunchedEffect(initialDetail) { if (initialDetail != null) detail = initialDetail }

    val manager = rememberInstallManager()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val driverManager = rememberDriverManager()
    val kept by driverManager.kept.collectAsStateWithLifecycle()
    val progress by driverManager.progress.collectAsStateWithLifecycle()
    val renderer by rememberGpuRenderer()
    val gpus = ready?.gpus.orEmpty()
    val family = gpuFamily(renderer, gpus)
    LaunchedEffect(Unit) { driverManager.refresh() }
    androidx.lifecycle.compose.LifecycleResumeEffect(manager) {
        manager.refresh()
        onPauseOrDispose { }
    }
    val emulatorItems = ready?.emulators.orEmpty()
    LaunchedEffect(emulatorItems) { manager.recoverRecords(emulatorItems.map { it.port }) }

    val entries = if (drivers) {
        ready?.drivers.orEmpty().map { d ->
            val latest = d.latest
            val have = kept[d.id].orEmpty()
            val working = latest?.let { progress[driverManager.progressKey(d.id, it)] }
            Entry(
                id = d.id, name = d.name, by = d.vendor,
                tags = d.gpus.map { g -> (gpus.firstOrNull { it.id == g }?.name ?: g) to (g == family?.id) },
                version = latest?.tag, size = latest?.release?.asset?.size,
                fit = d.compatibility(family?.id, android.os.Build.VERSION.SDK_INT),
                state = when {
                    working != null -> EntryState.Working(working)
                    have.isEmpty() -> EntryState.Missing
                    latest != null && have.none { it.key == latest.key } -> EntryState.Outdated
                    else -> EntryState.Current
                },
                driver = d,
            )
        }
    } else {
        remember(emulatorItems, revision) { emulatorItems.associateWith { manager.status(it.port) } }.map { (item, status) ->
            val release = item.port.recommendedFork?.release
            Entry(
                id = item.port.id, name = item.port.name, by = item.port.developer.orEmpty(),
                // A port builder or a utility says so first: it isn't an emulator, though it lives beside them.
                tags = (if (item.port.isPortBuilder || item.port.isUtility) listOf(typeName(item.port) to false) else emptyList()) +
                    item.port.systems.map { platformName(it) to false },
                version = release?.tag, size = release?.asset?.size,
                fit = if (item.compatible) DriverFit.YES else DriverFit.NO,
                state = when (status) {
                    PortStatus.NotInstalled -> EntryState.Missing
                    is PortStatus.UpdateAvailable -> EntryState.Outdated
                    else -> EntryState.Current
                },
                emulator = item,
            )
        }
    }
    // The kind filters only make sense when the tools include more than one kind, and only those it has.
    val kinds = if (drivers) emptySet() else emulatorItems.map { toolFilter(it.port) }.toSet()
    val filters = SectionFilter.entries.filter { !it.toolsOnly || (kinds.size > 1 && it in kinds) }
    val shown = entries.filter { e ->
        when (filter) {
            SectionFilter.ALL -> true
            SectionFilter.HAVE -> e.state == EntryState.Current || e.state == EntryState.Outdated
            SectionFilter.COMPATIBLE -> e.fit != DriverFit.NO
            SectionFilter.UPDATES -> e.state == EntryState.Outdated
            SectionFilter.EMULATORS, SectionFilter.PORT_BUILDERS, SectionFilter.UTILITIES ->
                e.emulator?.port?.let(::toolFilter) == filter
        }
    }.sortedWith(
        // Emulators first, then port builders, then utilities, so the kinds don't mix; within each,
        // the ones this device can run first.
        compareBy<Entry>({ it.emulator?.port?.let(::toolFilter)?.ordinal ?: 0 }, { it.fit == DriverFit.NO }),
    )
    val title = stringResource(if (drivers) R.string.hub_drivers else R.string.hub_emulators)
    val focusFirst = remember { FocusRequester() }
    LaunchedEffect(filter, detail, shown.isEmpty()) {
        if (detail != null) return@LaunchedEffect
        focusWhenReady(focusFirst)
    }
    val open: (Entry) -> Unit = { entry ->
        if (entry.emulator != null) onOpenEmulator(entry.emulator) else detail = entry.id
    }

    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val options = filters
            when (event.key.nativeKeyCode) {
                // By position among the filters shown: the kind ones may skip some.
                AndroidKeyEvent.KEYCODE_BUTTON_L1 -> filter = options[(options.indexOf(filter) - 1).mod(options.size)]
                AndroidKeyEvent.KEYCODE_BUTTON_R1 -> filter = options[(options.indexOf(filter) + 1).mod(options.size)]
                AndroidKeyEvent.KEYCODE_BUTTON_START -> onHub()
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        HubBackground()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Header: the menu button, then the RECOMPA name untouched, then the section.
            val header: @Composable () -> Unit = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HubButton(onHub, tint = if (style == AppStyle.ARCADE) Color(0xFF00FFF0) else Color.White, shape = if (skin.shape == RectangleShape) RectangleShape else CircleShape)
                    Spacer(Modifier.width(6.dp))
                    HubBrand()
                    Text(
                        "  ·  " + (if (skin.upper) title.uppercase() else title),
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                    )
                    Text(
                        "  ${entries.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val chips: @Composable (Modifier) -> Unit = { modifier ->
                Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    filters.forEach { f ->
                        SectionChip(
                            stringResource(if (drivers) f.driverLabel else f.emulatorLabel).let { if (skin.upper) it.uppercase() else it },
                            selected = f == filter,
                            shape = if (skin.shape == RectangleShape) RectangleShape else RoundedCornerShape(50),
                        ) { filter = f }
                    }
                }
            }
            val settings: @Composable () -> Unit = {
                IconButton(onClick = onSettings, modifier = Modifier.focusRing(CircleShape)) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = Color.White)
                }
            }
            if (portrait) {
                HeaderLine(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 4.dp), name = header, actions = settings)
                chips(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    header()
                    Spacer(Modifier.width(20.dp))
                    chips(Modifier.weight(1f))
                    settings()
                }
            }
            if (drivers) GpuNotice(renderer, family, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            val card: @Composable (Entry, Int) -> Unit = { entry, index ->
                EntryCard(
                    entry,
                    drivers = drivers,
                    skin = skin,
                    focus = focusFirst.takeIf { index == 0 },
                    onOpen = { open(entry) },
                )
            }
            if (ready == null) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.CircularProgressIndicator()
                }
            } else if (shown.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(
                            when {
                                entries.isNotEmpty() -> R.string.empty_filter
                                drivers -> R.string.hub_empty_drivers
                                else -> R.string.hub_empty_emulators
                            },
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else if (portrait) {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) { items(shown, key = { it.id }) { card(it, shown.indexOf(it)) } }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(300.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { items(shown, key = { it.id }) { card(it, shown.indexOf(it)) } }
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ButtonHint("A", stringResource(R.string.hint_open))
                ButtonHint("L1/R1", stringResource(R.string.hint_filter))
                ButtonHint("START", stringResource(R.string.hint_hub))
            }
        }
        val openDriver = entries.firstOrNull { it.id == detail }?.driver
        if (openDriver != null) {
            BackHandler { detail = null }
            DriverDetail(openDriver, driverManager, kept[openDriver.id].orEmpty(), progress, gpus, renderer, family, skin, portrait,
                onClose = { detail = null })
        }
    }
}

@Composable
private fun SectionChip(label: String, selected: Boolean, shape: Shape, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // The picked chip scrolls itself into view: the last ones were left cut at the edge.
    val reveal = remember { BringIntoViewRequester() }
    LaunchedEffect(selected) { if (selected) reveal.bringIntoView() }
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) Night else Color.White,
        maxLines = 1,
        modifier = Modifier
            .bringIntoViewRequester(reveal)
            .clip(shape)
            .background(if (selected) Color.White else Panel)
            .then(if (focused) Modifier.border(2.dp, Accent, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** What GPU this is and what that means for the drivers. */
@Composable
private fun GpuNotice(renderer: String?, family: Gpu?, modifier: Modifier) {
    Text(
        when {
            renderer == null -> stringResource(R.string.driver_gpu_unknown)
            family == null -> stringResource(R.string.driver_gpu_other, renderer)
            else -> stringResource(R.string.driver_gpu, renderer, family.name)
        } + "  " + stringResource(R.string.driver_only_download),
        style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = 0.85f),
        modifier = modifier.fillMaxWidth().background(Panel, RoundedCornerShape(LocalPalette.current.corner)).padding(10.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryCard(
    entry: Entry,
    drivers: Boolean,
    skin: HubSkin,
    focus: FocusRequester?,
    onOpen: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = if (skin.shape == RectangleShape) RectangleShape else RoundedCornerShape(LocalPalette.current.corner + 2.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .alpha(if (entry.fit == DriverFit.NO) 0.5f else 1f)
            .clip(shape)
            .background(Panel)
            .then(if (focused) Modifier.border(3.dp, skin.focus, shape) else Modifier.border(1.dp, Color.White.copy(alpha = 0.08f), shape))
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onOpen)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (entry.emulator != null) EmulatorIcon(entry.emulator.port, 56) else DriverIcon(56)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(entry.by.takeIf { it.isNotBlank() }, entry.version, entry.size?.let { formatSize(it) }).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), maxLines = 1) {
                entry.tags.forEach { (tag, mine) ->
                    Text(
                        tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (mine) Night else Color.White,
                        modifier = Modifier.background(if (mine) LocalPalette.current.secondary else Color.White.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            when {
                entry.state is EntryState.Working ->
                    LinearProgressIndicator(progress = { (entry.state as EntryState.Working).progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                entry.fit == DriverFit.NO -> Text(
                    stringResource(if (drivers) R.string.driver_not_for_gpu else R.string.not_compatible),
                    style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFB27D), modifier = Modifier.padding(top = 4.dp),
                )
                entry.fit == DriverFit.UNKNOWN && drivers -> Text(
                    stringResource(R.string.driver_gpu_unchecked),
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        StatusAction(entry.state, drivers, compact = true, onAction = onOpen)
    }
}

/** Install / Update / Open for an emulator, Download / Update / Downloaded for a driver. */
@Composable
private fun StatusAction(state: EntryState, drivers: Boolean, compact: Boolean, onAction: () -> Unit, modifier: Modifier = Modifier) {
    val label = when (state) {
        EntryState.Missing -> stringResource(if (drivers) R.string.driver_download else R.string.section_install)
        EntryState.Outdated -> stringResource(R.string.section_update)
        EntryState.Current -> stringResource(if (drivers) R.string.driver_downloaded else R.string.section_open)
        is EntryState.Working -> "${(state.progress * 100).toInt()} %"
    }
    val primary = state == EntryState.Missing || state == EntryState.Outdated
    val shape = if (LocalPalette.current.corner == 0.dp) RectangleShape else RoundedCornerShape(50)
    if (primary) {
        Button(
            onClick = onAction,
            shape = shape,
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = LocalPalette.current.onAccent),
            contentPadding = PaddingValues(horizontal = if (compact) 14.dp else 22.dp),
            modifier = modifier.focusRing(shape),
        ) { Text(label, maxLines = 1) }
    } else {
        OutlinedButton(
            onClick = onAction,
            shape = shape,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.3f)),
            contentPadding = PaddingValues(horizontal = if (compact) 14.dp else 22.dp),
            modifier = modifier.focusRing(shape),
        ) { Text(label, maxLines = 1, color = Color.White) }
    }
}

@Composable
private fun DriverIcon(size: Int) {
    val accent = Accent
    Box(Modifier.size(size.dp).background(Color(0xFF14232A), RoundedCornerShape((size / 5).dp)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size((size * 0.55).dp)) {
            val s = this.size.width
            drawRoundRect(accent, Offset.Zero, Size(s, s), CornerRadius(s / 8), style = Stroke(s / 14))
            drawRoundRect(accent.copy(alpha = 0.4f), Offset(s * 0.28f, s * 0.28f), Size(s * 0.44f, s * 0.44f), CornerRadius(s / 16))
        }
    }
}

/**
 * A driver's page: what it is, whether it suits this GPU, and every published version, each
 * with its own download (they are kept side by side) or delete button.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DriverDetail(
    driver: Driver,
    manager: DriverManager,
    kept: List<KeptDriver>,
    progress: Map<String, Float>,
    gpus: List<Gpu>,
    renderer: String?,
    family: Gpu?,
    skin: HubSkin,
    portrait: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val errors by manager.errors.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(driver.id) { focusWhenReady(first) }
    val fit = driver.compatibility(family?.id, android.os.Build.VERSION.SDK_INT)
    val latest = driver.latest
    val newest = kept.maxByOrNull { k -> driver.versions.indexOfFirst { it.key == k.key }.let { if (it < 0) Int.MAX_VALUE else -it } }
    val start: (Intent) -> Boolean = { intent -> runCatching { context.startActivity(intent) }.isSuccess }
    // A dialog window of its own: the gamepad focus stays inside the page and can't wander off
    // to the list behind it. Back closes it. Taps outside the sheet close it too, without the
    // backdrop becoming something the D-pad can land on.
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).pointerInput(Unit) {
                detectTapGestures { onClose() }
            },
        ) {
            val sheetShape = if (skin.shape == RectangleShape || portrait) RectangleShape else RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp)
            Column(
                Modifier
                    .align(Alignment.CenterEnd)
                    .then(if (portrait) Modifier.fillMaxSize() else Modifier.fillMaxWidth(0.55f).fillMaxHeight())
                    .clip(sheetShape)
                    .background(Night)
                    .then(if (LocalAppStyle.current == AppStyle.ARCADE) Modifier.border(2.dp, Color(0xFF00FFF0), sheetShape) else Modifier)
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DriverIcon(72)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(driver.name, style = MaterialTheme.typography.headlineSmall, color = Color.White)
                        Text(driver.vendor, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                driver.description?.let {
                    Spacer(Modifier.height(14.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.9f))
                }
                Spacer(Modifier.height(14.dp))
                Fact(stringResource(R.string.section_version), latest?.tag ?: "—")
                Fact(stringResource(R.string.section_downloaded), kept.joinToString(", ") { it.tag }.ifEmpty { "—" })
                Fact(stringResource(R.string.section_size), formatSize(latest?.release?.asset?.size))
                Fact(stringResource(R.string.section_folder), "Download/Recompa/drivers/${driver.id}/")
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.section_gpus), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    driver.gpus.forEach { g ->
                        val mine = g == family?.id
                        val name = gpus.firstOrNull { it.id == g }?.name ?: g
                        Text(
                            if (mine) "$name ✓" else name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (mine) Night else Color.White,
                            modifier = Modifier.background(if (mine) LocalPalette.current.secondary else Color.White.copy(alpha = 0.12f), RoundedCornerShape(4.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    when (fit) {
                        DriverFit.YES -> stringResource(R.string.driver_fits, renderer.orEmpty())
                        DriverFit.NO -> stringResource(R.string.driver_warn_gpu, renderer ?: "?", family?.name ?: "?")
                        DriverFit.UNKNOWN -> stringResource(R.string.driver_gpu_unknown)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (fit == DriverFit.NO) Night else Color.White,
                    modifier = Modifier.fillMaxWidth()
                        .background(if (fit == DriverFit.NO) Color(0xFFFFB27D) else Panel, RoundedCornerShape(8.dp))
                        .padding(10.dp),
                )
                driver.instructionsMd?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it.trim(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(18.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (latest != null) {
                        val working = progress[manager.progressKey(driver.id, latest)]
                        val state = when {
                            working != null -> EntryState.Working(working)
                            kept.isEmpty() -> EntryState.Missing
                            kept.none { it.key == latest.key } -> EntryState.Outdated
                            else -> EntryState.Current
                        }
                        StatusAction(state, drivers = true, compact = false, onAction = {
                            if (state == EntryState.Missing || state == EntryState.Outdated) manager.download(driver, latest)
                        }, modifier = Modifier.focusRequester(first))
                    }
                    if (kept.isNotEmpty()) {
                        OutlinedButton(onClick = {
                            if (manager.folderIntents(driver.id).none(start)) {
                                Toast.makeText(context, R.string.driver_no_files_app, Toast.LENGTH_SHORT).show()
                            }
                        }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.section_open_folder), color = Color.White) }
                        newest?.let { entry ->
                            OutlinedButton(onClick = { start(manager.shareIntent(entry)) }, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.section_share), color = Color.White)
                            }
                        }
                    }
                }
                DriverVersions(driver, manager, kept, progress, errors)
            }
        }
    }
}

/**
 * Every version of a driver, newest first. Any of them can be downloaded and they stay side by
 * side in the driver's folder, since an older one sometimes runs a given game better.
 */
@Composable
private fun DriverVersions(
    driver: Driver,
    manager: DriverManager,
    kept: List<KeptDriver>,
    progress: Map<String, Float>,
    errors: Map<String, DriverError>,
) {
    Spacer(Modifier.height(22.dp))
    Text(stringResource(R.string.driver_versions), style = MaterialTheme.typography.titleMedium, color = Color.White)
    Text(stringResource(R.string.driver_versions_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(8.dp))
    driver.versions.forEachIndexed { index, v ->
        val have = kept.firstOrNull { it.key == v.key }
        val key = manager.progressKey(driver.id, v)
        val working = progress[key]
        val error = errors[key]
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .background(Panel, RoundedCornerShape(LocalPalette.current.corner))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(v.tag, style = MaterialTheme.typography.titleSmall, color = Color.White)
                    if (index == 0) Tag(stringResource(R.string.driver_latest), Accent)
                    if (have != null) Tag(stringResource(R.string.section_downloaded), LocalPalette.current.secondary)
                }
                Text(
                    listOf(shortDate(v.release.publishedAt), formatSize(v.release.asset.size), have?.fileName ?: v.release.asset.name)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (driver.forks.size > 1) {
                    Text(v.repo, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (error != null) {
                    Text(stringResource(driverErrorText(error)), style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF8A80))
                }
                if (working != null) LinearProgressIndicator(progress = { working }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
            Spacer(Modifier.width(10.dp))
            val shape = if (LocalPalette.current.corner == 0.dp) RectangleShape else RoundedCornerShape(50)
            when {
                working != null -> OutlinedButton(onClick = { manager.cancel(driver.id, v) }, shape = shape, modifier = Modifier.focusRing(shape)) {
                    Text("${(working * 100).toInt()} %", color = Color.White, maxLines = 1)
                }
                have != null -> OutlinedButton(onClick = { manager.delete(driver.id, v.key) }, shape = shape, modifier = Modifier.focusRing(shape)) {
                    Text(stringResource(R.string.section_delete), color = Color.White, maxLines = 1)
                }
                else -> Button(
                    onClick = { manager.download(driver, v) },
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = LocalPalette.current.onAccent),
                    modifier = Modifier.focusRing(shape),
                ) { Text(stringResource(R.string.driver_download), maxLines = 1) }
            }
        }
    }
}

private fun driverErrorText(error: DriverError): Int = when (error) {
    DriverError.NETWORK -> R.string.driver_error_network
    DriverError.HASH -> R.string.driver_error_hash
    DriverError.STORAGE -> R.string.driver_error_storage
    DriverError.PERMISSION -> R.string.driver_error_permission
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = Night,
        modifier = Modifier.padding(start = 8.dp).background(color, RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(170.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = Color.White)
    }
}

/** Gives [requester] focus once its element is laid out: lazy lists and dialogs take a few frames. */
private suspend fun focusWhenReady(requester: FocusRequester) {
    repeat(20) {
        withFrameNanos { }
        if (runCatching { requester.requestFocus() }.isSuccess) return
    }
}
