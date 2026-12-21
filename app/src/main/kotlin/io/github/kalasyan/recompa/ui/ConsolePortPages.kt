package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night

/**
 * The game pages of the three console-like styles. They share what every page has (actions,
 * versions, files, reports...) and differ in how they frame it, like their libraries do.
 */

/** Panorama: the game's art over the whole page; name, facts and actions on it; one section at a time. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PanoramaPortPage(item: PortItem, header: @Composable () -> Unit) {
    val port = item.port
    val scroll = rememberScrollState()
    // Focus lands on the install button and scrolls to it; the page should open at its top.
    LaunchedEffect(port.id) { repeat(3) { withFrameNanos { } }; scroll.scrollTo(0) }
    val tabs = portTabs(item, galleryHeight = 150.dp)
    var tab by rememberSaveable(port.id) { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().background(Night)) {
        ConsoleBackdrop(port)
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth > maxHeight
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .dpadScroll(scroll)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 32.dp),
            ) {
                Row(Modifier.padding(top = 8.dp)) { header() }
                Spacer(Modifier.height(if (wide) 24.dp else 120.dp))
                Column(Modifier.fillMaxWidth(if (wide) 0.55f else 1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PortTitle(port, logoHeight = if (wide) 84.dp else 72.dp,
                        style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold))
                    Text(portFacts(item), style = MaterialTheme.typography.titleSmall, color = Color.White.copy(alpha = 0.8f))
                    PortActions(item)
                    // The facts as quiet columns: a small label over a bold value.
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 6.dp)) {
                        portStats(item).forEach { stat ->
                            Column {
                                Text(stat.label, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.6f))
                                Text(stat.value, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                            }
                        }
                    }
                    port.description?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f), modifier = Modifier.widthIn(max = 620.dp))
                    }
                }
                Spacer(Modifier.height(28.dp))
                // The sections as words; the chosen one below, on a dark glass panel.
                Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEachIndexed { i, t -> ConsoleSection(t.title, i == tab) { tab = i } }
                }
                tabs.getOrNull(tab)?.let { t ->
                    Column(
                        Modifier
                            .padding(top = 10.dp, bottom = 32.dp)
                            .fillMaxWidth()
                            .widthIn(max = 900.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Night.copy(alpha = 0.78f))
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) { t.content() }
                }
            }
        }
    }
}

/** Gallery: a wide banner of the game's art, the facts as flat tiles, and the sections as tabs. */
@Composable
internal fun GalleryPortPage(item: PortItem, header: @Composable () -> Unit) {
    val port = item.port
    val scroll = rememberScrollState()
    // Focus lands on the install button and scrolls to it; the page should open at its top.
    LaunchedEffect(port.id) { repeat(3) { withFrameNanos { } }; scroll.scrollTo(0) }
    val tabs = portTabs(item, galleryHeight = 140.dp)
    var tab by rememberSaveable(port.id) { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val wide = maxWidth > maxHeight
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .dpadScroll(scroll)
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            // The banner: art across the top, the name at its foot.
            Box(Modifier.fillMaxWidth().height(if (wide) 230.dp else 260.dp)) {
                Box(Modifier.matchParentSize().background(platformBrush(port.originalPlatform)))
                FallbackImage(port.art?.backdrops.orEmpty(), alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Night)))
                Row(Modifier.padding(start = 24.dp, top = 8.dp)) { header() }
                Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 32.dp, vertical = 12.dp)) {
                    PortTitle(port, logoHeight = 64.dp, style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold))
                    Text(portFacts(item), style = MaterialTheme.typography.titleSmall, color = Color.White.copy(alpha = 0.8f))
                }
            }
            val actions: @Composable () -> Unit = {
                Column(
                    Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(6.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PortActions(item)
                    port.description?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f)) }
                }
            }
            val facts: @Composable (Modifier) -> Unit = { modifier ->
                // Flat square tiles, two per line, the accent on the first.
                val stats = portStats(item)
                Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    stats.chunked(2).forEachIndexed { row, pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            pair.forEachIndexed { i, stat ->
                                val first = row == 0 && i == 0
                                Column(
                                    Modifier.weight(1f).height(76.dp)
                                        .background(if (first) Accent else Color.White.copy(alpha = 0.09f), RoundedCornerShape(6.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(stat.value, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (first) Night else Color.White, maxLines = 1)
                                    Text(stat.label, style = MaterialTheme.typography.labelMedium,
                                        color = if (first) Night.copy(alpha = 0.8f) else Color.White.copy(alpha = 0.65f), maxLines = 1)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            if (wide) {
                Row(Modifier.padding(horizontal = 32.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    Box(Modifier.weight(1.4f)) { actions() }
                    facts(Modifier.weight(1f))
                }
            } else {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    actions()
                    facts(Modifier.fillMaxWidth())
                }
            }
            Row(Modifier.padding(start = 24.dp, top = 12.dp).horizontalScroll(rememberScrollState())) {
                tabs.forEachIndexed { i, t -> GalleryTab(t.title, i == tab) { tab = i } }
            }
            HorizontalDivider(Modifier.padding(horizontal = 32.dp), color = Color.White.copy(alpha = 0.1f))
            tabs.getOrNull(tab)?.let { t ->
                Column(Modifier.padding(horizontal = 32.dp, vertical = 16.dp).widthIn(max = 920.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    t.content()
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Simple: a big square cover with the accent ring beside the name and actions; sections listed under a thin line each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SimplePortPage(item: PortItem, header: @Composable () -> Unit) {
    val port = item.port
    val scroll = rememberScrollState()
    // Focus lands on the install button and scrolls to it; the page should open at its top.
    LaunchedEffect(port.id) { repeat(3) { withFrameNanos { } }; scroll.scrollTo(0) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Night)) {
        val wide = maxWidth > maxHeight
        // The insets go outside the scroll: on this flat background, text scrolled under the
        // status bar would show through it.
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(scroll)
                .dpadScroll(scroll)
                .padding(horizontal = if (wide) 40.dp else 20.dp),
        ) {
            Row(Modifier.padding(top = 8.dp)) { header() }
            Spacer(Modifier.height(12.dp))
            val cover: @Composable () -> Unit = {
                Box(
                    Modifier
                        .size(if (wide) 220.dp else 180.dp)
                        .border(4.dp, Accent, RoundedCornerShape(12.dp))
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(platformBrush(port.originalPlatform)),
                ) {
                    FallbackImage(port.art?.covers.orEmpty(), alignment = Alignment.TopCenter, modifier = Modifier.matchParentSize())
                }
            }
            val main: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(port.name, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold), color = Color.White)
                    Text(portFacts(item), style = MaterialTheme.typography.titleSmall, color = Accent)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        portStats(item).forEach { stat ->
                            Text(
                                "${stat.value} · ${stat.label}",
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                                modifier = Modifier.background(Color.White.copy(alpha = 0.1f), RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                    PortActions(item)
                }
            }
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    cover()
                    main(Modifier.weight(1f))
                }
            } else {
                cover()
                Spacer(Modifier.height(14.dp))
                main(Modifier.fillMaxWidth())
            }
            port.description?.let {
                Spacer(Modifier.height(18.dp))
                Text(it, style = MaterialTheme.typography.bodyLarge, color = Color.White.copy(alpha = 0.88f), modifier = Modifier.widthIn(max = 720.dp))
            }
            // Every section in turn, under a thin line, the title on the left like a settings list.
            portTabs(item, galleryHeight = 130.dp).forEach { t ->
                HorizontalDivider(Modifier.padding(top = 20.dp, bottom = 12.dp), color = Color.White.copy(alpha = 0.16f))
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = Color.White,
                            modifier = Modifier.width(170.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) { t.content() }
                    }
                } else {
                    Text(t.title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    Spacer(Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { t.content() }
                }
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}
