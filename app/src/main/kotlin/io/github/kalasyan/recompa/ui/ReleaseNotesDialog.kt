package io.github.kalasyan.recompa.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.PortNotes
import io.github.kalasyan.recompa.core.catalog.Release
import io.github.kalasyan.recompa.core.net.Servers
import io.github.kalasyan.recompa.core.update.Inline
import io.github.kalasyan.recompa.core.update.NotesBlock
import io.github.kalasyan.recompa.core.update.ReleaseNotes
import io.github.kalasyan.recompa.data.PortNotesRepository
import java.io.File

/** What a port's notes window was opened for. */
sealed interface PortNotesRequest {
    /** One release of [releases] (newest first), starting at [start]; L1/R1 go to the others. */
    data class Version(val releases: List<Release>, val start: Int) : PortNotesRequest

    /** Everything an update brings: [releases], newest first, one after the other. */
    data class Update(val releases: List<Release>) : PortNotesRequest
}

private sealed interface NotesLoad {
    data object Loading : NotesLoad
    data object Failed : NotesLoad
    data class Ready(val notes: PortNotes) : NotesLoad
}

/**
 * The release notes of [fork]'s versions, in a full-screen window drawn like the current
 * style's settings. They come from the catalog's `notes/<port id>.json`, asked for when the
 * window opens. [onInstall] is offered for a single version when [canInstall] says so.
 */
@Composable
fun PortReleaseNotesDialog(
    portId: String,
    portName: String,
    fork: Fork,
    request: PortNotesRequest,
    installedTag: String?,
    canInstall: (Release) -> Boolean,
    onInstall: (Release) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val repository = remember(context) {
        val app = context.applicationContext as RecompaApplication
        PortNotesRepository(app.prefs.servers(Servers.CATALOG), File(context.filesDir, "catalog/notes"))
    }
    val load by produceState<NotesLoad>(NotesLoad.Loading, portId) {
        value = repository.load(portId)?.let { NotesLoad.Ready(it) } ?: NotesLoad.Failed
    }
    val releases = when (request) {
        is PortNotesRequest.Version -> request.releases
        is PortNotesRequest.Update -> request.releases
    }
    if (releases.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    var index by remember(request) {
        mutableIntStateOf((request as? PortNotesRequest.Version)?.start?.coerceIn(releases.indices) ?: 0)
    }
    val single = request is PortNotesRequest.Version
    val release = releases[index]
    val open = { url: String -> context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    val installable = single && release.tag != installedTag && canInstall(release)
    // Releases are newest first: L1 goes back in time, R1 forward.
    val older = { if (single && index < releases.lastIndex) index++ }
    val newer = { if (single && index > 0) index-- }

    // "Notes" as the title: some styles set it in big type in a narrow column, where a port's
    // name would break in the middle of a word. The port and the version go in the subtitle.
    val title = stringResource(if (single) R.string.version_notes else R.string.notes_whats_coming)
    val subtitle = if (single) {
        listOfNotNull(portName, release.name.ifBlank { release.tag }, release.publishedAt?.take(10)).joinToString(" · ")
    } else {
        portName + " · " + stringResource(R.string.notes_update_subtitle, installedTag ?: "?", releases.first().tag)
    }
    val hints = buildList {
        add("▲ ▼" to stringResource(R.string.whats_new_scroll))
        if (single && releases.size > 1) add("L1 R1" to stringResource(R.string.notes_hint_versions))
        add("X" to stringResource(R.string.notes_hint_web))
        if (installable) add("Y" to stringResource(R.string.version_install))
    }
    NotesWindow(
        title = title,
        subtitle = subtitle,
        hints = hints,
        onDismiss = onDismiss,
        kofi = false,
        opaque = true,
        scrollKey = index,
        onKey = { key ->
            when (key) {
                Key.ButtonL1, Key.DirectionLeft -> { older(); true }
                Key.ButtonR1, Key.DirectionRight -> { newer(); true }
                Key.ButtonX -> { open(fork.notesUrl(release)); true }
                Key.ButtonY -> { if (installable) { onInstall(release); onDismiss() }; true }
                else -> false
            }
        },
    ) { skin, inlineSubtitle ->
        Spacer(Modifier.height(4.dp))
        // The actions go first, so long notes never push them out of sight.
        Row(
            Modifier.fillMaxWidth().padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { open(fork.notesUrl(release)) }, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.notes_open_web))
            }
            Spacer(Modifier.weight(1f))
            if (installable) {
                Button(onClick = { onInstall(release); onDismiss() }, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.version_install))
                }
            }
        }
        if (single && releases.size > 1) {
            Box(Modifier.fillMaxWidth()) {
                if (index < releases.lastIndex) {
                    TextButton(onClick = older, modifier = Modifier.align(Alignment.CenterStart).focusRing()) {
                        Text("◀ " + releases[index + 1].tag)
                    }
                }
                Text(
                    "${index + 1} / ${releases.size}",
                    style = skin.help,
                    modifier = Modifier.align(Alignment.Center),
                    textAlign = TextAlign.Center,
                )
                if (index > 0) {
                    TextButton(onClick = newer, modifier = Modifier.align(Alignment.CenterEnd).focusRing()) {
                        Text(releases[index - 1].tag + " ▶")
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        when (val state = load) {
            NotesLoad.Loading -> NotesMessage(stringResource(R.string.notes_loading), skin, inlineSubtitle)
            NotesLoad.Failed -> NotesMessage(stringResource(R.string.notes_failed), skin, inlineSubtitle)
            is NotesLoad.Ready -> {
                val shown = if (single) listOf(release) else releases
                val blocks = remember(state, shown) { notesBlocks(state.notes, fork, shown, single) }
                if (blocks.isEmpty()) {
                    NotesMessage(stringResource(R.string.notes_none), skin, inlineSubtitle)
                } else {
                    NotesContent(blocks, skin, inlineSubtitle)
                }
                if (shown.any { state.notes.of(fork.repo, it.tag)?.truncated == true }) {
                    Text(stringResource(R.string.notes_truncated), style = skin.help, modifier = Modifier.padding(top = 8.dp, bottom = 8.dp))
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun NotesMessage(text: String, skin: SettingsSkin, subtitle: String?) {
    NotesContent(listOf(NotesBlock.Paragraph(listOf(Inline(text)))), skin, subtitle)
}

/**
 * The blocks of [releases]' notes. A single release shows its notes alone; an update puts each
 * release's name and date before its notes, and leaves out the ones without notes.
 */
internal fun notesBlocks(notes: PortNotes, fork: Fork, releases: List<Release>, single: Boolean): List<NotesBlock> =
    releases.flatMap { release ->
        val body = notes.of(fork.repo, release.tag)?.body.orEmpty()
        if (body.isBlank()) return@flatMap emptyList()
        val parsed = ReleaseNotes.parse(body, keepTitle = true)
        if (single) {
            parsed
        } else {
            val heading = listOfNotNull(release.name.ifBlank { release.tag }, release.publishedAt?.take(10)).joinToString(" · ")
            listOf(NotesBlock.Heading(listOf(Inline(heading, bold = true)))) + parsed
        }
    }
