package io.github.kalasyan.recompa.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.ui.theme.LocalPalette
import io.github.kalasyan.recompa.ui.theme.Night

/** Corners of covers, which follow the style: rounded, or square in the flat ones. */
val CoverShape: Shape
    @Composable @ReadOnlyComposable get() = RoundedCornerShape(LocalPalette.current.corner)

/** Translucent background for text that sits on top of art. */
val Panel: Color
    @Composable @ReadOnlyComposable get() = Night.copy(alpha = 0.72f)

/**
 * A thick white ring while this element, or the control inside it, has focus, so the gamepad
 * cursor is easy to follow. Material's own focus overlay is too subtle on a TV-like screen.
 */
fun Modifier.focusRing(shape: Shape = RoundedCornerShape(50)): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    onFocusChanged { focused = it.hasFocus }
        .then(if (focused) Modifier.border(3.dp, Color.White, shape) else Modifier)
}

/**
 * For tabs and chips in a row that scrolls: scrolls the row so this one shows, with a little
 * room on each side, when the gamepad focuses it or when it becomes the [picked] one (the
 * shoulder buttons change the section without moving focus).
 */
fun Modifier.keepInView(picked: Boolean): Modifier = composed {
    val reveal = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val margin = with(LocalDensity.current) { 24.dp.toPx() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    suspend fun show() =
        if (size == IntSize.Zero) reveal.bringIntoView()
        else reveal.bringIntoView(Rect(-margin, 0f, size.width + margin, size.height.toFloat()))
    // A frame later, once the row has laid out the newly picked tab at its new width.
    if (picked) LaunchedEffect(Unit) {
        withFrameNanos { }
        show()
    }
    bringIntoViewRequester(reveal)
        .onSizeChanged { size = it }
        .onFocusChanged { if (it.isFocused) scope.launch { show() } }
}

/**
 * The first of [urls] that loads: when one fails (a CDN down, a deleted image), the next is
 * tried. Hosts that can't be reached right now go last (see [ArtHosts]). Nothing is drawn while
 * none has loaded.
 */
@Composable
fun FallbackImage(
    urls: List<String>,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
    onLoaded: (Boolean) -> Unit = {},
) {
    val loader = SingletonImageLoader.get(LocalPlatformContext.current)
    val ordered = ArtHosts.order(urls, loader)
    var index by remember(ordered) { mutableStateOf(0) }
    val url = ordered.getOrNull(index) ?: return
    AsyncImage(
        model = url,
        contentDescription = contentDescription,
        contentScale = contentScale,
        alignment = alignment,
        onSuccess = {
            if (it.result.dataSource == DataSource.NETWORK) ArtHosts.reachable(url)
            onLoaded(true)
        },
        onError = { ArtHosts.report(url, it.result.throwable); onLoaded(false); index++ },
        modifier = modifier,
    )
}

/** Vertical 2:3 cover. Until the art loads, or when the catalog has none, a generated one. */
@Composable
fun PortCover(port: Port, modifier: Modifier = Modifier) {
    // A collection with no cover of its own shows its games' covers.
    if (port.isCollection && port.art?.cover == null && port.games.any { it.cover != null }) {
        CollectionMosaic(port, modifier)
        return
    }
    val covers = port.art?.covers.orEmpty()
    var loaded by remember(covers) { mutableStateOf(false) }
    Box(modifier.aspectRatio(2f / 3f).clip(CoverShape).background(platformBrush(port.originalPlatform))) {
        if (!loaded) GeneratedCover(port)
        FallbackImage(
            covers,
            contentDescription = port.game,
            onLoaded = { loaded = it },
            modifier = Modifier.matchParentSize(),
        )
    }
}

@Composable
private fun BoxScope.GeneratedCover(port: Port) {
    // An app the player added: only its own icon, big; its name is under the tile.
    val icon = port.art?.icon
    if (port.isExternal && icon != null) {
        AsyncImage(
            model = icon,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.align(Alignment.Center).fillMaxSize(0.6f),
        )
        return
    }
    Text(
        port.game.take(1).uppercase(),
        style = TextStyle(fontSize = 160.sp, fontWeight = MaterialTheme.typography.displaySmall.fontWeight),
        color = Color.White.copy(alpha = 0.08f),
        modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp),
    )
    Column(Modifier.align(Alignment.BottomStart).padding(12.dp)) {
        Text(
            platformName(port.originalPlatform).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.7f),
        )
        Text(
            port.game,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Full-bleed background for [port]: its hero art over its blurred cover, faded into the
 * screen colour so text on top stays readable. The cover is already loaded for the grid, so
 * it shows at once while the hero (a big image) downloads, and stays if the hero fails.
 */
@Composable
fun PortBackdrop(port: Port?, modifier: Modifier = Modifier) {
    Box(modifier.background(Night)) {
        Crossfade(targetState = port, animationSpec = tween(450), label = "backdrop") { shown ->
            Box(Modifier.fillMaxSize()) {
                if (shown != null) {
                    Box(Modifier.matchParentSize().alpha(0.35f).background(platformBrush(shown.originalPlatform)))
                    FallbackImage(
                        shown.art?.covers.orEmpty(),
                        modifier = Modifier.matchParentSize().blur(32.dp).alpha(0.45f),
                    )
                    FallbackImage(
                        shown.art?.backdrops.orEmpty(),
                        alignment = Alignment.TopCenter,
                        modifier = Modifier.matchParentSize().alpha(0.75f),
                    )
                }
            }
        }
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(0f to Night.copy(alpha = 0.25f), 0.45f to Night.copy(alpha = 0.55f), 0.8f to Night),
            ),
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.horizontalGradient(0f to Night.copy(alpha = 0.85f), 0.6f to Color.Transparent),
            ),
        )
    }
}

