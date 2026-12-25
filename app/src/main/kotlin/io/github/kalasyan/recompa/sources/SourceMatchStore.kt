package io.github.kalasyan.recompa.sources

import android.content.Context
import androidx.core.content.edit
import io.github.kalasyan.recompa.core.catalog.Port
import io.github.kalasyan.recompa.core.epic.EpicContent
import io.github.kalasyan.recompa.core.epic.EpicGame
import io.github.kalasyan.recompa.core.epic.EpicMatch
import io.github.kalasyan.recompa.core.sources.SourceMatches
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The ports the player can play now: their game is surely in a source (see [SourceMatches]). Kept
 * on the device from one start to the next, so the library has it before GameNative is looked at
 * again. Never sent anywhere.
 */
class SourceMatchStore(context: Context) {
    private val prefs = context.getSharedPreferences("source_matches", Context.MODE_PRIVATE)
    private val bySource = MutableStateFlow(
        SOURCES.associateWith { SourceMatches.decode(prefs.getString(it, null)) }.filterValues { it.isNotEmpty() },
    )
    private val _ready = MutableStateFlow(SourceMatches.any(bySource.value))

    /** Port ids with an exact match in any source. */
    val ready: StateFlow<Set<String>> = _ready.asStateFlow()

    /** Port ids by source id ("gamenative", "romm"), for each source's chip. */
    val sources: StateFlow<Map<String, Set<String>>> = bySource.asStateFlow()

    private val _likelyEpic = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Port ids whose game is in the player's Epic by its title alone (the catalog names no Epic
     * game): their files are offered from there, but they don't count as "You have it".
     */
    val likelyEpic: StateFlow<Set<String>> = _likelyEpic.asStateFlow()

    /** RomM has (or no longer has) [portId]'s file, found by hash or chosen by the player. */
    fun markRomm(portId: String, present: Boolean) {
        val now = bySource.value[RommSource.ID].orEmpty()
        set(RommSource.ID, if (present) now + portId else now - portId)
    }

    /** Ports of [ports] whose Steam game (the port's or a version's) is among [owned]. */
    fun updateSteam(ports: List<Port>, owned: Set<Int>) {
        val ids = if (owned.isEmpty()) emptySet() else ports.filter { port ->
            listOfNotNull(port.steam) .plus(port.forks.mapNotNull { it.steam }).any { it.appid.toInt() in owned }
        }.mapTo(LinkedHashSet()) { it.id }
        set(STEAM, ids)
    }

    /** Ports of [ports] whose GOG game (the port's or a version's) is among [owned]. */
    fun updateGog(ports: List<Port>, owned: Set<String>) {
        val ids = if (owned.isEmpty()) emptySet() else ports.filter { port ->
            (listOfNotNull(port.gogId) + port.forks.mapNotNull { it.gogId }).any { it in owned }
        }.mapTo(LinkedHashSet()) { it.id }
        set(GOG, ids)
    }

    /** Ports of [ports] whose Epic game (the port's or a version's) is among [owned]. */
    fun updateEpic(ports: List<Port>, owned: List<EpicGame>, choices: Map<String, String> = emptyMap()) {
        val sure = LinkedHashSet<String>()
        val likely = LinkedHashSet<String>()
        if (owned.isNotEmpty()) for (port in ports) {
            val matches = (listOf(null) + port.forks.filter { it.epic != null }).mapNotNull { EpicContent.match(port, owned, it, choices[port.id]) }
            if (matches.any { it.sure }) sure += port.id else if (matches.isNotEmpty()) likely += port.id
        }
        set(EpicContent.SOURCE, sure)
        _likelyEpic.value = likely
    }

    /** The player chose [port]'s Epic game: just that port, looked at again. */
    fun updateEpic(port: Port, match: EpicMatch?) {
        val sure = bySource.value[EpicContent.SOURCE].orEmpty()
        set(EpicContent.SOURCE, if (match?.sure == true) sure + port.id else sure - port.id)
        _likelyEpic.value = if (match?.sure == false) _likelyEpic.value + port.id else _likelyEpic.value - port.id
    }

    /** Disconnected from RomM: none of its matches count any more. */
    fun clearRomm() = set(RommSource.ID, emptySet())

    /** Ports of [ports] found in GameNative's [state], when it was looked at. */
    fun updateGameNative(ports: List<Port>, state: LocalFolderSource.State) {
        val ids = when (state) {
            is LocalFolderSource.State.Connected -> SourceMatches.exactPortIds(ports, state.games)
            LocalFolderSource.State.Scanning -> return
            else -> emptySet()
        }
        set(LocalFolderSource.ID, ids)
    }

    private fun set(source: String, ids: Set<String>) {
        if (bySource.value[source].orEmpty() == ids) return
        prefs.edit { if (ids.isEmpty()) remove(source) else putString(source, SourceMatches.encode(ids)) }
        bySource.value = (bySource.value + (source to ids)).filterValues { it.isNotEmpty() }
        _ready.value = SourceMatches.any(bySource.value)
    }

    private companion object {
        const val STEAM = "steam"
        const val GOG = "gog"
        val SOURCES = listOf(LocalFolderSource.ID, RommSource.ID, STEAM, GOG, EpicContent.SOURCE)
    }
}
