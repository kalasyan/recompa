package io.github.kalasyan.recompa.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.romm.RommMatch
import io.github.kalasyan.recompa.core.romm.RommMatcher
import io.github.kalasyan.recompa.core.romm.RommPick
import io.github.kalasyan.recompa.core.romm.RommResult
import io.github.kalasyan.recompa.data.RommHttp
import io.github.kalasyan.recompa.sources.RommChoices
import io.github.kalasyan.recompa.sources.RommDownloads
import kotlinx.coroutines.launch
import java.io.File

/** Where the player is in fetching a port's file from their RomM. */
private sealed interface RommStep {
    data object Idle : RommStep
    data object Searching : RommStep
    data class Found(val pick: RommPick) : RommStep
    data class Candidates(val picks: List<RommPick>, val term: String) : RommStep
    data class NotFound(val term: String, val platform: String) : RommStep
    data class NoPlatform(val platform: String) : RommStep
    data class Failed(val why: RommResult<Nothing>) : RommStep
}

/** Whether "Bring from RomM" fits [asset]: something RomM has. */
fun rommFits(asset: Asset): Boolean = RommMatcher.canUse(asset)

/** Whether [port]'s game is surely on the player's RomM (found by hash, or chosen). */
@Composable
fun inRomm(port: Port): Boolean {
    val context = LocalContext.current
    val sources by remember(context) { (context.applicationContext as RecompaApplication).sourceMatches.sources }.collectAsStateWithLifecycle()
    return port.id in sources["romm"].orEmpty()
}

