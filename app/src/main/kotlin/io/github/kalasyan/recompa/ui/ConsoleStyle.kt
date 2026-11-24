package io.github.kalasyan.recompa.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.aspectRatio
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.ui.theme.Night

internal val TileShape = RoundedCornerShape(16.dp)

/**
 * Console: the selected game's art fills the whole screen behind a single row of square tiles
 * near the top. The focused tile grows and shows its name; under the row go the game's logo,
 * its facts and one big button. Sections run along the top as plain words.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConsoleLibrary(ui: LibraryUi) {
    val selected = ui.selected
    val portrait = isPortrait()
    val listState = rememberLazyListState()
    // Long lists (PC has hundreds) open as a grid of every game, like a console's library.
    var showAll by rememberSaveable { mutableStateOf(false) }
    // Up from the row goes to the platform bar, and from there to the sections and buttons:
    // the focus search alone sent it sideways along the row instead.
    val barFocus = remember { FocusRequester() }
    // The focused game stays about a third into the screen: the row slides under it instead
    // of the focus running to the edges.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val anchor: (Int) -> Int = { viewport -> (viewport * 0.3f - with(density) { 28.dp.toPx() }).toInt().coerceAtLeast(0) }
    FocusSelectedOnChange(ui, portrait, showAll) {
        if (!showAll) listState.scrollToItem(it, -anchor(listState.layoutInfo.viewportSize.width))
    }
    LaunchedEffect(ui.selectedIndex, showAll) {
        if (showAll || ui.selectedIndex < 0) return@LaunchedEffect
        listState.animateScrollToItem(ui.selectedIndex, -anchor(listState.layoutInfo.viewportSize.width))
    }
    if (showAll) {
        BackHandler { showAll = false }
        ConsoleGrid(ui, portrait, onClose = { showAll = false })
        return
    }

    Box(Modifier.fillMaxSize().background(Night)) {
        ConsoleBackdrop(selected?.port)
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Top: the menu button, the sections as words, and the actions on the right.
            val sections: @Composable (Modifier) -> Unit = { modifier ->
                Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    ui.filters.forEach { f -> ConsoleSection(stringResource(f.label), f == ui.filter) { ui.onFilter(f) } }
                }
            }
            if (portrait) {
                HeaderLine(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 6.dp),
                    name = { HubButton(ui.onHub) },
                    actions = { LibraryActions(ui, compact = true) },
                )
                sections(Modifier.fillMaxWidth().padding(horizontal = 12.dp))
            } else {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    HubButton(ui.onHub)
                    Spacer(Modifier.width(8.dp))
                    sections(Modifier.weight(1f))
                    LibraryActions(ui, compact = true)
                }
            }
            ConsolePlatformBar(ui, onShowAll = { showAll = true }, modifier = Modifier.padding(start = 28.dp, end = 20.dp, top = 2.dp), focus = barFocus)
            ui.searchBar(Modifier.padding(horizontal = 28.dp, vertical = 4.dp).fillMaxWidth(if (portrait) 1f else 0.5f))

            if (ui.items.isEmpty()) {
                ui.emptyState(Modifier.weight(1f))
                return@Column
            }
            // The row of games: square tiles, the focused one bigger with its name under it.
            LazyRow(
                state = listState,
                // Room at the end, so the last games can also reach the anchor.
                contentPadding = PaddingValues(start = 28.dp, end = 560.dp, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth().height(if (portrait) 156.dp else 120.dp).upGoesTo(barFocus),
            ) {
                itemsIndexed(ui.items, key = { _, it -> it.port.id }) { _, item ->
                    ConsoleTile(
                        item,
                        badge = ui.badge(item),
                        big = if (portrait) 132.dp else 100.dp,
                        small = if (portrait) 96.dp else 74.dp,
                        onClick = { ui.onOpen(item) },
                        onFocused = { ui.onSelect(item) },
                        focusRequester = ui.focusTarget.takeIf { item == selected },
                    )
                }
            }
            // The focused game, big: logo, facts, one button and a short description.
            if (selected != null && !ui.secondShowing) {
                Crossfade(targetState = selected, animationSpec = tween(250), label = "consoleDetails", modifier = Modifier.weight(1f)) { item ->
                    Column(Modifier.fillMaxSize().padding(horizontal = 36.dp, vertical = 2.dp)) {
                        PortTitle(item.port, logoHeight = if (portrait) 76.dp else 52.dp,
                            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
                            modifier = Modifier.fillMaxWidth(if (portrait) 1f else 0.5f))
                        Spacer(Modifier.height(4.dp))
                        Text(portFacts(item), style = MaterialTheme.typography.titleSmall, color = Color.White.copy(alpha = 0.75f))
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ConsolePill(stringResource(if (ui.isInstalled(item)) R.string.hint_open else R.string.console_see_game)) { ui.onOpen(item) }
                            Spacer(Modifier.width(12.dp))
                            ConsoleGhost(stringResource(R.string.console_all_games, ui.items.size)) { showAll = true }
                            ui.badge(item)?.let { (text, color) ->
                                Spacer(Modifier.width(14.dp))
                                Text(text, style = MaterialTheme.typography.labelLarge, color = color)
                            }
                        }
                        // In landscape the screen is short: the description waits on the game's page.
                        item.port.description?.takeIf { portrait }?.let {
                            Spacer(Modifier.height(16.dp))
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.8f),
                                maxLines = if (portrait) 5 else 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(if (portrait) 1f else 0.48f),
                            )
                        }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ButtonHint("A", stringResource(R.string.hint_open))
                ButtonHint("L1/R1", stringResource(R.string.hint_filter))
                ButtonHint("L2/R2", ui.platform?.let { platformName(it) } ?: stringResource(R.string.hint_platform))
                ButtonHint("START", stringResource(R.string.hint_hub))
            }
        }
    }
}

/**
 * The platform filter, big: it matters as much as the sections. Arrows (or L2/R2) move through
 * the platforms of the current list, with how many games each has; "All games" opens the grid.
 */
