package io.github.kalasyan.recompa.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kalasyan.recompa.BuildConfig
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.device.AbiChoice
import io.github.kalasyan.recompa.data.AndroidDevice
import io.github.kalasyan.recompa.data.BugCategory
import io.github.kalasyan.recompa.data.BugReport
import io.github.kalasyan.recompa.data.FeedbackClient
import io.github.kalasyan.recompa.data.FeedbackResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val categories = listOf(
    BugCategory.CRASH_START to R.string.bug_cat_crash_start,
    BugCategory.CRASH_PLAY to R.string.bug_cat_crash_play,
    BugCategory.GRAPHICS to R.string.bug_cat_graphics,
    BugCategory.AUDIO to R.string.bug_cat_audio,
    BugCategory.CONTROLS to R.string.bug_cat_controls,
    BugCategory.PERFORMANCE to R.string.bug_cat_performance,
    BugCategory.SECOND_SCREEN to R.string.bug_cat_second_screen,
    BugCategory.FILES to R.string.bug_cat_files,
    BugCategory.INSTALL to R.string.bug_cat_install,
    BugCategory.LISTING to R.string.bug_cat_listing,
    BugCategory.LANGUAGE to R.string.bug_cat_language,
    BugCategory.SCREEN to R.string.bug_cat_screen,
    BugCategory.RECOMPA to R.string.bug_cat_recompa,
    BugCategory.SAVES to R.string.bug_cat_saves,
    BugCategory.OTHER to R.string.bug_cat_other,
)

private const val MIN_DESCRIPTION = 15

