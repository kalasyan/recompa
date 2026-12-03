package io.github.kalasyan.recompa.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night

private val GalleryShape = RoundedCornerShape(6.dp)

/**
 * Gallery: the selected game's art and name across the top, and under them rows of wide tiles,
 * one row per platform (or by letter within one platform). The D-pad goes along a row and
 * between rows, so a long list is never one endless line.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GalleryLibrary(ui: LibraryUi) {
    val selected = ui.selected
    val portrait = isPortrait()
    var showAll by rememberSaveable { mutableStateOf(false) }
    if (showAll) {
        BackHandler { showAll = false }
        ConsoleGrid(ui, portrait, onClose = { showAll = false })
        return
    }
    // Rows: by platform when showing every platform, by first letter within one.
    val rows = remember(ui.items, ui.platform) {
        if (ui.platform == null) {
            ui.items.flatMap { item -> item.port.platforms.map { it to item } }
                .groupBy({ it.first }, { it.second }).map { (p, list) -> p to list }
        } else {
            ui.items.groupBy { (it.port.sortName ?: it.port.game).firstOrNull()?.uppercaseChar()?.takeIf(Char::isLetter) ?: '#' }
                .map { (letter, list) -> letter.toString() to list }
        }
    }
    val columnState = rememberLazyListState()
    val barFocus = remember { FocusRequester() }
    val selectedRow = rows.indexOfFirst { (_, list) -> list.any { it.port.id == selected?.port?.id } }
    FocusSelectedOnChange(ui, portrait) { if (selectedRow >= 0) columnState.scrollToItem(selectedRow) }
    LaunchedEffect(selectedRow) { if (selectedRow >= 0) columnState.animateScrollToItem(selectedRow) }

    Box(Modifier.fillMaxSize().background(Night)) {
        ConsoleBackdrop(selected?.port)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 0.6f to Night.copy(alpha = 0.92f))))
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            // In portrait the sections get a line of their own under the buttons.
        val tabs: @Composable (Modifier) -> Unit = { modifier ->
            Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                ui.filters.forEach { f -> GalleryTab(stringResource(f.label), f == ui.filter) { ui.onFilter(f) } }
            }
        }
        if (portrait) {
            HeaderLine(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 6.dp), name = { HubButton(ui.onHub, shape = GalleryShape) },
                actions = { LibraryActions(ui, compact = true) })
            tabs(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                HubButton(ui.onHub, shape = GalleryShape)
                Spacer(Modifier.width(8.dp))
                tabs(Modifier.weight(1f))
                LibraryActions(ui, compact = true)
            }
        }
            ui.searchBar(Modifier.padding(horizontal = 28.dp, vertical = 4.dp).fillMaxWidth(if (portrait) 1f else 0.5f))
            // The selected game, over its own art.
            if (selected != null && !ui.secondShowing) {
                Column(Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp).height(if (portrait) 150.dp else 112.dp)) {
                    PortTitle(selected.port, logoHeight = 50.dp, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.fillMaxWidth(if (portrait) 1f else 0.45f))
                    Spacer(Modifier.height(4.dp))
                    Text(portFacts(selected), style = MaterialTheme.typography.titleSmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
                    if (portrait) {
                        selected.port.description?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Row(Modifier.padding(start = 20.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                ConsolePlatformBar(ui, onShowAll = {}, modifier = Modifier.weight(1f, fill = false), focus = barFocus)
                Spacer(Modifier.width(16.dp))
                ConsoleGhost(stringResource(R.string.console_all_games, ui.items.size)) { showAll = true }
            }
            if (ui.items.isEmpty()) {
                ui.emptyState(Modifier.weight(1f))
                return@Column
            }
            LazyColumn(
                state = columnState,
                contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                itemsIndexed(rows, key = { _, (key, _) -> key }) { rowIndex, (key, list) ->
                    Column(if (rowIndex == 0) Modifier.upGoesTo(barFocus) else Modifier) {
                        Row(Modifier.padding(start = 32.dp, bottom = 6.dp), verticalAlignment = Alignment.Bottom) {
                            Text(
                                if (ui.platform == null) platformName(key) else key,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = Color.White,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("${list.size}", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.55f))
                        }
                        val rowState = rememberLazyListState()
                        val inRow = list.indexOfFirst { it.port.id == selected?.port?.id }
                        LaunchedEffect(inRow) { if (inRow >= 0) rowState.animateScrollToItem((inRow - 1).coerceAtLeast(0)) }
                        LazyRow(
                            state = rowState,
                            contentPadding = PaddingValues(start = 32.dp, end = 120.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(list, key = { it.port.id }) { item ->
                                GalleryTile(
                                    item,
                                    badge = ui.badge(item),
                                    width = if (portrait) 180.dp else 200.dp,
                                    onClick = { ui.onOpen(item) },
                                    onFocused = { ui.onSelect(item) },
                                    focusRequester = ui.focusTarget.takeIf { item == selected },
                                )
                            }
                        }
                    }
                }
            }
            FlowRow(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ButtonHint("A", stringResource(R.string.hint_open))
                ButtonHint("L1/R1", stringResource(R.string.hint_filter))
                ButtonHint("L2/R2", stringResource(R.string.hint_platform))
                ButtonHint("START", stringResource(R.string.hint_hub))
            }
        }
    }
}

/** A tab of the top bar: a word with a coloured bar under it when current. */
@Composable
internal fun GalleryTab(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(
        Modifier
            .keepInView(selected)
            .clip(GalleryShape)
            .background(if (focused) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium),
            color = if (selected || focused) Color.White else Color.White.copy(alpha = 0.6f),
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.width(24.dp).height(3.dp).background(if (selected) Accent else Color.Transparent, RoundedCornerShape(2.dp)))
    }
}

/** A wide tile: the game's wide art (else its cover), its name under it on focus. */
@Composable
private fun GalleryTile(
    item: PortItem,
    badge: Pair<String, Color>?,
    width: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    focusRequester: FocusRequester?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    val scale by animateFloatAsState(if (focused) 1.06f else 1f, tween(140), label = "galleryTile")
    Column(Modifier.width(width)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(GalleryShape)
                .background(platformBrush(item.port.originalPlatform))
                .then(if (focused) Modifier.border(3.dp, Color.White, GalleryShape) else Modifier)
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick)
                .focusable(interactionSource = interaction),
        ) {
            Text(item.port.name, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f), maxLines = 2,
                modifier = Modifier.align(Alignment.Center).padding(8.dp))
            FallbackImage(item.port.art?.backdrops.orEmpty() + item.port.art?.covers.orEmpty(), modifier = Modifier.matchParentSize())
            if (badge != null) CornerBadge(badge.first, badge.second, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Text(
            item.port.name,
            style = MaterialTheme.typography.labelLarge,
            color = if (focused) Color.White else Color.White.copy(alpha = 0.65f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, start = 2.dp),
        )
    }
}
