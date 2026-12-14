package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.content.edit
import io.github.kalasyan.recompa.core.catalog.CatalogParser
import io.github.kalasyan.recompa.core.romm.RommSuggest
import io.github.kalasyan.recompa.data.RommAccount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * When a port is installed for the first time, looks quietly (by hash, 15 s at most) for its files
 * on the player's RomM; what it finds shows on the port's page as "Your RomM has the ROM". No
 * system notification, no error shown, and the same port is looked at once a day at most.
 */
class RommSuggester(
    private val context: Context,
    private val account: RommAccount,
    private val source: RommSource,
    private val choices: RommChoices,
    private val matches: SourceMatchStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = context.getSharedPreferences("romm_suggest", Context.MODE_PRIVATE)

    fun onFirstInstall(portId: String) {
        scope.launch {
            runCatching { withTimeoutOrNull(RommSuggest.TIMEOUT_MS) { check(portId) } }
        }
    }

    private fun check(portId: String) {
        val index = runCatching { CatalogParser.parse(File(context.filesDir, "catalog/index.json").readText()) }.getOrNull() ?: return
        val port = index.ports.firstOrNull { it.id == portId } ?: return
        val chosen = choices.choices.value.keys.filter { it.startsWith("$portId/") }.map { it.substringAfter('/') }.toSet()
        val eligible = RommSuggest.eligible(port, chosen)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(portId, -1).takeIf { it >= 0 }
        if (!RommSuggest.shouldCheck(account.connection.value != null, choices.isDismissed(portId), last, now, eligible)) return
        prefs.edit { putLong(portId, now) }
        val lookup = source.lookup() ?: return
        val platform = index.platforms.firstOrNull { it.id == port.originalPlatform }
        val found = RommSuggest.find(port, eligible, platform?.romm.orEmpty(), platform?.name ?: port.originalPlatform, lookup)
        for (f in found) {
            val pick = f.match.pick
            choices.set(portId, f.asset.id, RommChoices.Choice(pick.rom.id, pick.file?.id, pick.rom.title, pick.fileName, pick.sizeBytes,
                sha1 = f.match.sha1, suggested = true, acceptedLabel = f.acceptedLabel))
        }
        if (found.isNotEmpty()) matches.markRomm(portId, true)
    }
}