/**
 * A private bug report about [fork]: category, what happened and (if the player agrees) the
 * device data that would be sent. The draft lives in the view model, so closing the dialog by
 * accident or rotating the screen doesn't lose it. On success it offers the same report as an
 * issue in the port's repository.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BugDialog(
    port: Port,
    fork: Fork,
    installedTag: String?,
    feedbackUrls: List<String>,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val catalog: CatalogViewModel = viewModel()
    val draft = remember(port.id) { catalog.bugDraft(port.id) }
    val scope = rememberCoroutineScope()
    val abis = deviceAbis()
    val info = remember(fork, abis) {
        val installedAbi = fork.release?.let { AbiChoice.assetFor(it, abis) }?.abis?.firstOrNull()
        AndroidDevice.bugInfo(context, installedAbi)
    }
    var category by rememberSaveable { mutableStateOf(draft?.category) }
    var description by rememberSaveable { mutableStateOf(draft?.description.orEmpty()) }
    var version by rememberSaveable { mutableStateOf(draft?.version ?: installedTag.orEmpty()) }
    var includeDevice by rememberSaveable { mutableStateOf(draft?.includeDevice ?: true) }
    var sending by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var failure by rememberSaveable { mutableStateOf<String?>(null) }
    var sent by rememberSaveable { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    val tooMany = stringResource(R.string.feedback_too_many)
    val failedText = stringResource(R.string.bug_err_failed)
    val sentText = stringResource(R.string.bug_sent)

    LaunchedEffect(Unit) {
        // Wait for the dialog's window to take focus, then start on the first category.
        delay(250)
        runCatching { first.requestFocus() }
    }
    LaunchedEffect(category, description, version, includeDevice) {
        catalog.saveBugDraft(port.id, BugDraft(category, description, version, includeDevice))
    }

    val deviceLine = buildString {
        append(info.device)
        append(" · Android ").append(AndroidDevice.versionName(info.android))
        info.abi?.let { append(" · ").append(it) }
        info.soc?.let { append(" · ").append(it) }
        info.ramGb?.let { append(" · ").append(it).append(" GB") }
        append(" · Recompa ").append(BuildConfig.VERSION_NAME)
    }
    val titleName = buildString {
        append(port.name)
        val tag = installedTag ?: fork.release?.tag
        when {
            tag != null -> append(" (").append(tag).append(")")
            port.forks.size > 1 -> append(" (").append(forkLabel(fork)).append(")")
        }
    }

    fun send() {
        val picked = categories.firstOrNull { it.first.key == category }?.first ?: return
        if (description.trim().length < MIN_DESCRIPTION) return
        sending = true
        failure = null
        scope.launch {
            val result = FeedbackClient(feedbackUrls).sendBug(
                BugReport(
                    port = port.id,
                    fork = fork.repo,
                    version = version.trim().ifEmpty { null },
                    category = picked,
                    description = description.trim(),
                    device = if (includeDevice) info.device else null,
                    android = if (includeDevice) info.android else null,
                    abi = if (includeDevice) info.abi else null,
                    soc = if (includeDevice) info.soc else null,
                    ramGb = if (includeDevice) info.ramGb else null,
                ),
            )
            sending = false
            when (result) {
                FeedbackResult.Sent -> {
                    catalog.clearBugDraft(port.id)
                    sent = true
                    Toast.makeText(context, sentText, Toast.LENGTH_LONG).show()
                }
                is FeedbackResult.Rejected -> failure = when (result.code) {
                    "too_many" -> tooMany
                    "bad_description" -> context.getString(R.string.bug_err_short)
                    "too_many_links" -> context.getString(R.string.bug_err_links)
                    else -> failedText
                }
                FeedbackResult.TooMany -> failure = tooMany
                else -> failure = failedText
            }
        }
    }

    fun issueUrl(): String {
        val label = categories.firstOrNull { it.first.key == category }?.second?.let { context.getString(it) }
            ?: context.getString(R.string.bug_cat_other)
        val body = buildString {
            append(description.trim())
            if (includeDevice) append("\n\n").append(deviceLine)
            append("\n\n").append(context.getString(R.string.bug_issue_extra))
        }
        return Uri.Builder()
            .scheme("https")
            .authority("github.com")
            .appendPath(fork.repo.substringBefore('/'))
            .appendPath(fork.repo.substringAfter('/'))
            .appendPath("issues")
            .appendPath("new")
            .appendQueryParameter("title", label)
            .appendQueryParameter("body", body)
            .build()
            .toString()
    }

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(stringResource(R.string.bug_title, titleName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (sent) {
                    Text(stringResource(R.string.bug_sent))
                    TextButton(
                        onClick = { context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(issueUrl()))) },
                        modifier = Modifier.focusRing(),
                    ) { Text(stringResource(R.string.bug_open_issue)) }
                } else {
                    Text(stringResource(R.string.bug_description), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        categories.forEachIndexed { index, (bugCategory, label) ->
                            FilterChip(
                                selected = category == bugCategory.key,
                                onClick = { category = bugCategory.key },
                                label = { Text(stringResource(label)) },
                                modifier = Modifier
                                    .then(if (index == 0) Modifier.focusRequester(first) else Modifier)
                                    .focusRing(),
                            )
                        }
                    }
                    val hint = when (category) {
                        BugCategory.INSTALL.key, BugCategory.RECOMPA.key -> R.string.bug_install_hint
                        BugCategory.LISTING.key -> R.string.bug_listing_hint
                        else -> null
                    }
                    if (hint != null) {
                        Text(
                            stringResource(hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (tried && category == null) {
                        Text(stringResource(R.string.report_pick_result), color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it.take(1000) },
                        label = { Text(stringResource(R.string.bug_description)) },
                        placeholder = { Text(stringResource(R.string.bug_description_hint)) },
                        supportingText = { Text("${description.length}/1000") },
                        minLines = 3,
                        isError = tried && description.trim().length < MIN_DESCRIPTION,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        modifier = Modifier.fillMaxWidth()
                            .focusRing(RoundedCornerShape(8.dp))
                            .freesSecondScreen(),
                    )
                    if (tried && description.trim().length < MIN_DESCRIPTION) {
                        Text(stringResource(R.string.bug_err_short), color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedTextField(
                        value = version,
                        onValueChange = { version = it.take(60) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.report_version)) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        modifier = Modifier.fillMaxWidth()
                            .focusRing(RoundedCornerShape(8.dp))
                            .freesSecondScreen(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = includeDevice, onCheckedChange = { includeDevice = it }, modifier = Modifier.focusRing())
                        Text(stringResource(R.string.bug_include_device))
                    }
                    Text(
                        deviceLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    failure?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = { send() }, modifier = Modifier.focusRing()) {
                            Text(stringResource(R.string.feedback_retry))
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (sent) {
                TextButton(onClick = onDismiss, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.dismiss))
                }
            } else {
                TextButton(
                    enabled = !sending,
                    onClick = {
                        tried = true
                        if (category != null && description.trim().length >= MIN_DESCRIPTION) send()
                    },
                    modifier = Modifier.focusRing(),
                ) { Text(stringResource(if (sending) R.string.feedback_sending else R.string.feedback_send)) }
            }
        },
        dismissButton = {
            if (!sent) {
                TextButton(onClick = onDismiss, enabled = !sending, modifier = Modifier.focusRing()) {
                    Text(stringResource(R.string.cancel))
                }
            }
        },
    )
}
