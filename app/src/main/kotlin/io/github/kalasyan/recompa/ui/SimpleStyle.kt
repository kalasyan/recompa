package io.github.kalasyan.recompa.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night

private val SimpleShape = RoundedCornerShape(10.dp)

/**
 * Simple: a plain dark screen, one big row of square tiles with the focused game's name above
 * it, and a row of round buttons under it (all games, search, suggest, settings, menu). No art
 * in the background: the covers are the only colour.
 */
@Composable
internal fun SimpleLibrary(ui: LibraryUi) {
    val selected = ui.selected
    val portrait = isPortrait()
    var showAll by rememberSaveable { mutableStateOf(false) }
    if (showAll) {
        BackHandler { showAll = false }
        ConsoleGrid(ui, portrait, onClose = { showAll = false })
        return
    }
    val listState = rememberLazyListState()
    val barFocus = remember { FocusRequester() }
    val density = LocalDensity.current
    val anchor: (Int) -> Int = { viewport -> (viewport * 0.3f - with(density) { 40.dp.toPx() }).toInt().coerceAtLeast(0) }
    FocusSelectedOnChange(ui, portrait) { listState.scrollToItem(it, -anchor(listState.layoutInfo.viewportSize.width)) }
    LaunchedEffect(ui.selectedIndex) {
        if (ui.selectedIndex >= 0) listState.animateScrollToItem(ui.selectedIndex, -anchor(listState.layoutInfo.viewportSize.width))
    }
    val tile = if (portrait) 168.dp else 150.dp

    Column(Modifier.fillMaxSize().background(Night).windowInsetsPadding(WindowInsets.safeDrawing)) {
        // In portrait the sections get a line of their own under the buttons.
        val tabs: @Composable (Modifier) -> Unit = { modifier ->
            Row(modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                ui.filters.forEach { f -> ConsoleSection(stringResource(f.label), f == ui.filter) { ui.onFilter(f) } }
            }
        }
        if (portrait) {
            HeaderLine(Modifier.fillMaxWidth().padding(start = 8.dp, end = 4.dp, top = 6.dp), name = { HubButton(ui.onHub, tint = Color.White) },
                actions = { LibraryActions(ui, compact = true) })
            tabs(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        } else {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                HubButton(ui.onHub, tint = Color.White)
                Spacer(Modifier.width(8.dp))
                tabs(Modifier.weight(1f))
                LibraryActions(ui, compact = true)
            }
        }
        ConsolePlatformBar(ui, onShowAll = {}, modifier = Modifier.padding(start = 40.dp, end = 20.dp, top = 4.dp), focus = barFocus)
        ui.searchBar(Modifier.padding(horizontal = 40.dp, vertical = 4.dp).fillMaxWidth(if (portrait) 1f else 0.5f))
        Spacer(Modifier.weight(1f))
        if (ui.items.isEmpty()) {
            ui.emptyState(Modifier.weight(2f))
        } else {
            // The focused game's name, above the row, in the accent colour.
            Text(
                selected?.port?.name.orEmpty(),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = Accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 40.dp, end = 40.dp, bottom = 8.dp),
            )
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(start = 40.dp, end = 600.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.height(tile + 16.dp).upGoesTo(barFocus),
            ) {
                itemsIndexed(ui.items, key = { _, it -> it.port.id }) { _, item ->
                    SimpleTile(
                        item,
                        badge = ui.badge(item),
                        side = tile,
                        onClick = { ui.onOpen(item) },
                        onFocused = { ui.onSelect(item) },
                        focusRequester = ui.focusTarget.takeIf { item == selected },
                    )
                }
            }
            if (selected != null) {
                Text(
                    portFacts(selected),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White.copy(alpha = 0.6f),
                    maxLines = 1,
                    modifier = Modifier.padding(start = 40.dp, top = 6.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        // The round buttons, like the shortcuts of a console's home screen.
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
        ) {
            SimpleRound(Icons.Filled.Menu, stringResource(R.string.console_all_games, ui.items.size)) { showAll = true }
            SimpleRound(Icons.Filled.Search, stringResource(R.string.search), onClick = ui.onSearch)
            SimpleRound(Icons.Filled.Add, stringResource(R.string.suggest_title), onClick = ui.onSuggest)
            SimpleRound(Icons.Filled.Settings, stringResource(R.string.settings_title), onClick = ui.onSettings)
            SimpleRound(HubIcon, stringResource(R.string.hub_title), onClick = ui.onHub)
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(1.dp).background(Color.White.copy(alpha = 0.18f)))
        Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ButtonHint("A", stringResource(R.string.hint_open))
            ButtonHint("L1/R1", stringResource(R.string.hint_filter))
            ButtonHint("L2/R2", stringResource(R.string.hint_platform))
            ButtonHint("START", stringResource(R.string.hint_hub))
        }
    }
}

/** A big square tile with a bright double ring when focused. */
@Composable
private fun SimpleTile(
    item: PortItem,
    badge: Pair<String, Color>?,
    side: Dp,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    focusRequester: FocusRequester?,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focused) { if (focused) onFocused() }
    Box(
        Modifier
            .size(side)
            .then(if (focused) Modifier.border(4.dp, Accent, SimpleShape).padding(5.dp).border(2.dp, Color.White, RoundedCornerShape(6.dp)) else Modifier)
            .clip(if (focused) RoundedCornerShape(6.dp) else SimpleShape)
            .background(platformBrush(item.port.originalPlatform))
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .focusable(interactionSource = interaction),
    ) {
        Text(item.port.name, style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f), maxLines = 3,
            modifier = Modifier.align(Alignment.Center).padding(8.dp))
        FallbackImage(item.port.art?.covers.orEmpty(), alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
        if (badge != null) CornerBadge(badge.first, badge.second, Modifier.align(Alignment.BottomStart).padding(6.dp))
    }
}

/** A round shortcut button; its name shows under it while it has the focus. */
@Composable
private fun SimpleRound(icon: ImageVector, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(76.dp)) {
        Box(
            Modifier
                .size(46.dp)
                .then(if (focused) Modifier.border(3.dp, Accent, CircleShape) else Modifier)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (focused) 0.22f else 0.1f))
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = Color.White)
        }
        Text(
            if (focused) label else "",
            style = MaterialTheme.typography.labelSmall,
            color = Accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
