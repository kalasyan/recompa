package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import android.widget.Toast
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.install.PortStatus
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.install.InstallError
import io.github.kalasyan.recompa.install.InstallPhase
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.Night

/**
 * The picked version's latest release and the earlier ones the catalog keeps, to go back
 * to one when an update breaks something.
 */
@Composable
fun VersionsSection(item: PortItem, fork: Fork) {
    val port = item.port
    val latest = fork.release ?: return
    val manager = rememberInstallManager()
    val phases by manager.phases.collectAsStateWithLifecycle()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val status = remember(port, fork, revision) { manager.status(port, fork) }
    val installedTag = remember(port, fork, revision) { manager.installedTag(port, fork) }
    val phase = phases[port.id] ?: InstallPhase.Idle
    val busy = phase !is InstallPhase.Idle && phase !is InstallPhase.Failed && phase != InstallPhase.NeedsPermission
    // Going back only makes sense for the fork that is installed, or before installing anything.
    val canPick = item.compatible && !busy && (status is PortStatus.NotInstalled || status is PortStatus.UpToDate ||
        status is PortStatus.UpdateAvailable)
    var signatureTarget by remember { mutableStateOf<Release?>(null) }
    // Notes open on one release, with L1/R1 to the others of the same line.
    var notesOf by remember { mutableStateOf<Pair<List<Release>, Int>?>(null) }
    val currentLine = listOf(latest) + fork.history

    Text(
        stringResource(R.string.versions_help),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (phase is InstallPhase.Failed && phase.error == InstallError.Downgrade) {
        Text(stringResource(R.string.error_downgrade), color = MaterialTheme.colorScheme.error)
    }
    currentLine.forEachIndexed { at, release ->
        VersionRow(
            release = release,
            latest = release == latest,
            installed = status.installed && release.tag == installedTag,
            enabled = canPick,
            onInstall = { manager.install(port, fork, release) },
            onNotes = { notesOf = currentLine to at },
        )
    }
    if (fork.formerLines.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.versions_former_title), style = MaterialTheme.typography.titleSmall)
        Text(
            stringResource(R.string.versions_former_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val installedLine = (status as? PortStatus.SignatureChanged)?.line
            ?: (status as? PortStatus.PackageChanged)?.line
        fork.formerLines.forEach { line ->
            val lineReleases = listOfNotNull(line.release) + line.history
            lineReleases.forEachIndexed { at, release ->
                VersionRow(
                    release = release,
                    latest = false,
                    installed = status.installed && release.tag == installedTag,
                    enabled = item.compatible && !busy,
                    onInstall = {
                        val normal = status is PortStatus.NotInstalled ||
                            (installedLine != null && installedLine.signerSha256.equals(line.signerSha256, ignoreCase = true))
                        if (normal) manager.install(port, fork, release) else signatureTarget = release
                    },
                    onNotes = { notesOf = lineReleases to at },
                )
            }
        }
    }
    signatureTarget?.let { SignatureChangeDialog(item, fork, it) { signatureTarget = null } }
    notesOf?.let { (releases, start) ->
        PortReleaseNotesDialog(
            portId = port.id,
            portName = port.name,
            fork = fork,
            request = PortNotesRequest.Version(releases, start),
            installedTag = installedTag.takeIf { status.installed },
            // Only the current line installs from here; earlier lines go through their own checks.
            canInstall = { release -> canPick && release in currentLine },
            onInstall = { release -> manager.install(port, fork, release) },
            onDismiss = { notesOf = null },
        )
    }
}

@Composable
private fun VersionRow(
    release: Release,
    latest: Boolean,
    installed: Boolean,
    enabled: Boolean,
    onInstall: () -> Unit,
    onNotes: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(release.name.ifBlank { release.tag }, style = MaterialTheme.typography.bodyLarge)
                if (latest) {
                    Spacer(Modifier.width(8.dp))
                    Pill(stringResource(R.string.version_latest), color = Accent, textColor = Night)
                }
            }
            release.publishedAt?.take(10)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // Only releases the catalog has notes for: no button that opens an empty window.
        if (release.notes) {
            TextButton(onClick = onNotes, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.version_notes))
            }
            Spacer(Modifier.width(4.dp))
        }
        if (installed) {
            Pill(stringResource(R.string.status_installed), color = MaterialTheme.colorScheme.secondary, textColor = Night)
        } else {
            OutlinedButton(onClick = onInstall, enabled = enabled, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.version_install))
            }
        }
    }
}

