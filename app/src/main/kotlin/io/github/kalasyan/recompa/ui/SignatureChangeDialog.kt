package io.github.kalasyan.recompa.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.install.PortStatus
import io.github.kalasyan.recompa.install.InstallManager
import io.github.kalasyan.recompa.install.InstallPhase

/**
 * The warning in place of the update button when the installed build comes from another signing
 * line: the new version needs an uninstall (or goes side by side when the package changed).
 * It opens [SignatureChangeDialog], and can be put away with "keep mine".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SignatureChangeCard(
    item: PortItem,
    fork: Fork,
    status: PortStatus,
    manager: InstallManager,
    target: Release,
    onInstall: () -> Unit,
) {
    val context = LocalContext.current
    val port = item.port
    val revision by manager.revision.collectAsStateWithLifecycle()
    val held = remember(port, fork, revision) { manager.isHeld(port, fork) }
    var reopened by rememberSaveable(port.id, fork.repo) { mutableStateOf(false) }
    val installedTag = remember(port, fork, revision) { manager.installedTag(port, fork) }
        ?: (status as? PortStatus.SignatureChanged)?.line?.untilTag
        ?: (status as? PortStatus.PackageChanged)?.line?.untilTag
        ?: "?"
    val change = (status as? PortStatus.SignatureChanged)?.change
        ?: (status as? PortStatus.PackageChanged)?.change
    val packageChanged = status is PortStatus.PackageChanged

    if (held && !reopened) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.sig_kept_note, installedTag, target.tag),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { reopened = true }, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.sig_action_install))
            }
        }
        return
    }
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(if (packageChanged) R.string.pkg_card_title else R.string.sig_card_title, target.tag),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                stringResource(if (packageChanged) R.string.pkg_card_text else R.string.sig_card_text, installedTag),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (change?.unstable == true) {
                Text(stringResource(R.string.sig_card_unstable), style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(fork.notesUrl(target)))) },
                    modifier = Modifier.focusRing(),
                ) { Text(stringResource(R.string.sig_action_notes)) }
                Button(onClick = onInstall, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.sig_action_install))
                }
                TextButton(
                    onClick = { manager.hold(port, fork); reopened = false },
                    modifier = Modifier.focusRing(),
                ) { Text(stringResource(R.string.sig_action_keep)) }
            }
        }
    }
}

/**
 * The guided flow for a signing-line change: what happens, the saves, the download and check
 * before touching anything, the system uninstaller and the install of the prepared APK.
 */
