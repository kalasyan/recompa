package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.R

/** Four squares: the main menu. */
internal val HubIcon: ImageVector by lazy {
    ImageVector.Builder("Hub", 24.dp, 24.dp, 24f, 24f)
        .addPath(
            addPathNodes("M3,3h8v8H3zM13,3h8v8h-8zM3,13h8v8H3zM13,13h8v8h-8z"),
            fill = SolidColor(Color.Black),
        )
        .build()
}

/**
 * Opens the main menu (Ports, Emulators, Drivers). It goes beside the RECOMPA name, never on it,
 * and takes at most 40 dp, so a header loses no more than that.
 */
@Composable
internal fun HubButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    shape: Shape = CircleShape,
    label: String? = null,
) {
    val description = stringResource(R.string.hub_title)
    if (label == null) {
        IconButton(onClick = onClick, modifier = modifier.hubTourTarget().size(40.dp).focusRing(shape)) {
            Icon(HubIcon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
        }
    } else {
        TextButton(onClick = onClick, modifier = modifier.hubTourTarget().focusRing(shape)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(HubIcon, contentDescription = description, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, color = tint, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }
}
