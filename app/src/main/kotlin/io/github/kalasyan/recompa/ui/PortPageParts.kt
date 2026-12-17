package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.device.AbiChoice
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.ui.theme.LocalPalette

/** One section of a port's page: a titled block, or a tab in the styles that use tabs. */
internal class PortTab(val title: String, val content: @Composable () -> Unit)

/** The architectures of this device, to pick the APK of a release that publishes one per ABI. */
@Composable
internal fun deviceAbis(): List<String> {
    val context = LocalContext.current
    return remember(context) { AndroidDevice.profile(context).supportedAbis }
}

/** The sections of a port's page, in the order every style shows them. */
@Composable
internal fun portTabs(item: PortItem, galleryHeight: Dp): List<PortTab> {
    val port = item.port
    val fork = pickedFork(port)
    val screenshots = port.art?.screenshots.orEmpty()
    return buildList {
        // A collection's games come first: each has its own files and reports.
        if (port.isCollection) add(PortTab(stringResource(R.string.section_games)) { CollectionGamesSection(port) })
        if (screenshots.isNotEmpty()) {
            add(PortTab(stringResource(R.string.section_gallery)) { ScreenshotRow(screenshots, port.game, height = galleryHeight) })
        }
        val assets = port.assetsFor(fork)
        if (assets.isNotEmpty()) add(PortTab(stringResource(R.string.section_files)) { AssetWizard(port, assets) })
        add(
            PortTab(stringResource(R.string.section_requirements)) {
                // With one APK per ABI, the requirements name them all, not only the port's own.
                val published = fork.release?.takeIf { it.variants.isNotEmpty() }
                    ?.let(AbiChoice::supportedAbis)
                val abis = if (!published.isNullOrEmpty()) published.toList() else port.requirements.abi
                if (abis.isNotEmpty()) {
                    Text(stringResource(R.string.req_abi, abis.joinToString()))
                }
                // A port builder needs the game too: say so before the technical lines.
                if (port.isPortBuilder) Text(stringResource(R.string.port_builder_note))
                Text(stringResource(R.string.req_sdk, AndroidDevice.versionName(port.requirements.minSdk)))
                if (port.requirements.vulkan) Text(stringResource(R.string.req_vulkan))
                if (fork.signature?.unstable == true) Text(stringResource(R.string.sig_unstable_info))
            },
        )
        // The picked version's releases and reports (see PortActions).
        if (fork.release != null) add(PortTab(stringResource(R.string.section_versions)) { VersionsSection(item, fork) })
        if (port.forks.isEmpty()) {
            // Only in a collection: its reports there are the ones to show.
            if (port.collections.isNotEmpty()) add(PortTab(stringResource(R.string.section_reports)) { CollectionReports(port) })
        } else {
            add(PortTab(stringResource(R.string.section_rating)) { RatingSection(item, fork) })
            add(PortTab(stringResource(R.string.section_reports)) { ReportsSection(port, fork) })
        }
        if (port.forks.isNotEmpty()) add(
            PortTab(stringResource(R.string.section_forks)) {
                port.forks.forEach { fork -> ForkRow(fork, recommended = fork == recommendedOnPage(port)) }
            },
        )
    }
}

/** One fact for the stats rows: a big value over a small label. */
internal class PortStat(val value: String, val label: String)

/** How well the port runs for players, how many reports, the installed or latest version, the size. */
@Composable
internal fun portStats(item: PortItem): List<PortStat> {
    val port = item.port
    val manager = rememberInstallManager()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val fork = pickedFork(port)
    val status = remember(port, fork, revision) { manager.status(port, fork) }
    val installedTag = remember(port, fork, revision) { manager.installedTag(port, fork) }
    val reports = port.reportSummary()
    val release = fork.release
    return buildList {
        // The stars go first: they tell at a glance how the version is liked.
        val rating = fork.rating ?: port.rating
        if (rating != null && rating.n >= 1) {
            val value = if (rating.shown) "★ " + starText(rating.avg) else "★ –"
            add(PortStat(value, pluralStringResource(R.plurals.stat_ratings, rating.n, rating.n)))
        }
        if (reports.total > 0) {
            add(PortStat("${reports.workingPercent}%", stringResource(R.string.stat_working)))
            add(PortStat(reports.total.toString(), stringResource(R.string.stat_reports)))
        }
        val tag = (if (status.installed) installedTag else null) ?: release?.tag
        tag?.let { add(PortStat(it.removePrefix("v").take(16), stringResource(R.string.stat_version))) }
        release?.let { AbiChoice.assetFor(it, deviceAbis()).size }
            ?.let { add(PortStat(sizeText(it), stringResource(R.string.stat_size))) }
        port.downloads?.takeIf { it > 0 }?.let { add(PortStat(countText(it), stringResource(R.string.stat_downloads))) }
    }
}

/** [portStats] as a row of small boxes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PortStats(
    item: PortItem,
    box: Color = Color.White.copy(alpha = 0.08f),
    valueStyle: TextStyle = MaterialTheme.typography.titleLarge,
    labelColor: Color = Color.White.copy(alpha = 0.7f),
) {
    val shape = RoundedCornerShape(LocalPalette.current.corner)
    // Wraps onto a second line when the screen is narrow, as in portrait.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        portStats(item).forEach { stat ->
            Column(Modifier.background(box, shape).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(stat.value, style = valueStyle, maxLines = 1)
                Text(stat.label, style = MaterialTheme.typography.labelMedium, color = labelColor)
            }
        }
    }
}

/** [bytes] as MB, or KB when small; GB from 10 GB on. */
internal fun sizeText(bytes: Long): String = when {
    bytes >= 10L * 1_073_741_824 -> "${(bytes + 536_870_912) / 1_073_741_824} GB"
    bytes >= 1_048_576 -> "${(bytes + 524_288) / 1_048_576} MB"
    else -> "${((bytes + 512) / 1024).coerceAtLeast(1)} KB"
}

/** A count with the locale's thousands separator (1.234 in Spanish). */
internal fun countText(count: Long): String = java.text.NumberFormat.getIntegerInstance().format(count)
