package io.github.kalasyan.recompa.core.romm

import io.github.kalasyan.recompa.core.catalog.Asset
import io.github.kalasyan.recompa.core.catalog.Port

/**
 * After a port is installed for the first time: whether to look for its files on the player's RomM
 * (by hash only, quietly), and what that found. The app keeps what is found as a suggestion on the
 * port's page ("Your RomM has the ROM"), never as a system notification.
 */
object RommSuggest {
    /** The same port is looked at again only after this long. */
    const val MIN_INTERVAL_MS: Long = 24 * 60 * 60 * 1000L

    /** The whole check gives up after this long. */
    const val TIMEOUT_MS: Long = 15_000L

    /** The files worth looking for: ones RomM can have, with hashes to look them up, not chosen yet. */
    fun eligible(port: Port, chosen: Set<String>): List<Asset> =
        (port.assets + port.forks.flatMap { it.assets }).distinctBy { it.id }
            .filter { RommMatcher.canUse(it) && it.accepted.isNotEmpty() && it.id !in chosen }

    fun shouldCheck(connected: Boolean, dismissed: Boolean, lastCheckedMs: Long?, nowMs: Long, eligible: List<Asset>): Boolean =
        connected && !dismissed && eligible.isNotEmpty() && (lastCheckedMs == null || nowMs - lastCheckedMs >= MIN_INTERVAL_MS)

    /** A file found: which asset, the game and file on RomM, and the label of the accepted file it is. */
    data class Found(val asset: Asset, val match: RommMatch.Exact, val acceptedLabel: String?)

    /**
     * Looks each eligible file up by hash. Errors (no network, a token RomM turned down) end it
     * quietly with what was found so far.
     */
    fun find(port: Port, assets: List<Asset>, slugs: List<String>, platformName: String, lookup: RommLookup): List<Found> {
        val found = mutableListOf<Found>()
        for (asset in assets) {
            when (val m = RommMatcher.match(RommMatcher.Input(asset, port.game, slugs, platformName, hashOnly = true), lookup)) {
                is RommMatch.Exact -> found += Found(asset, m, asset.accepted.firstOrNull { it.sha1.equals(m.sha1, ignoreCase = true) }?.label)
                is RommMatch.Error -> return found
                else -> Unit
            }
        }
        return found
    }
}