@Composable
internal fun ConsolePlatformBar(ui: LibraryUi, onShowAll: () -> Unit, modifier: Modifier = Modifier, focus: FocusRequester? = null) {
    val options = listOf<String?>(null) + ui.platforms.map { it.first }
    val index = options.indexOf(ui.platform).coerceAtLeast(0)
    val step: (Int) -> Unit = { ui.onPlatform(options[(index + it).mod(options.size)]) }
    val count = ui.platform?.let { p -> ui.platforms.firstOrNull { it.first == p }?.second } ?: ui.listCount
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        ConsoleRound("◀", modifier = if (focus != null) Modifier.focusRequester(focus) else Modifier) { step(-1) }
        Spacer(Modifier.width(10.dp))
        Text(
            ui.platform?.let { platformName(it) } ?: stringResource(R.string.list_all_platforms),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "$count",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = Night,
            modifier = Modifier.background(Color.White.copy(alpha = 0.85f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 2.dp),
        )
        Spacer(Modifier.width(10.dp))
        ConsoleRound("▶") { step(1) }
        Spacer(Modifier.width(10.dp))
        Text("L2 / R2", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.55f))
    }
}

/** Every game of the current section and platform in a grid of square tiles. */
@Composable
internal fun ConsoleGrid(ui: LibraryUi, portrait: Boolean, onClose: () -> Unit) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(Unit) {
        gridState.scrollToItem(ui.selectedIndex.coerceAtLeast(0))
        withFrameNanos { }
        runCatching { ui.focusTarget.requestFocus() }
    }
    Box(Modifier.fillMaxSize().background(Night)) {
        ConsoleBackdrop(ui.selected?.port, dim = 0.8f)
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                ConsoleRound("✕", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    ui.filters.forEach { f -> ConsoleSection(stringResource(f.label), f == ui.filter) { ui.onFilter(f) } }
                }
            }
            ConsolePlatformBar(ui, onShowAll = {}, modifier = Modifier.padding(start = 28.dp, end = 20.dp, top = 6.dp))
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(if (portrait) 96.dp else 100.dp),
                contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 14.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                gridItems(ui.items, key = { it.port.id }) { item ->
                    ConsoleGridTile(
                        item,
                        badge = ui.badge(item),
                        onClick = { ui.onOpen(item) },
                        onFocused = { ui.onSelect(item) },
                        focusRequester = ui.focusTarget.takeIf { item == ui.selected },
                    )
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ButtonHint("A", stringResource(R.string.hint_open))
                ButtonHint("B", stringResource(R.string.console_back_to_row))
                ButtonHint("L1/R1", stringResource(R.string.hint_filter))
                ButtonHint("L2/R2", stringResource(R.string.hint_platform))
            }
        }
    }
}

