package io.github.kalasyan.recompa.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

/**
 * The one-time guide to the main menu: since 0.6.0 Recompa opens on Ports, and the menu with
 * Tools and Drivers is behind a small button whose place changes with the style. The guide dims
 * the screen around that button and explains it, once; Settings can show it again.
 */
internal object HubTour {
    private const val PREFS = "hub_tour"
    private const val SEEN = "seen"

    /** Where each menu button on screen is, in root coordinates, by the call site that put it there. */
    val targets = mutableStateMapOf<Any, Rect>()

    private val _replays = MutableStateFlow(0)

    /** Grows each time Settings asks for the guide again. */
    val replays: StateFlow<Int> = _replays

    fun seen(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(SEEN, false)

    fun markSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(SEEN, true).apply()
    }

    fun replay() {
        _replays.value++
    }

    /** The button to point at: the highest on screen (some styles have a second one lower down). */
    fun target(): Rect? = targets.values
        .filter { it.width > 0f && it.height > 0f }
        .minWithOrNull(compareBy<Rect>({ it.top }, { it.left }))
}

/** Marks a main-menu button so the guide can find it. */
internal fun Modifier.hubTourTarget(): Modifier = composed {
    val key = remember { Any() }
    DisposableEffect(key) { onDispose { HubTour.targets.remove(key) } }
    onGloballyPositioned { coordinates ->
        if (coordinates.isAttached) HubTour.targets[key] = coordinates.boundsInRoot()
    }
}

/**
 * The guide itself: the screen dimmed except for [target], a ring around it and a short note
 * with "Open the menu" and "Got it". The gamepad is handled by [RecompaApp] (A opens, B closes),
 * since the library keeps the focus; a tap on the button or the first action open the menu.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HubTourOverlay(target: Rect, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val pad = with(density) { 10.dp.toPx() }
    val hole = Rect(target.left - pad, target.top - pad, target.right + pad, target.bottom + pad)
    val accent = Accent
    BackHandler { onDismiss() }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(hole) {
                detectTapGestures { if (hole.contains(it)) onOpen() }
            }

    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(Color.Black.copy(alpha = 0.78f))
            val radius = CornerRadius(hole.height / 2, hole.height / 2)
            drawRoundRect(Color.Transparent, hole.topLeft, hole.size, radius, blendMode = BlendMode.Clear)
            drawRoundRect(accent, Offset(hole.left, hole.top), Size(hole.width, hole.height), radius, style = Stroke(3.dp.toPx()))
        }
        val width = 360.dp
        val screenW = constraints.maxWidth
        val screenH = constraints.maxHeight
        val bubbleW = with(density) { width.roundToPx() }
        val margin = with(density) { 16.dp.roundToPx() }
        val x = hole.left.roundToInt().coerceIn(margin, (screenW - bubbleW - margin).coerceAtLeast(margin))
        // Under the button, unless it sits low on the screen: then above it.
        val below = hole.bottom < screenH * 0.6f
        val y = if (below) hole.bottom.roundToInt() + margin else null
        Column(
            Modifier
                .then(
                    if (y != null) Modifier.offset { IntOffset(x, y) }
                    else Modifier.offset { IntOffset(x, (hole.top.roundToInt() - margin - with(density) { 190.dp.roundToPx() }).coerceAtLeast(margin)) },
                )
                .width(width)
                .background(Night, RoundedCornerShape(16.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.hub_tour_title), style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = Color.White)
            Text(stringResource(R.string.hub_tour_text), style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f))
            // A wide pixel font (Arcade) sends the second button to the next line instead of breaking it.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    onClick = onOpen,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Night),
                    
                ) { Text("A  " + stringResource(R.string.hub_tour_open), maxLines = 1) }
                TextButton(onClick = onDismiss) {
                    Text("B  " + stringResource(R.string.hub_tour_dismiss), color = Color.White, maxLines = 1)
                }
            }
        }
    }
}
