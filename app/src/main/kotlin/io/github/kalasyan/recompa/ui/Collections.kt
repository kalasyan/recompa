package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.background
import kotlin.math.tan
import kotlin.math.roundToInt
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.DeviceReport
import io.github.kalasyan.recompa.core.catalog.Game
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night

/*
 * Collections: one APK that plays several games. The collection has one page (install,
 * update and open as any port) with a card per game; each game's own page, when it has
 * one, offers the collection as one more way to play it.
 */

/** The catalog's ports as the library shows them (localized, with live reports). */
@Composable
internal fun rememberCatalogPorts(): List<Port> {
    val catalog: CatalogViewModel = viewModel()
    val state by catalog.state.collectAsStateWithLifecycle()
    val items = (state as? CatalogState.Ready)?.items.orEmpty()
    return remember(items) { items.map { it.port } }
}

/** The collections (with the game) that have [page]'s game. */
@Composable
internal fun collectionsOf(page: Port): List<Pair<Port, Game>> {
    val ports = rememberCatalogPorts()
    return remember(page, ports) {
        page.collections.mapNotNull { link ->
            val collection = ports.firstOrNull { it.id == link.id } ?: return@mapNotNull null
            collection.game(link.game)?.let { collection to it }
        }
    }
}

/** Opens another port's page (a collection from its game's page, or the other way). */
internal fun openPort(id: String) = DeepLinks.open(id)

/** Good (perfect or playable) and broken reports in [rows]. */
private fun goodAndBroken(rows: List<DeviceReport>): Pair<Int, Int> =
    rows.sumOf { it.great + it.playable } to rows.sumOf { it.broken }

/** The files of [game] for the files wizard, with ids that don't clash with another game's. */
internal fun gameAssets(game: Game) = game.assets.map { it.copy(id = "${game.id}-${it.id}") }

/**
 * «Games included»: a card per game of the collection with its cover, name, platform (when
 * not the collection's), the files it asks for and how players rate it. A card opens the
 * files wizard for that game; its own page, when it has one, is a button away.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CollectionGamesSection(port: Port) {
    var open by rememberSaveable(port.id) { mutableStateOf<String?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        port.games.forEach { game -> GameCard(port, game, onOpen = { open = game.id }) }
    }
    port.game(open)?.let { game -> GameFilesDialog(port, game) { open = null } }
}

@Composable
private fun GameCard(port: Port, game: Game, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .widthIn(min = 260.dp, max = 420.dp)
            .focusRing(shape)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(onClickLabel = stringResource(R.string.game_files_open, game.name), onClick = onOpen)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GameCover(game, port, Modifier.width(72.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(game.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val platform = game.originalPlatform?.takeIf { it != port.originalPlatform }
            if (platform != null || game.dualScreen == true) {
                Text(
                    listOfNotNull(platform?.let { platformName(it) },
                        if (game.dualScreen == true) stringResource(R.string.dual_screen) else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            gameFilesLines(game).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            val (good, broken) = goodAndBroken(game.reports)
            Text(
                if (good + broken == 0) stringResource(R.string.game_no_reports) else stringResource(R.string.game_reports, good, broken),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** What [game] asks for: «Files: …» and «Optional: …», or «Ready» when it needs nothing. */
@Composable
internal fun gameFilesLines(game: Game): List<String> {
    val needed = game.requiredAssets.map { it.label }
    val optional = game.assets.filter { it.optional }.map { it.label }
    return buildList {
        if (needed.isNotEmpty()) add(stringResource(R.string.game_files_needed, needed.joinToString(" · ")))
        if (optional.isNotEmpty()) add(stringResource(R.string.game_files_optional, optional.joinToString(" · ")))
        if (isEmpty()) add(stringResource(R.string.game_ready))
    }
}

/** A game's 2:3 cover, or its name over the collection's platform colours. */
@Composable
internal fun GameCover(game: Game, port: Port, modifier: Modifier = Modifier) {
    Box(
        modifier.aspectRatio(2f / 3f).clip(CoverShape)
            .background(platformBrush(game.originalPlatform ?: port.originalPlatform)),
    ) {
        Text(
            game.name,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
        )
        FallbackImage(listOfNotNull(game.cover), contentDescription = game.name, modifier = Modifier.matchParentSize())
    }
}

/**
 * A collection's cover when it has none of its own: its first four games' covers in slanted
 * strips, cut by parallel diagonals (bottom-left to top-right) with a thin gap between them.
 * Each strip shows its game's cover cropped around its centre.
 */
