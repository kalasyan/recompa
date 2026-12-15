package io.github.kalasyan.recompa.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.catalog.PortSuggestion
import io.github.kalasyan.recompa.data.FeedbackClient
import io.github.kalasyan.recompa.data.FeedbackResult
import kotlinx.coroutines.launch

/**
 * Lets players suggest a port for the catalog: they paste its repository (GitHub, GitLab, Codeberg...) and Recompa
 * sends it through the catalog's feedback endpoint, no GitHub account needed. If no endpoint
 * answers, it opens the suggestion form on the website instead. Either
 * way the catalog maintainer approves it from the private admin panel.
 */
@Composable
fun SuggestPortDialog(ports: List<Port>, initialGame: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var url by rememberSaveable { mutableStateOf("") }
    var game by rememberSaveable { mutableStateOf(initialGame) }
    var notes by rememberSaveable { mutableStateOf("") }
    var tried by rememberSaveable { mutableStateOf(false) }
    var sending by rememberSaveable { mutableStateOf(false) }
    var failure by rememberSaveable { mutableStateOf<String?>(null) }
    val feedbackUrls = LocalFeedbackUrls.current
    val scope = rememberCoroutineScope()
    val sentText = stringResource(R.string.suggest_sent)
    val messages = feedbackMessages()

    val repo = PortSuggestion.repoFromUrl(url)
    val existing = repo?.let { PortSuggestion.portWithRepo(it, ports) }
    val problem = when {
        repo == null && (tried || url.isNotBlank() && "/" in url) -> stringResource(R.string.suggest_bad_url)
        existing != null -> stringResource(R.string.suggest_already, existing.name)
        else -> null
    }

    fun send() {
        if (repo == null || existing != null) return
        if (feedbackUrls.isEmpty()) {
            context.startSafely(Intent(Intent.ACTION_VIEW, Uri.parse("https://recompa.app/sugerir/")))
            onDismiss()
            return
        }
        sending = true
        failure = null
        scope.launch {
            val sent = FeedbackClient(feedbackUrls).sendSuggestion(repo, game.trim(), notes.trim())
            sending = false
            if (sent == FeedbackResult.Sent) {
                Toast.makeText(context, sentText, Toast.LENGTH_LONG).show()
                onDismiss()
            } else {
                failure = messages(sent)
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!sending) onDismiss() },
        title = { Text(stringResource(R.string.suggest_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.suggest_help), style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.suggest_url)) },
                    placeholder = { Text("https://github.com/…") },
                    isError = problem != null,
                    supportingText = problem?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().freesSecondScreen(),
                )
                OutlinedTextField(
                    value = game,
                    onValueChange = { game = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.suggest_game)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().freesSecondScreen(),
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(stringResource(R.string.suggest_notes)) },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth().freesSecondScreen(),
                )
                if (feedbackUrls.isEmpty()) {
                    Text(
                        stringResource(R.string.suggest_web_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                failure?.let { message ->
                    Text(message, color = MaterialTheme.colorScheme.error)
                    if (repo != null) {
                        TextButton(
                            onClick = { send() },
                            modifier = Modifier.focusRing(),
                        ) { Text(stringResource(R.string.feedback_retry)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !sending,
                onClick = {
                    tried = true
                    send()
                },
                modifier = Modifier.focusRing(),
            ) {
                Text(
                    stringResource(
                        when {
                            feedbackUrls.isEmpty() -> R.string.suggest_send
                            sending -> R.string.feedback_sending
                            else -> R.string.feedback_send
                        },
                    ),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !sending, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

