package io.github.kalasyan.recompa.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.DeliveryMode
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.sources.GameDownloads
import io.github.kalasyan.recompa.steam.SteamConnect
import io.github.kalasyan.recompa.steam.SteamDownloads
import io.github.kalasyan.recompa.steam.SteamException
import io.nayuki.qrcodegen.QrCode
import kotlinx.coroutines.launch
import java.util.Locale

/** Accounts and sources > Steam: sign in by QR (or name and password), see the account, refresh, sign out. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SteamSection() {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val login by app.steam.login.collectAsStateWithLifecycle()
    val games by app.steam.library.collectAsStateWithLifecycle()
    val connect = app.steamConnect
    val step by connect.step.collectAsStateWithLifecycle()
    val problem by connect.problem.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    Text("Steam", style = MaterialTheme.typography.titleMedium)
    problem?.let { Text(steamProblem(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    val current = login
    if (current != null && step !is SteamConnect.Step.Qr && step !is SteamConnect.Step.Credentials && step !is SteamConnect.Step.Code) {
        if (current.expired) Text(stringResource(R.string.steam_expired), color = MaterialTheme.colorScheme.error)
        Text(stringResource(R.string.steam_connected, current.accountName, games.size))
        val refreshed = stringResource(R.string.steam_library_updated)
        val failed = stringResource(R.string.steam_err_unreachable)
        val signedOut = stringResource(R.string.steam_signed_out)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (current.expired) {
                TextButton(onClick = { note = null; connect.startQr() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_reconnect)) }
            } else {
                TextButton(onClick = {
                    scope.launch { note = runCatching { app.steam.refreshLibrary() }.fold({ refreshed }, { failed }) }
                }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_refresh)) }
            }
            TextButton(onClick = {
                scope.launch {
                    app.steam.signOut()
                    app.sourceMatches.updateSteam(emptyList(), emptySet())
                    io.github.kalasyan.recompa.steam.SteamLibraryWorker.cancel(context)
                    note = signedOut
                }
            }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_out)) }
        }
        return
    }

    when (val s = step) {
        SteamConnect.Step.Idle, is SteamConnect.Step.Done -> {
            Text(stringResource(R.string.steam_help), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { note = null; connect.startQr() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_in_qr)) }
                TextButton(onClick = { connect.showCredentials() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_in_password)) }
            }
        }
        SteamConnect.Step.Starting, SteamConnect.Step.Finishing -> LinearProgressIndicator(Modifier.fillMaxWidth())
        is SteamConnect.Step.Qr -> {
            val bitmap = remember(s.url) { qrImage(s.url) }
            Image(bitmap.asImageBitmap(), contentDescription = null, filterQuality = FilterQuality.None,
                modifier = Modifier.size(220.dp).background(Color.White).padding(8.dp))
            Text(stringResource(R.string.steam_qr_help), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { connect.showCredentials() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_in_password)) }
                TextButton(onClick = { connect.cancel() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
            }
        }
        SteamConnect.Step.Credentials -> {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.steam_account_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.steam_password)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.steam_password_note), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = { connect.startCredentials(name, password); password = "" }, enabled = name.isNotBlank() && password.isNotEmpty(),
                    modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_sign_in)) }
                TextButton(onClick = { connect.cancel() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
            }
        }
        is SteamConnect.Step.Code -> {
            Text(
                if (s.email != null) stringResource(R.string.steam_code_email, s.email.ifEmpty { "…" }) else stringResource(R.string.steam_code_app),
                style = MaterialTheme.typography.bodySmall,
            )
            if (s.wrongBefore) Text(stringResource(R.string.steam_code_wrong), color = MaterialTheme.colorScheme.error)
            OutlinedTextField(code, { code = it.uppercase(Locale.ROOT) }, label = { Text(stringResource(R.string.steam_code)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth())
            OutlinedButton(onClick = { connect.submitCode(code); code = "" }, enabled = code.isNotBlank(), modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.steam_sign_in))
            }
        }
        SteamConnect.Step.ApproveInApp -> {
            Text(stringResource(R.string.steam_approve), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun steamProblem(p: SteamConnect.Problem): String = stringResource(
    when (p) {
        SteamConnect.Problem.UNREACHABLE -> R.string.steam_err_unreachable
        SteamConnect.Problem.DENIED -> R.string.steam_err_denied
        SteamConnect.Problem.EXPIRED -> R.string.steam_err_expired
        SteamConnect.Problem.WRONG_PASSWORD -> R.string.steam_err_password
        SteamConnect.Problem.RATE_LIMITED -> R.string.steam_err_limit
        SteamConnect.Problem.FAILED -> R.string.steam_err_failed
    },
)

private fun qrImage(text: String): Bitmap {
    val qr = QrCode.encodeText(text, QrCode.Ecc.MEDIUM)
    val border = 2
    val size = qr.size + border * 2
    val pixels = IntArray(size * size) { i ->
        val x = i % size - border
        val y = i / size - border
        if (x in 0 until qr.size && y in 0 until qr.size && qr.getModule(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/** Whether [port]'s game is in the player's Steam library. */
@Composable
fun inSteam(port: Port): Boolean {
    val context = LocalContext.current
    val sources by remember(context) { (context.applicationContext as RecompaApplication).sourceMatches.sources }.collectAsStateWithLifecycle()
    return port.id in sources["steam"].orEmpty()
}

