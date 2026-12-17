package io.github.kalasyan.recompa.ui

import android.graphics.Bitmap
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import android.text.format.DateUtils
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.romm.RommUrl
import io.github.kalasyan.recompa.sources.RommConnect
import io.nayuki.qrcodegen.QrCode
import kotlinx.coroutines.launch

/**
 * Settings > Game sources > RomM server: connect (check the address, then pair by QR, code or
 * token), see the connection, test it and disconnect. The token is never shown again once saved.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RommSection() {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as RecompaApplication }
    val connect = app.rommConnect
    val step by connect.step.collectAsStateWithLifecycle()
    val problem by connect.problem.collectAsStateWithLifecycle()
    val connection by app.romm.connection.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }

    Text(stringResource(R.string.sources_romm), style = MaterialTheme.typography.titleMedium)
    problem?.let { Text(problemText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

    when (val s = step) {
        RommConnect.Step.Connected -> {
            val c = connection
            if (c == null) {
                LaunchedEffect(Unit) { connect.reset() }
                return
            }
            val host = RommUrl.host(c.url)
            Text(
                if (c.username != null) stringResource(R.string.romm_connected, host, c.username, c.version)
                else stringResource(R.string.romm_connected_nouser, host, c.version),
            )
            val ok = stringResource(R.string.romm_test_ok)
            val bad = stringResource(R.string.romm_test_fail)
            val revokeToo = stringResource(R.string.romm_revoke_too)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { scope.launch { note = if (connect.test()) ok else bad } }, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.romm_test))
                }
                TextButton(
                    onClick = {
                        scope.launch {
                            note = if (app.romm.disconnect()) null else revokeToo
                            app.sourceMatches.clearRomm()
                            connect.reset()
                        }
                    },
                    modifier = Modifier.focusRing(),
                ) { Text(stringResource(R.string.romm_disconnect)) }
            }
        }
        RommConnect.Step.EnterUrl, RommConnect.Step.Checking -> {
            Text(stringResource(R.string.romm_connect_title), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.romm_url_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().freesSecondScreen(),
            )
            if (s == RommConnect.Step.Checking) {
                Text(stringResource(R.string.romm_checking), style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                OutlinedButton(onClick = { note = null; connect.check(url) }, enabled = url.isNotBlank(), modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.romm_check))
                }
            }
        }
        is RommConnect.Step.CleartextWarning -> {
            Text(stringResource(R.string.romm_cleartext_warning, RommUrl.host(s.url)), color = MaterialTheme.colorScheme.error)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { connect.check(s.url, acceptCleartext = true) }, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.romm_continue_anyway))
                }
                TextButton(onClick = { connect.back() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_back)) }
            }
        }
        is RommConnect.Step.Pair -> {
            when (s.mode) {
                RommConnect.PairMode.QR -> {
                    val qr = s.qr
                    if (qr == null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        val bitmap = remember(qr.link) { qrBitmap(qr.link) }
                        Image(
                            bitmap.asImageBitmap(),
                            contentDescription = null,
                            filterQuality = FilterQuality.None,
                            modifier = Modifier.size(220.dp).background(Color.White).padding(8.dp),
                        )
                        Text(stringResource(R.string.romm_qr_help, qr.link, qr.userCode), style = MaterialTheme.typography.bodySmall)
                        Text(qr.userCode, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace)
                        Text(stringResource(R.string.romm_qr_left, DateUtils.formatElapsedTime(qr.secondsLeft.toLong())),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                RommConnect.PairMode.CODE -> {
                    Text(stringResource(R.string.romm_code_help), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text(stringResource(R.string.romm_code_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                        modifier = Modifier.fillMaxWidth().freesSecondScreen(),
                    )
                    OutlinedButton(onClick = { connect.pairWithCode(s.url, s.version, code) }, enabled = code.isNotBlank(),
                        modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_pair)) }
                }
                RommConnect.PairMode.TOKEN -> {
                    Text(stringResource(R.string.romm_token_help), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text(stringResource(R.string.romm_token_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().freesSecondScreen(),
                    )
                    OutlinedButton(onClick = { connect.pairWithToken(s.url, s.version, token); token = "" }, enabled = token.isNotBlank(),
                        modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_connect)) }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (s.mode != RommConnect.PairMode.QR && s.version.hasDeviceFlow) {
                    TextButton(onClick = { connect.choose(s.url, s.version, RommConnect.PairMode.QR) }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.romm_use_qr))
                    }
                }
                if (s.mode != RommConnect.PairMode.CODE) {
                    TextButton(onClick = { connect.choose(s.url, s.version, RommConnect.PairMode.CODE) }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.romm_use_code))
                    }
                }
                if (s.mode != RommConnect.PairMode.TOKEN) {
                    TextButton(onClick = { connect.choose(s.url, s.version, RommConnect.PairMode.TOKEN) }, modifier = Modifier.focusRing()) {
                        Text(stringResource(R.string.romm_paste_token))
                    }
                }
                TextButton(onClick = { connect.back() }, modifier = Modifier.focusRing()) { Text(stringResource(R.string.romm_back)) }
            }
        }
        RommConnect.Step.Finishing -> LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun problemText(problem: RommConnect.Problem): String = when (problem) {
    is RommConnect.Problem.Unreachable -> stringResource(R.string.romm_err_unreachable, problem.host)
    RommConnect.Problem.Certificate -> stringResource(R.string.romm_err_certificate)
    RommConnect.Problem.NotRomm -> stringResource(R.string.romm_err_not_romm)
    is RommConnect.Problem.TooOld -> stringResource(R.string.romm_err_too_old, problem.version)
    RommConnect.Problem.BadUrl -> stringResource(R.string.romm_err_bad_url)
    RommConnect.Problem.CodeExpired -> stringResource(R.string.romm_err_code_expired)
    RommConnect.Problem.Denied -> stringResource(R.string.romm_err_denied)
    RommConnect.Problem.TooManyTries -> stringResource(R.string.romm_err_too_many)
    RommConnect.Problem.BadToken -> stringResource(R.string.romm_err_bad_token)
    RommConnect.Problem.Failed -> stringResource(R.string.romm_err_failed)
}

/** A QR code of [text], one pixel per module (scaled up without smoothing when drawn). */
private fun qrBitmap(text: String): Bitmap {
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