/**
 * How [fork], the picked version of the port, runs on players' devices, this device first,
 * and a button to add a report about it.
 */
@Composable
fun ReportsSection(port: Port, fork: Fork) {
    val context = LocalContext.current
    val manager = rememberInstallManager()
    val device = remember { AndroidDevice.modelName() }
    // A catalog from before versions had their own reports only has the port's.
    val perFork = port.forks.size > 1 && port.forks.any { it.reports.isNotEmpty() }
    val rows = when {
        port.forks.size == 1 -> fork.reports.ifEmpty { port.reports }
        perFork -> fork.reports
        else -> port.reports
    }
    val reports = rows.sortedByDescending { it.device.equals(device, ignoreCase = true) }
    val feedbackUrls = LocalFeedbackUrls.current
    var reporting by rememberSaveable { mutableStateOf(false) }
    // Ten rows at a time: a port with years of reports shouldn't push the button out of reach.
    var shown by rememberSaveable(port.id, fork.repo) { mutableStateOf(10) }
    // The same view model as the catalog's, which keeps the reports the endpoint counts now.
    val catalog: CatalogViewModel = viewModel()
    LaunchedEffect(port.id) { catalog.refreshReports() }
    if (reporting && feedbackUrls.isNotEmpty()) {
        ReportDialog(
            port,
            fork,
            device,
            manager.installedTag(port, fork),
            feedbackUrls,
            onSent = { result, model, tag, game -> catalog.reportSent(port.id, fork.repo, model, result, tag, game) },
            onDismiss = { reporting = false },
        )
    }

    if (perFork) {
        Text(
            stringResource(R.string.reports_for_fork, forkLabel(fork)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    // A game's page also says how its game runs in the collections that have it.
    if (port.collections.isNotEmpty()) CollectionReports(port)
    if (reports.isEmpty()) {
        Text(stringResource(R.string.reports_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    reports.take(shown).forEach { report ->
        val mine = report.device.equals(device, ignoreCase = true)
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (mine) stringResource(R.string.reports_this_device, report.device) else report.device,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (mine) Accent else MaterialTheme.colorScheme.onSurface,
                )
                report.lastTag?.let {
                    Text(
                        stringResource(R.string.reports_last_tag, it),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (report.great > 0) Pill(stringResource(R.string.reports_great, report.great), color = MaterialTheme.colorScheme.secondary, textColor = Night)
                if (report.playable > 0) Pill(stringResource(R.string.reports_playable, report.playable), color = Accent, textColor = Night)
                if (report.broken > 0) {
                    Pill(
                        stringResource(R.string.reports_broken, report.broken),
                        color = MaterialTheme.colorScheme.errorContainer,
                        textColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
    }
    val remaining = reports.size - shown
    if (remaining > 0) {
        OutlinedButton(
            onClick = { shown += 10 },
            modifier = Modifier.padding(top = 8.dp).focusRing(),
        ) { Text(pluralStringResource(R.plurals.reports_more, remaining, remaining)) }
    }
    OutlinedButton(
        onClick = {
            if (feedbackUrls.isNotEmpty()) reporting = true
            else Toast.makeText(context, R.string.feedback_failed, Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier.padding(top = 8.dp).focusRing(),
    ) { Text(stringResource(R.string.reports_add)) }
    Text(
        stringResource(R.string.reports_help_direct),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

