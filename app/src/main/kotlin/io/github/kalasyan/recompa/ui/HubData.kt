package io.github.kalasyan.recompa.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Gpu
import io.github.kalasyan.recompa.data.DeviceGpu
import io.github.kalasyan.recompa.data.DriverManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The menu's sections: the ports library, emulators and drivers. */
enum class AppSection { HUB, PORTS, EMULATORS, DRIVERS, APPS }

@Composable
internal fun rememberDriverManager(): DriverManager {
    val context = LocalContext.current
    return remember { (context.applicationContext as RecompaApplication).drivers }
}

/** The device's GL_RENDERER, read off the main thread; null until then or when it can't be read. */
@Composable
internal fun rememberGpuRenderer(): State<String?> {
    val context = LocalContext.current
    return produceState<String?>(null) {
        value = withContext(Dispatchers.IO) { DeviceGpu.renderer(context.applicationContext) }
    }
}

/** The device's GPU family among the catalog's, or null when unknown. */
internal fun gpuFamily(renderer: String?, gpus: List<Gpu>): Gpu? = Gpu.familyOf(renderer, gpus)

internal fun formatSize(bytes: Long?): String = when {
    bytes == null || bytes <= 0 -> "—"
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "${bytes / 1024} KB"
}

/** A short date from the catalog's ISO time (2026-11-18T...Z -> 2026-11-18). */
internal fun shortDate(iso: String?): String = iso?.take(10).orEmpty()
