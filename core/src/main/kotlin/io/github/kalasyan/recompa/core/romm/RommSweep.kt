package io.github.kalasyan.recompa.core.romm

import io.github.kalasyan.recompa.core.catalog.Port

/**
 * Once a day, while connected to RomM: the catalog's ports looked up on the player's RomM by hash
 * (the files with SHA-1s), a few at a time so the server isn't flooded: at most [MAX_CALLS] calls
 * per sweep with [PAUSE_MS] between them, going on next day from where it stopped.
 */
object RommSweep {
    const val MAX_CALLS = 300
    const val PAUSE_MS = 400L

    /** The ports worth looking up, by id, starting after [cursor] and going round. */
    fun order(ports: List<Port>, cursor: String?): List<Port> {
        val eligible = ports.filter { RommSuggest.eligible(it, emptySet()).isNotEmpty() }.sortedBy { it.id }
        val at = if (cursor == null) 0 else eligible.indexOfFirst { it.id > cursor }.let { if (it < 0) 0 else it }
        return eligible.drop(at) + eligible.take(at)
    }

    /** A [RommLookup] that allows [maxCalls] calls, pausing between them; then it answers RateLimited. */
    class Budget(private val lookup: RommLookup, private val maxCalls: Int = MAX_CALLS, private val pause: () -> Unit = {}) : RommLookup {
        var calls = 0
            private set
        val spent: Boolean get() = calls >= maxCalls

        private fun <T> call(block: () -> RommResult<T>): RommResult<T> {
            if (spent) return RommResult.RateLimited
            if (calls > 0) pause()
            calls++
            return block()
        }

        override fun platforms() = call { lookup.platforms() }
        override fun romByHash(sha1: String) = call { lookup.romByHash(sha1) }
        override fun searchRoms(platformIds: List<Long>, term: String) = call { lookup.searchRoms(platformIds, term) }
    }

    /** What a sweep found: the ports RomM has, those looked at that it hasn't, and where to go on next time. */
    data class Result(val found: Map<String, List<RommSuggest.Found>>, val missing: Set<String>, val cursor: String?)

    /** Looks [ports] up in [order] until the budget runs out or RomM fails. */
    fun run(ports: List<Port>, cursor: String?, lookup: RommLookup, maxCalls: Int = MAX_CALLS, pause: () -> Unit = {},
            slugs: (Port) -> List<String> = { emptyList() }): Result {
        val budget = Budget(lookup, maxCalls, pause)
        val found = LinkedHashMap<String, List<RommSuggest.Found>>()
        val missing = LinkedHashSet<String>()
        var last = cursor
        for (port in order(ports, cursor)) {
            if (budget.spent) break
            val assets = RommSuggest.eligible(port, emptySet())
            var failed = false
            val hits = mutableListOf<RommSuggest.Found>()
            for (asset in assets) {
                when (val m = RommMatcher.match(RommMatcher.Input(asset, port.game, slugs(port), port.originalPlatform, hashOnly = true), budget)) {
                    is RommMatch.Exact -> hits += RommSuggest.Found(asset, m, asset.accepted.firstOrNull { it.sha1.equals(m.sha1, ignoreCase = true) }?.label)
                    is RommMatch.Error -> { failed = true; break }
                    else -> Unit
                }
            }
            // A port cut short is looked at again next time.
            if (failed && hits.isEmpty()) break
            if (hits.isNotEmpty()) found[port.id] = hits else missing += port.id
            last = port.id
        }
        return Result(found, missing, last)
    }
}