@Composable
internal fun SignatureChangeDialog(
    item: PortItem,
    fork: Fork,
    target: Release,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val manager = rememberInstallManager()
    val port = item.port
    val phases by manager.phases.collectAsStateWithLifecycle()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val cancelledPort by manager.reinstallCancelled.collectAsStateWithLifecycle()
    val status = remember(port, fork, revision) { manager.status(port, fork) }
    val installedTag = remember(port, fork, revision) { manager.installedTag(port, fork) }
        ?: (status as? PortStatus.SignatureChanged)?.line?.untilTag
        ?: (status as? PortStatus.PackageChanged)?.line?.untilTag
        ?: fork.release?.tag
        ?: "?"
    val installedPackage = remember(port, fork, revision) { manager.packageName(port, fork) }
    val oldPackage = remember(target.tag) { installedPackage }
    val (targetPackage, _) = fork.pinsFor(target)
    val packageChanged = targetPackage != null && installedPackage != null && targetPackage != installedPackage
    val line = (status as? PortStatus.SignatureChanged)?.line ?: (status as? PortStatus.PackageChanged)?.line
    val oldRelease = line?.release ?: fork.release
    val change = fork.signature?.takeIf { target.tag == fork.release?.tag }
    val saves = fork.saves
    val phase = phases[port.id] ?: InstallPhase.Idle
    val installedNow = remember(port, fork, revision) { manager.installedTag(port, fork) }
    var step by rememberSaveable(target.tag) { mutableIntStateOf(1) }
    var confirmed by rememberSaveable(target.tag) { mutableStateOf(false) }
    var confirmOldUninstall by remember { mutableStateOf(false) }
    val cancelFocus = remember { FocusRequester() }

    LaunchedEffect(step) {
        if (step in 1..3) cancelFocus.requestFocus()
    }

    LifecycleResumeEffect(manager) {
        manager.resumeReinstall(port)
        onPauseOrDispose { }
    }
    LaunchedEffect(cancelledPort) {
        if (cancelledPort == port.id) {
            manager.clearReinstallCancelled()
            step = 6
        }
    }
    LaunchedEffect(phase) {
        if (phase is InstallPhase.ReadyToReplace && step == 4) step = 5
    }
    LaunchedEffect(phase, installedNow) {
        if (phase is InstallPhase.Idle && installedNow == target.tag && (step == 5 || step == 4 && packageChanged)) {
            step = 7
        }
    }

    fun open(url: String) = context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    fun prepare() {
        val pending = manager.pendingReinstall(port)
        if (pending?.tag == target.tag && pending.apkPath != null) step = 5
        else {
            manager.prepareReplacement(port, fork, target)
            step = 4
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (step) {
                    1 -> {
                        Text(
                            if (packageChanged) stringResource(R.string.pkg_card_title, target.tag)
                            else stringResource(R.string.sig_step1_title),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            if (packageChanged) stringResource(R.string.pkg_card_text, installedTag)
                            else stringResource(R.string.sig_step1_text, installedTag, target.tag),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (packageChanged) Text(stringResource(R.string.pkg_step1_text))
                        if (change?.unstable == true) Text(stringResource(R.string.sig_card_unstable))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onDismiss, modifier = Modifier.focusRing().focusRequester(cancelFocus)) {
                                Text(stringResource(R.string.cancel))
                            }
                            Button(onClick = { step = 2 }, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.next))
                            }
                        }
                    }
                    2 -> {
                        Text(stringResource(R.string.sig_step2_text), style = MaterialTheme.typography.bodyLarge)
                        when (saves?.location) {
                            "app" -> Text(stringResource(R.string.sig_saves_app))
                            "shared" -> Text(stringResource(R.string.sig_saves_shared, saves.path.orEmpty().ifBlank { "?" }))
                            else -> Text(stringResource(R.string.sig_saves_unknown))
                        }
                        saves?.exportMd?.let {
                            Text(stringResource(R.string.sig_saves_export), style = MaterialTheme.typography.titleSmall)
                            Text(it)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { open(fork.notesUrl(target)) }, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.sig_action_notes_version, target.tag))
                            }
                            change?.sinceTag?.takeIf { it != target.tag }?.let { since ->
                                TextButton(onClick = { open(fork.notesUrl(since)) }, modifier = Modifier.focusRing()) {
                                    Text(stringResource(R.string.sig_action_notes_since, since))
                                }
                            }
                            if (manager.launchIntent(port, fork) != null) {
                                TextButton(
                                    onClick = { manager.launchIntent(port, fork)?.let(context::startSafely) },
                                    modifier = Modifier.focusRing(),
                                ) { Text(stringResource(R.string.sig_action_open_old)) }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { step = 1 }, modifier = Modifier.focusRing().focusRequester(cancelFocus)) {
                                Text(stringResource(R.string.back))
                            }
                            if (packageChanged) {
                                Button(
                                    onClick = {
                                        manager.install(port, fork, target)
                                        step = 4
                                    },
                                    modifier = Modifier.focusRing(),
                                ) { Text(stringResource(R.string.sig_action_install)) }
                            } else {
                                Button(onClick = { step = 3 }, modifier = Modifier.focusRing()) {
                                    Text(stringResource(R.string.next))
                                }
                            }
                        }
                    }
                    3 -> {
                        Text(stringResource(R.string.sig_step1_title), style = MaterialTheme.typography.headlineSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                            Text(stringResource(R.string.sig_confirm_check))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onDismiss, modifier = Modifier.focusRing().focusRequester(cancelFocus)) {
                                Text(stringResource(R.string.cancel))
                            }
                            Button(onClick = { prepare() }, enabled = confirmed, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.sig_action_continue))
                            }
                        }
                    }
                    4 -> {
                        Text(
                            stringResource(if (packageChanged) R.string.sig_action_install else R.string.sig_action_continue),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        if (phase is InstallPhase.Downloading) {
                            Text(stringResource(R.string.phase_downloading))
                            phase.progress?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
                                ?: LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else if (phase is InstallPhase.Verifying) {
                            Text(stringResource(R.string.phase_verifying))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else if (phase is InstallPhase.Failed) {
                            Text(errorText(phase.error), color = MaterialTheme.colorScheme.error)
                            if (!packageChanged) Text(stringResource(R.string.sig_nothing_removed))
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.cancel))
                            }
                            if (phase is InstallPhase.Failed) {
                                Button(
                                    onClick = {
                                        if (packageChanged) manager.install(port, fork, target) else prepare()
                                    },
                                    modifier = Modifier.focusRing(),
                                ) { Text(stringResource(R.string.retry)) }
                            }
                        }
                    }
                    5 -> {
                        Text(stringResource(R.string.sig_step1_title), style = MaterialTheme.typography.headlineSmall)
                        if (phase is InstallPhase.Installing) {
                            Text(stringResource(R.string.phase_installing))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else if (phase is InstallPhase.Failed) {
                            Text(errorText(phase.error), color = MaterialTheme.colorScheme.error)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { manager.install(port, fork, target) },
                                    modifier = Modifier.focusRing(),
                                ) { Text(stringResource(R.string.retry)) }
                                oldRelease?.let { old ->
                                    TextButton(
                                        onClick = { manager.install(port, fork, old) },
                                        modifier = Modifier.focusRing(),
                                    ) { Text(stringResource(R.string.sig_action_install_old, old.tag)) }
                                }
                            }
                        } else {
                            Text(stringResource(R.string.sig_step5_text, target.tag, installedTag))
                            Button(
                                onClick = {
                                    val intent = manager.uninstallToReplace(port)
                                        ?: manager.uninstallToReinstall(port)
                                    intent?.let(context::startSafely)
                                },
                                modifier = Modifier.focusRing(),
                            ) { Text(stringResource(R.string.sig_action_uninstall, installedTag)) }
                        }
                        TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.cancel))
                        }
                    }
                    6 -> {
                        Text(stringResource(R.string.sig_uninstall_cancelled), style = MaterialTheme.typography.bodyLarge)
                        Button(onClick = onDismiss, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.dismiss))
                        }
                    }
                    else -> {
                        Text(
                            stringResource(if (packageChanged) R.string.pkg_done else R.string.sig_done, target.tag),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (manager.launchIntent(port, fork) != null) {
                                Button(
                                    onClick = { manager.launchIntent(port, fork)?.let(context::startSafely) },
                                    modifier = Modifier.focusRing(),
                                ) { Text(stringResource(R.string.action_open)) }
                            }
                            if (packageChanged) {
                                oldPackage?.let {
                                    TextButton(
                                        onClick = { confirmOldUninstall = true },
                                        modifier = Modifier.focusRing(),
                                    ) { Text(stringResource(R.string.pkg_action_uninstall_old)) }
                                }
                            }
                            TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) {
                                Text(stringResource(R.string.dismiss))
                            }
                        }
                    }
                }
            }
        }
    }
    if (confirmOldUninstall && oldPackage != null) {
        ConfirmDialog(
            title = stringResource(R.string.reinstall_title),
            text = stringResource(R.string.reinstall_text),
            confirm = stringResource(R.string.pkg_action_uninstall_old),
            onConfirm = {
                confirmOldUninstall = false
                context.startSafely(Intent(Intent.ACTION_DELETE, Uri.parse("package:$oldPackage")))
            },
            onDismiss = { confirmOldUninstall = false },
        )
    }
}
