package io.github.kalasyan.recompa.core.sources

import io.github.kalasyan.recompa.core.catalog.Port

/**
 * The ports whose game the player surely has in a source (an exact match: a store id or Steam's own
 * folder name), from the last look at each source. It drives "Ready to play" in the library and the
 * "You have it" chip on a port's page, and never leaves the device.
 */
object SourceMatches {
    /** Port ids (of [ports]) with an exact match among [games], for the port or any of its versions. */
    fun exactPortIds(ports: List<Port>, games: List<InstalledPcGame>): Set<String> {
        if (games.isEmpty()) return emptySet()
        return ports.filter { port ->
            GameNativeLayout.match(port, games).any { it.kind.exact } ||
                port.forks.any { fork ->
                    (fork.steam != null || fork.gogId != null || fork.epic != null) &&
                        GameNativeLayout.match(port, games, fork).any { it.kind.exact }
                }
        }.mapTo(LinkedHashSet()) { it.id }
    }

    /** The ports found in any source, by source id. */
    fun any(bySource: Map<String, Set<String>>): Set<String> = bySource.values.flatten().toSet()

    /** Kept on the device as text: one port id per line, sorted. */
    fun encode(ids: Set<String>): String = ids.sorted().joinToString("\n")

    fun decode(text: String?): Set<String> = text.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
}
