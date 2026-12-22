package io.github.kalasyan.recompa.ui

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.data.AppStyle
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.LocalAppStyle
import io.github.kalasyan.recompa.ui.theme.LocalPalette
import io.github.kalasyan.recompa.ui.theme.Night
import io.github.kalasyan.recompa.ui.theme.Playfair
import io.github.kalasyan.recompa.ui.theme.PressStart
import io.github.kalasyan.recompa.ui.theme.Rajdhani
import io.github.kalasyan.recompa.ui.theme.SpaceGrotesk

private val ArcadeCyan = Color(0xFF00FFF0)
private val ArcadePink = Color(0xFFFF2D95)
private val ArcadeYellow = Color(0xFFFFE14D)
private val MosaicTiles = listOf(Color(0xFF5865F2), Color(0xFFFF5A5F), Color(0xFF3DDC97), Color(0xFFFFB020))

/** How the menu and its sections dress in each style: the same layout, its own skin. */
internal class HubSkin(
    val shape: Shape,
    val title: TextStyle,
    val upper: Boolean,
    /** Flat coloured tiles (Mosaic) instead of art behind a veil. */
    val flat: Boolean,
    val focus: Color,
)

@Composable
internal fun hubSkin(): HubSkin {
    val style = LocalAppStyle.current
    val corner = LocalPalette.current.corner
    val type = MaterialTheme.typography
    return when (style) {
        AppStyle.CLASSIC -> HubSkin(RoundedCornerShape(corner + 6.dp), type.headlineMedium, false, false, Color.White)
        AppStyle.SHELVES -> HubSkin(RoundedCornerShape(corner), type.headlineMedium.copy(fontWeight = FontWeight.Black), false, false, Color.White)
        AppStyle.LIST -> HubSkin(RoundedCornerShape(corner), TextStyle(fontFamily = Rajdhani, fontWeight = FontWeight.Bold, fontSize = 30.sp, letterSpacing = 3.sp), true, false, Accent)
        AppStyle.ARCADE -> HubSkin(RectangleShape, TextStyle(fontFamily = PressStart, fontSize = 16.sp, lineHeight = 24.sp, color = ArcadeYellow), true, false, ArcadeCyan)
        AppStyle.MOSAIC -> HubSkin(RectangleShape, TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold, fontSize = 34.sp), false, true, Color.White)
        AppStyle.PANORAMA -> HubSkin(RoundedCornerShape(18.dp), type.headlineMedium.copy(fontWeight = FontWeight.Bold), false, false, Color.White)
        AppStyle.GALLERY -> HubSkin(RoundedCornerShape(6.dp), type.headlineMedium.copy(fontWeight = FontWeight.SemiBold), false, false, Accent)
        AppStyle.SIMPLE -> HubSkin(RoundedCornerShape(12.dp), type.headlineMedium.copy(fontWeight = FontWeight.Bold), false, false, Accent)
        AppStyle.SHOWCASE -> HubSkin(RoundedCornerShape(corner + 4.dp), TextStyle(fontFamily = Playfair, fontWeight = FontWeight.Bold, fontSize = 32.sp), false, false, Accent)
    }
}

/** The RECOMPA name as each style draws it in its library header. Not a button. */
@Composable
internal fun HubBrand() {
    when (LocalAppStyle.current) {
        AppStyle.CLASSIC -> Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = Accent)
        AppStyle.SHELVES -> Text(
            stringResource(R.string.app_name).uppercase(),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black, letterSpacing = 1.sp),
            color = Color.White,
        )
        AppStyle.LIST -> Text(
            stringResource(R.string.app_name).uppercase(),
            style = TextStyle(fontFamily = Rajdhani, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = 3.sp),
            color = Accent,
        )
        AppStyle.ARCADE -> Text(
            "RECOMPA",
            style = TextStyle(fontFamily = PressStart, fontSize = 18.sp, color = ArcadeYellow, shadow = Shadow(ArcadePink, Offset(4f, 4f), 0f)),
            maxLines = 1,
        )
        AppStyle.MOSAIC -> Text(
            stringResource(R.string.app_name).uppercase(),
            style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 4.sp, fontWeight = FontWeight.Bold),
            color = Accent,
        )
        AppStyle.SHOWCASE -> Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge.copy(fontFamily = Playfair))
        AppStyle.PANORAMA, AppStyle.GALLERY, AppStyle.SIMPLE -> Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = Color.White)
    }
}