/** A grid tile: square cover with the game's name under it. */
@Composable
internal fun ConsoleGridTile(
    item: PortItem,
    badge: Pair<String, Color>?,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    focusRequester: FocusRequester?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .then(if (focused) Modifier.border(3.dp, Color.White, TileShape) else Modifier)
                .padding(if (focused) 4.dp else 0.dp)
                .clip(if (focused) RoundedCornerShape(12.dp) else TileShape)
                .background(platformBrush(item.port.originalPlatform))
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .focusable(interactionSource = interaction),
        ) {
            Text(item.port.name, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f), maxLines = 3,
                modifier = Modifier.align(Alignment.Center).padding(6.dp))
            FallbackImage(item.port.art?.covers.orEmpty(), alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
            if (badge != null) CornerBadge(badge.first, badge.second, Modifier.align(Alignment.BottomStart).padding(5.dp))
        }
        Text(
            item.port.name,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused) Color.White else Color.White.copy(alpha = 0.7f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** A round icon button, for the platform arrows and closing the grid. */
@Composable
internal fun ConsoleRound(symbol: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Box(
        modifier
            .size(32.dp)
            .clip(RoundedCornerShape(50))
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.14f))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = MaterialTheme.typography.titleSmall, color = if (focused) Night else Color.White)
    }
}

/** A second, quieter button beside the big white one. */
@Composable
internal fun ConsoleGhost(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Text(
        label,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        color = if (focused) Night else Color.White,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (focused) Color.White else Color.White.copy(alpha = 0.16f))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 26.dp, vertical = 10.dp),
    )
}

/** The selected game's wide art over the whole screen, darker where the text goes. */
@Composable
internal fun ConsoleBackdrop(port: Port?, dim: Float = 0f) {
    Crossfade(targetState = port, animationSpec = tween(500), label = "consoleBackdrop") { shown ->
        Box(Modifier.fillMaxSize()) {
            if (shown != null) {
                Box(Modifier.matchParentSize().background(platformBrush(shown.originalPlatform)))
                FallbackImage(shown.art?.backdrops.orEmpty(), alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
            }
        }
    }
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(0f to Night.copy(alpha = 0.7f), 0.25f to Night.copy(alpha = 0.15f), 0.55f to Night.copy(alpha = 0.35f), 1f to Night.copy(alpha = 0.95f)),
        ),
    )
    Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.75f), 0.6f to Color.Transparent)))
    if (dim > 0f) Box(Modifier.fillMaxSize().background(Night.copy(alpha = dim)))
}

/** A section of the top menu: a plain word, bright and bold when it is the current one. */
@Composable
internal fun ConsoleSection(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Text(
        label,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, fontSize = 17.sp),
        color = when {
            selected -> Color.White
            focused -> Color.White.copy(alpha = 0.9f)
            else -> Color.White.copy(alpha = 0.5f)
        },
        maxLines = 1,
        modifier = Modifier
            .keepInView(selected)
            .clip(RoundedCornerShape(50))
            .background(if (focused) Color.White.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** A square game tile: its cover cropped to a square; bigger, ringed and named when focused. */
@Composable
internal fun ConsoleTile(
    item: PortItem,
    badge: Pair<String, Color>?,
    big: androidx.compose.ui.unit.Dp,
    small: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    focusRequester: FocusRequester?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    val side by animateDpAsState(if (focused) big else small, tween(160), label = "tile")
    Column(horizontalAlignment = Alignment.Start, modifier = Modifier.width(side)) {
        Box(
            Modifier
                .size(side)
                .then(if (focused) Modifier.border(3.dp, Color.White, TileShape) else Modifier)
                .padding(if (focused) 4.dp else 0.dp)
                .clip(if (focused) RoundedCornerShape(12.dp) else TileShape)
                .background(platformBrush(item.port.originalPlatform))
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .focusable(interactionSource = interaction),
        ) {
            Text(
                item.port.name,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 3,
                modifier = Modifier.align(Alignment.Center).padding(6.dp),
            )
            FallbackImage(
                item.port.art?.covers.orEmpty(),
                alignment = Alignment.TopCenter,
                modifier = Modifier.matchParentSize(),
            )
            if (badge != null) {
                CornerBadge(badge.first, badge.second, Modifier.align(Alignment.BottomStart).padding(5.dp))
            }
        }
    }
}

/** The one big white button under the focused game. */
@Composable
internal fun ConsolePill(label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Text(
        label,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        color = Night,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.White)
            .then(if (focused) Modifier.border(3.dp, Color.White.copy(alpha = 0.5f), RoundedCornerShape(50)) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 40.dp, vertical = 10.dp),
    )
}

/** Up (D-pad) inside this element moves the focus to [target] instead of searching for it. */
internal fun Modifier.upGoesTo(target: FocusRequester): Modifier = onPreviewKeyEvent { event ->
    if (event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
        event.key == androidx.compose.ui.input.key.Key.DirectionUp
    ) {
        runCatching { target.requestFocus() }.isSuccess
    } else {
        false
    }
}