/**
 * "Download from Steam · size" on a file's card, when the player owns the game on Steam: the plan
 * is made first (to tell the size), then the files go to the games folder under Steam's own folder
 * name, and the port is told where they are.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SteamTake(port: Port, asset: Asset) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    if (!inSteam(port)) return
    val login by app.steam.login.collectAsStateWithLifecycle()
    val folder by app.prefs.gamesFolder.collectAsStateWithLifecycle()
    val downloads by app.gameDownloads.items.collectAsStateWithLifecycle()
    val key = "${port.id}/${asset.id}"
    val item = downloads[key]?.takeIf { it.plan.source == "steam" }
    val scope = rememberCoroutineScope()
    var planned by remember(key) { mutableStateOf<SteamDownloads.Planned?>(null) }
    var error by remember(key) { mutableStateOf<SteamException.Reason?>(null) }
    var planning by remember(key) { mutableStateOf(false) }
    var showingSettings by remember { mutableStateOf(false) }
    val language = remember { Locale.getDefault().toLanguageTag() }

    LaunchedEffect(key, login) {
        if (login == null || login?.expired == true || item != null) return@LaunchedEffect
        planning = true
        error = null
        planned = try {
            app.steamDownloads.plan(port, null, asset, language)
        } catch (e: SteamException) {
            error = e.reason
            null
        } catch (e: Exception) {
            error = SteamException.Reason.FAILED
            null
        }
        planning = false
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (login?.expired == true) {
            Text(stringResource(R.string.steam_expired), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { showingSettings = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
        }
        when (val st = item?.status) {
            is GameDownloads.Status.Running -> {
                val fraction = st.total?.takeIf { it > 0 }?.let { st.bytes.toFloat() / it }
                Text(stringResource(R.string.steam_downloading), style = MaterialTheme.typography.bodySmall)
                if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
                val left = st.total?.let { t -> if (st.bytesPerSecond > 0) (t - st.bytes) / st.bytesPerSecond else null }
                Text(listOfNotNull(
                    Formatter.formatShortFileSize(context, st.bytes) + (st.total?.let { " / " + Formatter.formatShortFileSize(context, it) } ?: ""),
                    st.bytesPerSecond.takeIf { it > 0 }?.let { Formatter.formatShortFileSize(context, it) + "/s" },
                    left?.let { DateUtils.formatElapsedTime(it) },
                ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.gameDownloads.pause(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_pause)) }
                    TextButton(onClick = { app.gameDownloads.cancel(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
                return@Column
            }
            GameDownloads.Status.Queued -> { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
            is GameDownloads.Status.Paused -> {
                Text(stringResource(R.string.steam_paused), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { app.gameDownloads.resume(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_resume)) }
                    TextButton(onClick = { app.gameDownloads.cancel(key) }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.cancel)) }
                }
                return@Column
            }
            GameDownloads.Status.Done -> {
                val target = item.target as? GameDownloads.Target.Tree
                Text(stringResource(R.string.steam_done), color = Color(0xFF2E7D32))
                if (target != null && asset.delivery.mode != DeliveryMode.SHARED_FOLDER) {
                    Text(stringResource(R.string.gn_pick_path, gamesFolderLabel(context, target.uri.toUri()) + " > " + target.base),
                        style = MaterialTheme.typography.bodySmall)
                }
                return@Column
            }
            is GameDownloads.Status.NoSpace -> Text(stringResource(R.string.romm_no_space, Formatter.formatShortFileSize(context, st.neededBytes)),
                color = MaterialTheme.colorScheme.error)
            is GameDownloads.Status.Failed -> Text(stringResource(if (st.badHash) R.string.steam_err_hash else R.string.steam_err_download),
                color = MaterialTheme.colorScheme.error)
            else -> Unit
        }
        error?.let { Text(stringResource(steamReason(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        if (planning) {
            Text(stringResource(R.string.steam_planning), style = MaterialTheme.typography.bodySmall)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val p = planned ?: return@Column
        if (folder == null) {
            Text(stringResource(R.string.steam_need_folder), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { showingSettings = true }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.sources_title)) }
            return@Column
        }
        val size = Formatter.formatShortFileSize(context, p.plan.totalBytes ?: 0)
        OutlinedButton(onClick = {
            scope.launch {
                app.steam.recordInstall(steamIdOf(port) ?: 0, p.buildId, p.manifests)
                app.gameDownloads.start(p.plan, GameDownloads.Target.Tree(folder!!, p.installdir))
            }
        }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.steam_download, size)) }
    }
    if (showingSettings) GameSourcesDialog(onDismiss = { showingSettings = false })
}

private fun steamIdOf(port: Port): Int? = port.steam?.appid?.toInt()

private fun steamReason(r: SteamException.Reason): Int = when (r) {
    SteamException.Reason.UNREACHABLE -> R.string.steam_err_unreachable
    SteamException.Reason.SIGNED_OUT -> R.string.steam_expired
    SteamException.Reason.NOT_OWNED -> R.string.steam_err_not_owned
    SteamException.Reason.PASSWORD_BRANCH -> R.string.steam_err_branch
    SteamException.Reason.NO_DEPOTS -> R.string.steam_err_depots
    SteamException.Reason.RATE_LIMITED -> R.string.steam_err_limit
    SteamException.Reason.FAILED -> R.string.steam_err_failed
}