/** The style's backdrop for the menu and the sections. */
@Composable
internal fun HubBackground() {
    when (LocalAppStyle.current) {
        AppStyle.ARCADE -> Box(Modifier.fillMaxSize().background(Color(0xFF07010F))) { SynthwaveBackground(Modifier.fillMaxSize()) }
        AppStyle.SHOWCASE -> Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(listOf(Color(0xFF1B1A1F), Night, Color(0xFF15120C))),
            ),
        )
        else -> Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(listOf(Accent.copy(alpha = 0.12f), Night), radius = 1600f, center = Offset(0f, 0f)),
            ),
        )
    }
}

/**
 * The main menu: four big cards, Ports, Tools, Drivers and Apps (the player's own), side by side in landscape and
 * stacked in portrait. The D-pad moves between them, A opens one and START opens the settings.
 */
@Composable
internal fun HubScreen(
    state: CatalogState,
    last: AppSection,
    onOpen: (AppSection) -> Unit,
    onSettings: () -> Unit,
) {
    val skin = hubSkin()
    val ready = state as? CatalogState.Ready
    val manager = rememberInstallManager()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val portUpdates = remember(ready?.items, revision) { ready?.let { r -> manager.pendingUpdates(r.items.map { it.port }).size } ?: 0 }
    val emulators = ready?.emulators.orEmpty()
    val drivers = ready?.drivers.orEmpty()
    val driverManager = rememberDriverManager()
    val kept by driverManager.kept.collectAsStateWithLifecycle()
    val emuUpdates = remember(emulators, revision) { manager.pendingUpdates(emulators.map { it.port }).size }
    val driverUpdates = remember(drivers, kept) { drivers.count { driverManager.updateAvailable(it) } }
    val apps by rememberExternalApps().apps.collectAsStateWithLifecycle()
    val portrait = isPortrait()
    val requesters = remember { AppSection.entries.associateWith { FocusRequester() } }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { requesters.getValue(if (last == AppSection.HUB) AppSection.PORTS else last).requestFocus() }
    }
    val context = LocalContext.current
    Box(
        Modifier.fillMaxSize().onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key.nativeKeyCode == AndroidKeyEvent.KEYCODE_BUTTON_START) {
                onSettings()
                true
            } else {
                false
            }
        },
    ) {
        HubBackground()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HubBrand()
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { context.openKofi() }, modifier = Modifier.focusRing(CircleShape)) {
                    Icon(KofiCup, contentDescription = stringResource(R.string.settings_kofi), tint = Color.White)
                }
                IconButton(onClick = onSettings, modifier = Modifier.focusRing(CircleShape)) {
                    Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.settings_title), tint = Color.White)
                }
            }
            val cards: @Composable (Modifier) -> Unit = { modifier ->
                val count = ready?.items?.size
                HubCard(
                    section = AppSection.PORTS,
                    title = stringResource(R.string.hub_ports),
                    count = count?.let { pluralStringResource(R.plurals.hub_count_ports, it, it) } ?: "…",
                    updates = portUpdates,
                    skin = skin,
                    index = 0,
                    requester = requesters.getValue(AppSection.PORTS),
                    onClick = { onOpen(AppSection.PORTS) },
                    modifier = modifier,
                ) { PortsCollage(ready) }
                HubCard(
                    section = AppSection.EMULATORS,
                    title = stringResource(R.string.hub_emulators),
                    count = if (ready == null) "…" else if (emulators.isEmpty()) stringResource(R.string.hub_empty_emulators)
                        else pluralStringResource(R.plurals.hub_count_emulators, emulators.size, emulators.size),
                    updates = emuUpdates,
                    skin = skin,
                    index = 1,
                    requester = requesters.getValue(AppSection.EMULATORS),
                    onClick = { onOpen(AppSection.EMULATORS) },
                    modifier = modifier,
                    enabled = ready == null || emulators.isNotEmpty(),
                ) { EmulatorCollage(emulators) }
                HubCard(
                    section = AppSection.DRIVERS,
                    title = stringResource(R.string.hub_drivers),
                    count = if (ready == null) "…" else if (drivers.isEmpty()) stringResource(R.string.hub_empty_drivers)
                        else pluralStringResource(R.plurals.hub_count_drivers, drivers.size, drivers.size),
                    updates = driverUpdates,
                    skin = skin,
                    index = 2,
                    requester = requesters.getValue(AppSection.DRIVERS),
                    onClick = { onOpen(AppSection.DRIVERS) },
                    modifier = modifier,
                    enabled = ready == null || drivers.isNotEmpty(),
                ) { ChipArt(skin) }
                HubCard(
                    section = AppSection.APPS,
                    title = stringResource(R.string.hub_apps),
                    count = if (apps.isEmpty()) stringResource(R.string.hub_empty_apps)
                        else pluralStringResource(R.plurals.hub_count_apps, apps.size, apps.size),
                    updates = 0,
                    skin = skin,
                    index = 3,
                    requester = requesters.getValue(AppSection.APPS),
                    onClick = { onOpen(AppSection.APPS) },
                    modifier = modifier,
                ) { AppsCollage(apps) }
            }
            if (portrait) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) { cards(Modifier.weight(1f).fillMaxWidth()) }
            } else {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier.fillMaxWidth().fillMaxHeight(0.82f).padding(horizontal = 32.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) { cards(Modifier.weight(1f).fillMaxHeight()) }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            ) {
                ButtonHint("A", stringResource(R.string.hint_open))
                ButtonHint("START", stringResource(R.string.settings_title))
            }
        }
    }
}

