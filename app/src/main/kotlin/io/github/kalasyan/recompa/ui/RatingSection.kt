package io.github.kalasyan.recompa.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.kalasyan.recompa.R
import io.github.kalasyan.recompa.RecompaApplication
import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Rating
import io.github.kalasyan.recompa.ui.theme.Accent
import io.github.kalasyan.recompa.ui.theme.LocalPalette
import java.text.NumberFormat
import kotlin.math.roundToInt

/** A decimal with one digit, with the language's separator (4,3 in Spanish). */
internal fun starText(value: Double): String = NumberFormat.getNumberInstance().apply {
    maximumFractionDigits = 1
    minimumFractionDigits = 1
}.format(value)

/** Five stars with the whole part of [avg] filled, for a read-only average. */
internal fun starRow(avg: Double): String {
    val filled = avg.roundToInt().coerceIn(0, 5)
    return "★".repeat(filled) + "☆".repeat(5 - filled)
}

/**
 * Players' stars for the picked version: the average, the histogram, this phone's vote (which
 * works offline, kept until it can be sent) and the known issues of that version. Also where a
 * player reports a bug.
 */
@Composable
fun RatingSection(item: PortItem, fork: Fork) {
    val port = item.port
    val context = LocalContext.current
    val app = context.applicationContext as RecompaApplication
    val store = remember(app) { app.votes }
    val votes by store.votes.collectAsStateWithLifecycle()
    val mine = votes[fork.repo.lowercase()]
    val catalog: CatalogViewModel = viewModel()
    val feedbackUrls = LocalFeedbackUrls.current
    val manager = rememberInstallManager()
    val revision by manager.revision.collectAsStateWithLifecycle()
    val installed = remember(port, fork, revision) { manager.status(port, fork).installed }
    val installedTag = remember(port, fork, revision) { manager.installedTag(port, fork) }
    val rating = fork.rating
    val portRating = port.rating
    var bugOpen by rememberSaveable { mutableStateOf(false) }
    val canVote = installed || mine != null

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (rating != null && rating.n >= 1) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (rating.shown) starText(rating.avg) else "–",
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(starRow(rating.avg), style = MaterialTheme.typography.titleMedium, color = Accent)
                    Text(
                        pluralStringResource(R.plurals.rating_this_version, rating.n, rating.n),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Histogram(rating)
        } else {
            Text(
                pluralStringResource(R.plurals.rating_this_version, 0, 0),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (port.forks.size > 1 && portRating != null && portRating.n >= 1) {
            Text(
                stringResource(R.string.rating_all_versions, starText(portRating.avg), portRating.n),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Text(stringResource(R.string.rating_yours), style = MaterialTheme.typography.titleSmall)
        Row {
            (1..5).forEach { star ->
                val filled = (mine?.stars ?: 0) >= star
                IconButton(
                    onClick = { if (canVote) catalog.vote(port, fork, star) },
                    enabled = canVote,
                    modifier = Modifier.size(48.dp).focusRing(),
                ) {
                    Icon(
                        if (filled) Icons.Filled.Star else Icons.Outlined.Star,
                        contentDescription = pluralStringResource(R.plurals.rating_star_cd, star, star),
                        tint = if (filled) Accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    )
                }
            }
        }
        if (!canVote) {
            Text(
                stringResource(R.string.rating_install_first),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (mine?.pending == true) {
            Text(stringResource(R.string.rating_pending), style = MaterialTheme.typography.bodySmall)
        }
        if ((mine?.stars ?: 0) > 0) {
            TextButton(onClick = { catalog.vote(port, fork, 0) }, modifier = Modifier.focusRing()) {
                Text(stringResource(R.string.rating_remove))
            }
        }

        if (fork.knownIssues.isNotEmpty()) {
            Text(stringResource(R.string.known_issues), style = MaterialTheme.typography.titleSmall)
            fork.knownIssues.forEach { issue ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp))
                    Text(issue.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        OutlinedButton(
            onClick = { bugOpen = true },
            modifier = Modifier.padding(top = 8.dp).focusRing(),
        ) { Text(stringResource(R.string.bug_report)) }
        Text(
            stringResource(R.string.bug_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (bugOpen) {
        BugDialog(
            port = port,
            fork = fork,
            installedTag = installedTag,
            feedbackUrls = feedbackUrls,
            onDismiss = { bugOpen = false },
        )
    }
}

/** The five rows of per-star counts (5 stars at the top), each as a bar and its number. */
@Composable
private fun Histogram(rating: Rating) {
    val max = (rating.hist.maxOrNull() ?: 0).coerceAtLeast(1)
    val shape = RoundedCornerShape(LocalPalette.current.corner)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        (5 downTo 1).forEach { stars ->
            val count = rating.hist.getOrNull(stars - 1) ?: 0
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$stars ★", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(42.dp))
                Box(
                    Modifier.weight(1f).height(10.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, shape),
                ) {
                    Box(
                        Modifier.fillMaxWidth(count.toFloat() / max).fillMaxHeight()
                            .background(Accent, shape),
                    )
                }
                Text(
                    count.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(44.dp),
                )
            }
        }
    }
}
