package io.github.kalasyan.recompa.sdk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.assets.AssetFiles
import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.rom.RomMatch
import io.github.kalasyan.recompa.core.sdk.SdkRules
import io.github.kalasyan.recompa.data.AppLanguage
import io.github.kalasyan.recompa.ui.theme.RecompaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Answers `io.github.kalasyan.recompa.sdk.action.PICK_ASSET` (case B of the protocol): a
 * port asks Recompa for one of its files.
 *
 * The caller is the package Android says started this activity for a result; it must be a
 * port of the catalog (the last one Recompa downloaded) whose installed signing certificate
 * is the one the catalog pinned. Then the file already kept for it is returned at once, or
 * the player picks their copy here and Recompa checks it like in the port's page.
 */
class PickAssetActivity : ComponentActivity() {
    private sealed interface Step {
        data object Loading : Step
        data class Pick(val portName: String, val label: String, val versions: List<String>) : Step
        data object Working : Step
        data class Problem(val text: Int, val arg: String? = null) : Step
    }

    private var step by mutableStateOf<Step>(Step.Loading)
    private var allowed: SdkRules.Refusal.Allowed? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this) { fail(SdkRules.Error.CANCELLED) }
        val caller = callingPackage
        val assetId = intent.getStringExtra(SdkRules.EXTRA_ASSET_ID)
        val app = application as RecompaApplication
        setContent {
            val style by app.prefs.style.collectAsStateWithLifecycle()
            RecompaTheme(style) { Screen() }
        }
        lifecycleScope.launch {
            val index = withContext(Dispatchers.IO) {
                runCatching { CatalogParser.parse(File(filesDir, "catalog/index.json").readText()) }.getOrNull()
            }
            if (index == null || caller == null) return@launch fail(SdkRules.Error.UNKNOWN_PORT)
            val signers = withContext(Dispatchers.IO) { SdkApps.signers(this@PickAssetActivity, caller) }
            when (val decision = SdkRules.refusal(index, caller, signers, assetId)) {
                is SdkRules.Refusal.No -> fail(decision.error)
                is SdkRules.Refusal.Allowed -> {
                    allowed = decision
                    val kept = SdkFiles(this@PickAssetActivity).kept(decision.port.id, decision.asset.id)
                    if (kept != null && SdkRules.stillAccepted(decision.asset, kept.sha1)) return@launch succeed(kept)
                    val versions = decision.asset.accepted.mapNotNull { it.label }
                    step = Step.Pick(decision.fork.name ?: decision.port.name, decision.asset.label, versions)
                }
            }
        }
    }

    @Composable
    private fun Screen() {
        val scope = rememberCoroutineScope()
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val ok = allowed ?: return@rememberLauncherForActivityResult
            if (uri == null) return@rememberLauncherForActivityResult
            val previous = step
            step = Step.Working
            scope.launch {
                step = try {
                    val app = application as RecompaApplication
                    val files = AssetFiles(app) { port -> app.storage.baseDir(app.prefs.storageFor(port.id)) }
                    when (val match = files.prepare(ok.port, ok.asset, uri)) {
                        is RomMatch.Accepted -> {
                            succeed(SdkFiles(this@PickAssetActivity).keep(ok.port.id, ok.asset.id, match, uri))
                            return@launch
                        }
                        is RomMatch.WrongVersion -> Step.Problem(R.string.sdk_pick_wrong, match.sha1)
                        is RomMatch.Unverifiable -> Step.Problem(R.string.sdk_pick_unverifiable)
                        RomMatch.BadArchive -> Step.Problem(R.string.asset_empty_zip)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SdkFiles.NoSpaceException) {
                    Step.Problem(R.string.sdk_no_space, android.text.format.Formatter.formatFileSize(this@PickAssetActivity, e.needed))
                } catch (e: Exception) {
                    if (previous is Step.Pick) Step.Problem(R.string.asset_failed) else previous
                }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Card(Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        when (val current = step) {
                            Step.Loading, Step.Working -> {
                                Text(stringResource(R.string.asset_working))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            is Step.Pick -> PickText(current)
                            is Step.Problem -> {
                                val ok = allowed
                                if (ok != null) Text(stringResource(R.string.sdk_pick_title, ok.fork.name ?: ok.port.name),
                                    style = MaterialTheme.typography.titleMedium)
                                Text(if (current.arg != null) stringResource(current.text, current.arg) else stringResource(current.text),
                                    color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (step !is Step.Loading && step !is Step.Working) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.sdk_pick_choose)) }
                                OutlinedButton(onClick = { fail(SdkRules.Error.CANCELLED) }) { Text(stringResource(R.string.sdk_pick_cancel)) }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun PickText(pick: Step.Pick) {
        Text(stringResource(R.string.sdk_pick_title, pick.portName), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.sdk_pick_help, pick.label))
        if (pick.versions.isNotEmpty()) {
            Text(stringResource(R.string.sdk_pick_versions, pick.versions.joinToString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    private fun succeed(kept: SdkFiles.Kept) {
        val files = SdkFiles(this)
        val (bundle, uris) = files.bundle(listOf(kept))
        val result = Intent()
            .setData(uris.first())
            .putExtra(SdkRules.EXTRA_ASSET_ID, kept.assetId)
            .putExtra(SdkRules.EXTRA_ASSETS, bundle)
            .putExtra(SdkRules.EXTRA_PROTOCOL, SdkRules.PROTOCOL)
        setResult(Activity.RESULT_OK, files.grant(result, uris))
        finish()
    }

    private fun fail(error: SdkRules.Error) {
        setResult(Activity.RESULT_CANCELED, Intent().putExtra(SdkRules.EXTRA_ERROR, error.code))
        finish()
    }
}