@Composable
private fun HubCard(
    section: AppSection,
    title: String,
    count: String,
    updates: Int,
    skin: HubSkin,
    index: Int,
    requester: FocusRequester,
    onClick: () -> Unit,
    modifier: Modifier,
    /** An empty section: dimmed, focusable, but it doesn't open. */
    enabled: Boolean = true,
    art: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "hubCard$section")
    val style = LocalAppStyle.current
    val base = if (skin.flat) MosaicTiles[index] else Color.Black
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.5f }
            .clip(skin.shape)
            .background(base)
            .then(
                when {
                    focused -> Modifier.border(if (style == AppStyle.ARCADE) 3.dp else 4.dp, skin.focus, skin.shape)
                    style == AppStyle.ARCADE -> Modifier.border(2.dp, ArcadePink.copy(alpha = 0.7f), skin.shape)
                    style == AppStyle.SHOWCASE -> Modifier.border(1.dp, Accent.copy(alpha = 0.35f), skin.shape)
                    else -> Modifier
                },
            )
            .focusRequester(requester)
            .clickable(interactionSource = interaction, indication = null, onClick = { if (enabled) onClick() })
            .focusable(interactionSource = interaction),
    ) {
        if (!skin.flat) {
            art()
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Black.copy(alpha = 0.25f), 1f to Night.copy(alpha = 0.96f)),
                ),
            )
        } else {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = 0.22f }) { art() }
        }
        if (updates > 0) {
            Text(
                pluralStringResource(R.plurals.hub_updates, updates, updates),
                style = MaterialTheme.typography.labelLarge,
                color = LocalPalette.current.onAccent,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
                    .background(Accent, if (skin.shape == RectangleShape) RectangleShape else RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(
                if (skin.upper) title.uppercase() else title,
                style = skin.title,
                color = if (style == AppStyle.ARCADE) ArcadeYellow else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                count,
                style = if (style == AppStyle.ARCADE) TextStyle(fontFamily = PressStart, fontSize = 9.sp, color = ArcadeCyan) else MaterialTheme.typography.titleMedium,
                color = if (style == AppStyle.ARCADE) ArcadeCyan else Color.White.copy(alpha = 0.8f),
            )
        }
    }
}