/** The game's logo when the catalog has one, its name otherwise. */
@Composable
fun PortTitle(port: Port, logoHeight: Dp, style: TextStyle, modifier: Modifier = Modifier) {
    var failed by remember(port.art?.logo) { mutableStateOf(false) }
    val logo = port.art?.logo
    if (logo != null && !failed) {
        AsyncImage(
            model = logo,
            contentDescription = port.name,
            contentScale = ContentScale.Fit,
            alignment = Alignment.CenterStart,
            onError = { failed = true },
            modifier = modifier.height(logoHeight),
        )
    } else {
        Text(port.name, style = style, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier)
    }
}

/**
 * Lets the D-pad and the stick keep scrolling a scrollable page when there is nothing else to
 * focus in that direction: up and down move focus while they can, and scroll otherwise.
 */
fun Modifier.dpadScroll(state: ScrollState): Modifier = composed {
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 160.dp.toPx() }
    onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionUp -> FocusDirection.Up
            else -> return@onPreviewKeyEvent false
        }
        if (event.type == KeyEventType.KeyDown && !focusManager.moveFocus(direction)) {
            scope.launch { state.animateScrollBy(if (direction == FocusDirection.Down) step else -step) }
        }
        true
    }
}

/** Small rounded label, for platform, type and status. */
@Composable
fun Pill(text: String, modifier: Modifier = Modifier, color: Color = Color.White.copy(alpha = 0.12f), textColor: Color = Color.White) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = textColor,
        maxLines = 1,
        modifier = modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

/** Platform names from the catalog, by id; see [platformName]. */
val LocalPlatformNames = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

/** RomM slugs of each platform, by id (catalog platforms[].romm). */
val LocalPlatformRomm = staticCompositionLocalOf<Map<String, List<String>>> { emptyMap() }

/**
 * The name of a platform: the catalog's, so one added or renamed later shows as it should,
 * then the app's own (for catalogs cached before names were published), then the id itself.
 */
@Composable
fun platformName(code: String): String = when (code) {
    "other" -> stringResource(R.string.platform_other)
    else -> LocalPlatformNames.current[code] ?: PLATFORMS[code] ?: code.uppercase()
}

