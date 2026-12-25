package io.github.kalasyan.recompa.core.sources

import io.github.kalasyan.recompa.core.catalog.Port

/** Where a port's file can come from, in the order its card shows them. */
enum class FileSource(val id: String) { STEAM("steam"), GOG("gog"), EPIC("epic"), ROMM("romm"), LOCAL("gamenative") }

/** What a file's card offers: the sources that have the game, and whether to say "connect one". */
data class CardSources(val shown: List<FileSource>, val connectHint: Boolean)

object FileSources {
    /**
     * The sources of a file's card: Steam, GOG, Epic, RomM, local folder, only those that have the game
     * ([have]) and are connected; with none connected, a quiet line to connect one.
     */
    fun card(have: Set<FileSource>, connected: Set<FileSource>): CardSources =
        CardSources(FileSource.entries.filter { it in have && it in connected }, connected.isEmpty())

    /** The sources that have [portId], from the matches by source id. */
    fun have(portId: String, bySource: Map<String, Set<String>>): Set<FileSource> =
        FileSource.entries.filterTo(LinkedHashSet()) { portId in bySource[it.id].orEmpty() }
}

/**
 * After a PC port is installed: "You have it on Steam: Download · 9 GB" on its page, when the game
 * is in the player's Steam, GOG or Epic (in that order), none of its files is there yet and the player
 * didn't say Not now.
 */
object StoreOffer {
    fun choose(port: Port, have: Set<FileSource>, hasFiles: Boolean, dismissed: Boolean): FileSource? {
        if (hasFiles || dismissed || !PcSourceRules.isPcPort(port)) return null
        return listOf(FileSource.STEAM, FileSource.GOG, FileSource.EPIC).firstOrNull { it in have }
    }
}

/** The library's two source filters. */
object LibraryFilters {
    /** "You have it": an exact match in some account or source. */
    fun have(portId: String, bySource: Map<String, Set<String>>): Boolean = bySource.values.any { portId in it }

    /** "Ready to play": the port is installed and its files are downloaded or prepared. */
    fun readyToPlay(portId: String, installed: Set<String>, filesReady: Set<String>): Boolean =
        portId in installed && portId in filesReady
}

/** A new build of a game the player downloaded from Steam, GOG or Epic: never fetched by itself, only offered. */
object GameUpdates {
    /** Steam's record of an install: the build id and the manifest of each depot ("build,depot:manifest,..."). */
    data class SteamRecord(val buildId: String?, val manifests: Map<Int, Long>) {
        fun encode(): String = (listOf(buildId ?: "") + manifests.map { "${it.key}:${it.value}" }).joinToString(",")

        companion object {
            fun decode(text: String?): SteamRecord? {
                val parts = text?.split(',') ?: return null
                val manifests = parts.drop(1).mapNotNull { p ->
                    val (d, m) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
                    (d.toIntOrNull() ?: return@mapNotNull null) to (m.toLongOrNull() ?: return@mapNotNull null)
                }.toMap()
                return SteamRecord(parts.firstOrNull()?.ifEmpty { null }, manifests)
            }
        }
    }

    /** Whether Steam has something newer than [saved]: another manifest for a depot it has (or another build). */
    fun steamChanged(saved: SteamRecord, current: SteamRecord): Boolean {
        if (saved.manifests.isNotEmpty() && current.manifests.isNotEmpty()) {
            return saved.manifests.any { (depot, manifest) -> current.manifests[depot]?.let { it != manifest } ?: false }
        }
        return saved.buildId != null && current.buildId != null && saved.buildId != current.buildId
    }

    /** Whether GOG's newest build differs from the one downloaded (a build the catalog fixes never changes). */
    fun gogChanged(savedBuild: String?, currentBuild: String?, fixedInCatalog: Boolean): Boolean =
        !fixedInCatalog && savedBuild != null && currentBuild != null && savedBuild != currentBuild

    /** Whether Epic's current build differs from the one downloaded. */
    fun epicChanged(savedBuild: String?, currentBuild: String?): Boolean =
        !savedBuild.isNullOrEmpty() && !currentBuild.isNullOrEmpty() && savedBuild != currentBuild
}

/** A port's own folder (`delivery: shared_folder`): whether the folder the player granted is the one the catalog names. */
object PortFolder {
    /**
     * [treeDocId] is what Android's folder picker gives ("primary:IsaacRecomp", or a card's
     * "1234-ABCD:IsaacRecomp"); [path] is the catalog's, from the storage's root. Case doesn't matter.
     */
    fun matches(treeDocId: String, path: String?): Boolean {
        val wanted = path?.trim()?.trim('/')?.takeIf { it.isNotEmpty() } ?: return true
        val chosen = treeDocId.substringAfter(':', "").trim('/')
        return chosen.equals(wanted, ignoreCase = true)
    }
}