/** A few covers of the catalog, the ones with art first. */
@Composable
private fun BoxScope.PortsCollage(ready: CatalogState.Ready?) {
    val ports = remember(ready?.items) {
        ready?.items.orEmpty().map { it.port }.filter { !it.art?.covers.isNullOrEmpty() }.shuffled(java.util.Random(7)).take(8)
    }
    if (ports.isEmpty()) return
    Column(Modifier.matchParentSize()) {
        ports.chunked(4).take(2).forEach { row ->
            Row(Modifier.weight(1f).fillMaxWidth()) {
                row.forEach { port ->
                    Box(Modifier.weight(1f).fillMaxHeight().background(platformBrush(port.originalPlatform))) {
                        FallbackImage(port.art?.covers.orEmpty(), modifier = Modifier.matchParentSize())
                    }
                }
            }
        }
    }
}

/** The emulators' icons in a grid. */
@Composable
private fun BoxScope.EmulatorCollage(emulators: List<PortItem>) {
    Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color(0xFF1C2140), Color(0xFF2A1638))))) {
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 56.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                emulators.take(4).forEach { EmulatorIcon(it.port, size = 48) }
            }
        }
    }
}

/** A drawn graphics chip, for the Drivers card. */
@Composable
private fun BoxScope.ChipArt(skin: HubSkin) {
    val accent = if (LocalAppStyle.current == AppStyle.ARCADE) ArcadeCyan else Accent
    Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color(0xFF10201C), Color(0xFF0B1220))))) {
        Canvas(Modifier.align(Alignment.Center).padding(top = 30.dp, bottom = 60.dp).fillMaxSize(0.5f)) {
            val side = minOf(size.width, size.height)
            val left = (size.width - side) / 2
            val top = (size.height - side) / 2
            val pin = side / 14
            for (i in 0 until 6) {
                val p = top + side * (0.2f + i * 0.12f)
                drawRect(accent.copy(alpha = 0.6f), Offset(left - pin * 1.6f, p), Size(pin * 1.6f, pin * 0.6f))
                drawRect(accent.copy(alpha = 0.6f), Offset(left + side, p), Size(pin * 1.6f, pin * 0.6f))
                val q = left + side * (0.2f + i * 0.12f)
                drawRect(accent.copy(alpha = 0.6f), Offset(q, top - pin * 1.6f), Size(pin * 0.6f, pin * 1.6f))
                drawRect(accent.copy(alpha = 0.6f), Offset(q, top + side), Size(pin * 0.6f, pin * 1.6f))
            }
            drawRoundRect(Color(0xFF1E2A30), Offset(left, top), Size(side, side), CornerRadius(side / 12))
            drawRoundRect(accent, Offset(left, top), Size(side, side), CornerRadius(side / 12), style = Stroke(side / 40))
            drawRoundRect(accent.copy(alpha = 0.25f), Offset(left + side * 0.25f, top + side * 0.25f), Size(side * 0.5f, side * 0.5f), CornerRadius(side / 20))
        }
    }
}

/** An emulator's icon from the catalog, over its initial while it loads (or when it has none). */
@Composable
internal fun EmulatorIcon(emulator: Port, size: Int) {
    val shape = if (LocalPalette.current.corner == 0.dp) RectangleShape else RoundedCornerShape((size / 4).dp)
    Box(
        Modifier.width(size.dp).height(size.dp).clip(shape).background(platformBrush(emulator.originalPlatform)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            emulator.name.take(1).uppercase(),
            style = TextStyle(fontWeight = FontWeight.Black, fontSize = (size / 2).sp),
            color = Color.White,
        )
        FallbackImage(listOfNotNull(emulator.art?.icon), modifier = Modifier.matchParentSize())
    }
}

/** The icons of the apps the player added, in a grid; a drawn phone when there are none yet. */
@Composable
private fun BoxScope.AppsCollage(apps: List<io.github.kalasyan.recompa.core.catalog.ExternalApp>) {
    Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(Color(0xFF2B1F10), Color(0xFF14101E))))) {
        val shown = remember(apps) { apps.sortedBy { it.name.lowercase() }.take(8).map { it.toPort() } }
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = 56.dp, start = 16.dp, end = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (shown.isEmpty()) {
                Icon(
                    androidx.compose.material.icons.Icons.Filled.Add,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.5f),
                    modifier = Modifier.width(56.dp).height(56.dp),
                )
            }
            shown.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { row.forEach { EmulatorIcon(it, size = 44) } }
            }
        }
    }
}