@Composable
internal fun CollectionMosaic(port: Port, modifier: Modifier = Modifier) {
    val games = port.games.take(4)
    val gap = with(LocalDensity.current) { 1.dp.toPx() } // 2dp between strips, 1dp each side
    val density = LocalDensity.current
    BoxWithConstraints(
        modifier.aspectRatio(2f / 3f).clip(CoverShape).background(platformBrush(port.originalPlatform)),
    ) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val n = games.size
        if (n == 0 || w <= 0f || h <= 0f) return@BoxWithConstraints
        val dx = h * tan(Math.toRadians(MOSAIC_SLANT_DEGREES)).toFloat()
        // The x of cut k (1..n-1) at height y; the first and last strips reach the edges.
        fun cut(k: Int, y: Float): Float = w * k / n + dx * (0.5f - y / h)
        games.forEachIndexed { i, game ->
            fun left(y: Float) = if (i == 0) -1f else cut(i, y) + gap
            fun right(y: Float) = if (i == n - 1) w + 1f else cut(i + 1, y) - gap
            val shape = GenericShape { _, _ ->
                moveTo(left(0f), 0f)
                lineTo(right(0f), 0f)
                lineTo(right(h), h)
                lineTo(left(h), h)
                close()
            }
            // The cover fills the strip's bounding box, centred on it.
            val x0 = left(h).coerceAtLeast(0f)
            val x1 = right(0f).coerceAtMost(w)
            Box(Modifier.matchParentSize().clip(shape)) {
                FallbackImage(
                    listOfNotNull(game.cover),
                    contentDescription = game.name,
                    modifier = Modifier
                        .offset { IntOffset(x0.roundToInt(), 0) }
                        .width(with(density) { (x1 - x0).toDp() })
                        .fillMaxHeight(),
                )
            }
        }
    }
}

/** How far the mosaic's cuts lean from the vertical. */
private const val MOSAIC_SLANT_DEGREES = 17.0

/** The files wizard for one game of the collection, with the collection's own files first. */
@Composable
private fun GameFilesDialog(port: Port, game: Game, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.game_files_open, game.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val assets = port.assets + gameAssets(game)
                if (assets.isEmpty()) Text(stringResource(R.string.game_ready))
                else AssetWizard(port, assets)
                game.knownIssues.forEach { issue ->
                    Text("⚠ " + issue.text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                game.port?.let { page ->
                    OutlinedButton(onClick = { onDismiss(); openPort(page) }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.game_page_open))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) { Text(stringResource(R.string.back)) }
        },
    )
}

/**
 * On a game's own page: the collections that play it, as one more way to play it. Each opens
 * the collection; an installed one says so. A page with no version of its own shows only these.
 */
@Composable
internal fun CollectionEntries(page: Port) {
    val collections = collectionsOf(page)
    if (collections.isEmpty()) {
        if (page.forks.isEmpty()) Text(stringResource(R.string.collection_only), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val manager = rememberInstallManager()
    val revision by manager.revision.collectAsStateWithLifecycle()
    Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            if (page.forks.isEmpty()) stringResource(R.string.collection_only) else stringResource(R.string.collection_entry_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        collections.forEach { (collection, _) ->
            val installed = remember(collection, revision) { manager.status(collection).installed }
            val shape = RoundedCornerShape(12.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .focusRing(shape)
                    .clip(shape)
                    .background(Color.White.copy(alpha = 0.05f))
                    .clickable(onClickLabel = stringResource(R.string.collection_open)) { openPort(collection.id) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.collection_entry, collection.name), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.collection_chip, collection.games.size) + " · " + stringResource(R.string.collection_open) + " ›",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (installed) {
                    Pill(stringResource(R.string.collection_installed_with, collection.name),
                        color = MaterialTheme.colorScheme.secondary, textColor = Night)
                }
            }
        }
    }
}

/** On a game's own page, under its reports: how its game runs in each collection that has it. */
@Composable
internal fun CollectionReports(page: Port) {
    collectionsOf(page).forEach { (collection, game) ->
        val (good, broken) = goodAndBroken(game.reports)
        if (good + broken > 0) {
            Text(
                stringResource(R.string.collection_reports, collection.name, good, broken),
                style = MaterialTheme.typography.bodySmall,
                color = Accent,
                modifier = Modifier.clickable { openPort(collection.id) }.padding(vertical = 2.dp),
            )
        }
    }
}