/**
 * The RomM part of a file's card: finds the file on the player's RomM (exact by hash, or by name to
 * confirm), downloads it (resumable, two at a time, in the background) and hands it to the card,
 * which prepares and checks it as a picked file ([onFile]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RommTake(port: Port, asset: Asset, workDir: File, onFile: (File, String) -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val connection by app.romm.connection.collectAsStateWithLifecycle()
    if (connection == null) {
        Text(stringResource(R.string.romm_have_it), style = MaterialTheme.typography.bodySmall)
        return
    }
    val key = "${port.id}/${asset.id}"
    val scope = rememberCoroutineScope()
    val downloads by app.rommDownloads.items.collectAsStateWithLifecycle()
    val download = downloads[key]
    val choices by app.rommChoices.choices.collectAsStateWithLifecycle()
    val remembered = choices[key]?.takeIf { !it.suggested }
    var step by remember(key) { mutableStateOf<RommStep>(RommStep.Idle) }
    var otherName by remember(key) { mutableStateOf<String?>(null) }
    var showingSettings by remember { mutableStateOf(false) }
    val slugs = LocalPlatformRomm.current[port.originalPlatform].orEmpty()
    val platformName = platformName(port.originalPlatform)
    val allPlatforms = stringResource(R.string.romm_all_platforms)

    // [everywhere]: on all the server's platforms, for a port that takes another console's copy too.
    fun search(term: String? = null, everywhere: Boolean = false) {
        step = RommStep.Searching
        scope.launch {
            step = when (val m = app.rommSource.match(port, asset, if (everywhere) emptyList() else slugs,
                if (everywhere) allPlatforms else platformName, term = term)) {
                is RommMatch.Exact -> {
                    app.sourceMatches.markRomm(port.id, true)
                    RommStep.Found(m.pick)
                }
                is RommMatch.Candidates -> RommStep.Candidates(m.picks, m.term)
                is RommMatch.NotFound -> RommStep.NotFound(m.term, m.platformName)
                is RommMatch.NoPlatform -> RommStep.NoPlatform(m.platformName)
                is RommMatch.Error -> RommStep.Failed(m.result)
                RommMatch.NotApplicable -> RommStep.Idle
            }
        }
    }

    fun fetch(pick: RommPick, exact: Boolean) {
        val c = app.romm.connection.value ?: return
        app.rommChoices.set(port.id, asset.id, RommChoices.Choice(pick.rom.id, pick.file?.id, pick.rom.title, pick.fileName,
            pick.sizeBytes, sha1 = if (exact) pick.file?.sha1Hash else null))
        if (exact) app.sourceMatches.markRomm(port.id, true)
        val url = app.rommSource.contentUrl(c.url, pick)
        app.rommDownloads.start(key, port.name, url, workDir, asset.id, pick.fileName)
        step = RommStep.Idle
    }

    // A finished download goes on as a picked file.
    LaunchedEffect(download?.status) {
        val done = download?.status as? RommDownloads.Status.Done ?: return@LaunchedEffect
        onFile(done.file, download.fileName)
        app.rommDownloads.clear(key)
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val st = download?.status) {
            is RommDownloads.Status.Running -> {
                val fraction = st.total?.takeIf { it > 0 }?.let { st.bytes.toFloat() / it }
                Text(stringResource(R.string.romm_downloading, download.fileName), style = MaterialTheme.typography.bodySmall)
                if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                val left = st.total?.let { t -> if (st.bytesPerSecond > 0) (t - st.bytes) / st.bytesPerSecond else null }
                Text(
                    listOfNotNull(
                        Formatter.formatShortFileSize(context, st.bytes) + (st.total?.let { " / " + Formatter.formatShortFileSize(context, it) } ?: ""),
                        st.bytesPerSecond.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) + "/s" },
                        left?.let { DateUtils.formatElapsedTime(it) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.rommDownloads.pause(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_pause)) }
                    TextButton(onClick = { app.rommDownloads.cancel(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
                return@Column
            }
            RommDownloads.Status.Queued -> {
                Text(stringResource(R.string.romm_dl_queued), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
                return@Column
            }
            is RommDownloads.Status.Paused -> {
                Text(stringResource(R.string.romm_paused, download.fileName), style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.rommDownloads.resume(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_resume)) }
                    TextButton(onClick = { app.rommDownloads.cancel(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
                return@Column
            }
            is RommDownloads.Status.NoSpace -> Text(stringResource(R.string.romm_no_space, Formatter.formatShortFileSize(context, st.neededBytes)),
                color = MaterialTheme.colorScheme.error)
            is RommDownloads.Status.Failed -> FailureText(st.why) { showingSettings = true }
            else -> Unit
        }

        when (val s = step) {
            RommStep.Idle -> Unit
            RommStep.Searching -> {
                Text(stringResource(R.string.romm_searching), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is RommStep.Found -> {
                Text(stringResource(R.string.romm_found, s.pick.rom.title, sizeText(context, s.pick.sizeBytes)), color = OkGreenRomm)
                OutlinedButton(onClick = { fetch(s.pick, exact = true) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_bring)) }
            }
            is RommStep.Candidates -> {
                Text(stringResource(R.string.romm_candidates), style = MaterialTheme.typography.bodySmall)
                s.picks.forEach { pick -> Candidate(pick, otherPlatform(pick, slugs)) { fetch(pick, exact = false) } }
            }
            is RommStep.NotFound -> Text(stringResource(R.string.romm_not_found, s.term, s.platform), style = MaterialTheme.typography.bodySmall)
            is RommStep.NoPlatform -> Text(stringResource(R.string.romm_no_platform, s.platform), style = MaterialTheme.typography.bodySmall)
            is RommStep.Failed -> FailureText(s.why) { showingSettings = true }
        }

        otherName?.let { text ->
            OutlinedTextField(value = text, onValueChange = { otherName = it }, singleLine = true,
                label = { Text(stringResource(R.string.romm_other_name)) }, modifier = Modifier.fillMaxWidth().freesSecondScreen())
            OutlinedButton(onClick = { search(text.trim()); otherName = null }, enabled = text.isNotBlank(), modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.romm_search))
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (remembered != null && step == RommStep.Idle) {
                OutlinedButton(onClick = {
                    val c = app.romm.connection.value ?: return@OutlinedButton
                    app.rommDownloads.start(key, port.name, app.rommSource.contentUrl(c.url, remembered), workDir, asset.id, remembered.fileName)
                }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_take_size, sizeText(context, remembered.sizeBytes))) }
                TextButton(onClick = { search() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_search_other)) }
            } else if (step == RommStep.Idle || step is RommStep.Failed) {
                OutlinedButton(onClick = { search() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_bring_from)) }
            }
            val missed = step
            if (slugs.isNotEmpty() && (missed is RommStep.NoPlatform || missed is RommStep.NotFound && missed.platform != allPlatforms)) {
                OutlinedButton(onClick = { search((missed as? RommStep.NotFound)?.term, everywhere = true) }, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.romm_search_everywhere))
                }
            }
            if (step is RommStep.NotFound || step is RommStep.Candidates) {
                TextButton(onClick = { otherName = (step as? RommStep.NotFound)?.term ?: (step as? RommStep.Candidates)?.term ?: port.game },
                    modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_other_name)) }
            }
        }
    }
    if (showingSettings) GameSourcesDialog(onDismiss = { showingSettings = false })
}

@Composable
private fun FailureText(why: RommResult<Nothing>, openSettings: () -> Unit) {
    when (why) {
        RommResult.Unauthorized, RommResult.Forbidden -> {
            Text(stringResource(R.string.romm_rejected), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = openSettings, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
        }
        RommResult.Unreachable, RommResult.BadCertificate -> Text(stringResource(R.string.romm_unreachable), color = MaterialTheme.colorScheme.error)
        else -> Text(stringResource(R.string.romm_err_failed), color = MaterialTheme.colorScheme.error)
    }
}

/** The name of [pick]'s platform when it isn't one of the port's ([slugs]). */
@Composable
private fun otherPlatform(pick: RommPick, slugs: List<String>): String? {
    val slug = pick.rom.platformSlug?.takeIf { s -> slugs.isNotEmpty() && slugs.none { it.equals(s, ignoreCase = true) } } ?: return null
    val id = LocalPlatformRomm.current.entries.firstOrNull { (_, names) -> names.any { it.equals(slug, ignoreCase = true) } }?.key
    return if (id != null) platformName(id) else slug
}