/** A genre's name (ids from Genres.ALL); a genre newer than the app shows its id. */
@Composable
fun genreName(id: String): String = when (id) {
    "action" -> stringResource(R.string.genre_action)
    "adventure" -> stringResource(R.string.genre_adventure)
    "platform" -> stringResource(R.string.genre_platform)
    "shooter" -> stringResource(R.string.genre_shooter)
    "rpg" -> stringResource(R.string.genre_rpg)
    "fighting" -> stringResource(R.string.genre_fighting)
    "racing" -> stringResource(R.string.genre_racing)
    "sports" -> stringResource(R.string.genre_sports)
    "strategy" -> stringResource(R.string.genre_strategy)
    "simulation" -> stringResource(R.string.genre_simulation)
    "puzzle" -> stringResource(R.string.genre_puzzle)
    "horror" -> stringResource(R.string.genre_horror)
    "arcade" -> stringResource(R.string.genre_arcade)
    "music" -> stringResource(R.string.genre_music)
    else -> id.replaceFirstChar { it.uppercase() }
}

@Composable
fun typeName(port: Port): String =
    when {
        port.isPortBuilder -> stringResource(R.string.type_port_builder)
        port.isUtility -> stringResource(R.string.type_utility)
        else -> typeName(port.type)
    }

@Composable
fun typeName(type: String): String = when (type) {
    "recomp" -> stringResource(R.string.type_recomp)
    "decomp" -> stringResource(R.string.type_decomp)
    "emulator" -> stringResource(R.string.type_emulator)
    Port.EMULATOR_APP -> stringResource(R.string.type_emulator_app)
    else -> stringResource(R.string.type_source_port)
}

/** The platform of a port; for an emulator, the systems it emulates. */
@Composable
fun platformLabel(port: Port): String =
    if (port.isEmulator && port.systems.isNotEmpty()) {
        port.systems.take(3).map { platformName(it) }.joinToString(", ") + if (port.systems.size > 3) "…" else ""
    } else {
        port.platforms.take(3).map { platformName(it) }.joinToString(", ") + if (port.platforms.size > 3) "…" else ""
    }

private val PLATFORMS = mapOf(
    "n64" to "Nintendo 64",
    "gamecube" to "GameCube",
    "wii" to "Wii",
    "wiiu" to "Wii U",
    "ds" to "Nintendo DS",
    "switch" to "Switch",
    "snes" to "Super Nintendo",
    "genesis" to "Mega Drive",
    "nes" to "NES",
    "gb" to "Game Boy",
    "gbc" to "Game Boy Color",
    "gba" to "Game Boy Advance",
    "32x" to "32X",
    "amiga" to "Amiga",
    "ps1" to "PlayStation",
    "ps2" to "PlayStation 2",
    "ps3" to "PlayStation 3",
    "psp" to "PSP",
    "xbox" to "Xbox",
    "xbox360" to "Xbox 360",
    "pc" to "PC",
    "android" to "Android",
)

/** A colour pair per platform family, for generated covers and empty backdrops. */
fun platformBrush(code: String): Brush {
    val (top, bottom) = when (code) {
        "n64" -> Color(0xFF2E7D32) to Color(0xFF0D2B4E)
        "gamecube", "wii", "wiiu" -> Color(0xFF5E35B1) to Color(0xFF1A1440)
        "nes", "snes", "gb", "gbc", "ds", "gba", "switch" -> Color(0xFFC62828) to Color(0xFF3A0D16)
        "genesis", "32x" -> Color(0xFF1565C0) to Color(0xFF0A1A3A)
        "ps1", "ps2", "ps3", "psp" -> Color(0xFF37474F) to Color(0xFF0E1620)
        "xbox", "xbox360" -> Color(0xFF558B2F) to Color(0xFF13240C)
        "android" -> Color(0xFF34465C) to Color(0xFF0D141E)
        else -> Color(0xFF8D4A2B) to Color(0xFF221109)
    }
    return Brush.linearGradient(listOf(top, bottom))
}