/** One game of the player's RomM to choose: cover, name, [platform] (when it isn't the port's), regions, revision and size. */
@Composable
private fun Candidate(pick: RommPick, platform: String?, onPick: () -> Unit) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val connection by app.romm.connection.collectAsStateWithLifecycle()
    val loader = remember(context) {
        ImageLoader.Builder(context).components { add(OkHttpNetworkFetcherFactory(callFactory = { RommHttp.client })) }.build()
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).focusRing(RoundedCornerShape(8.dp)).clickable(onClick = onPick),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val cover = pick.rom.pathCoverSmall
        val c = connection
        if (cover != null && c != null) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(if (cover.startsWith("http")) cover else c.url + "/" + cover.trimStart('/'))
                    .httpHeaders(NetworkHeaders.Builder().set("Authorization", "Bearer ${c.token}").build())
                    .build(),
                imageLoader = loader,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(pick.rom.title, style = MaterialTheme.typography.bodyMedium)
            Text(
                listOfNotNull(platform, pick.rom.regions.joinToString().ifEmpty { null }, pick.rom.revision?.ifEmpty { null },
                    pick.file?.fileName, sizeText(context, pick.sizeBytes)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun sizeText(context: android.content.Context, bytes: Long) = Formatter.formatShortFileSize(context, bytes)

private val OkGreenRomm = androidx.compose.ui.graphics.Color(0xFF2E7D32)

/**
 * "Your RomM has the ROM": what Recompa found by hash after the port was installed, with Bring it
 * (the same download as Bring from RomM, in this card) and Not now (not shown again for this port).
 */
@Composable
fun RommSuggestion(port: Port, asset: Asset, workDir: File) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val connection by app.romm.connection.collectAsStateWithLifecycle()
    val choices by app.rommChoices.choices.collectAsStateWithLifecycle()
    val downloads by app.rommDownloads.items.collectAsStateWithLifecycle()
    val key = "${port.id}/${asset.id}"
    val suggestion = choices[key]?.takeIf { it.suggested } ?: return
    val c = connection ?: return
    if (downloads[key] != null) return
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(R.string.romm_suggest, suggestion.name, suggestion.acceptedLabel ?: suggestion.fileName), color = OkGreenRomm)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = {
                app.rommChoices.set(port.id, asset.id, suggestion.copy(suggested = false))
                app.rommDownloads.start(key, port.name, app.rommSource.contentUrl(c.url, suggestion), workDir, asset.id, suggestion.fileName)
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_take_size, sizeText(context, suggestion.sizeBytes))) }
            TextButton(onClick = { app.rommChoices.dismiss(port.id) }, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.romm_not_now))
            }
        }
    }
}
