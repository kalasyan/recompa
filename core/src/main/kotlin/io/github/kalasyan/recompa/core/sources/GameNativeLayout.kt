package io.github.kalasyan.recompa.core.sources

import io.github.kalasyan.recompa.core.catalog.Fork
import io.github.kalasyan.recompa.core.catalog.Port
import java.text.Normalizer
import java.util.Locale

/** A store GameNative downloads games from. */
enum class PcStore(val label: String) {
    STEAM("Steam"),
    GOG("GOG"),
    EPIC("Epic"),
    AMAZON("Amazon"),
    OTHER("PC"),
}

/**
 * A PC game installed by GameNative, as Recompa sees it: the folder it is in ([folderName], from a
 * scan of the store folders) and/or what its frontend sync file says ([title], [appId]).
 */
data class InstalledPcGame(
    val store: PcStore,
    val folderName: String? = null,
    val appId: String? = null,
    val title: String? = null,
    /** Where it is, for the source (a document id). Opaque here. */
    val ref: String? = null,
) {
    val name: String get() = title ?: folderName ?: appId ?: ""
}

/** How a game matched a port, best first. */
enum class MatchKind(val exact: Boolean) {
    STEAM_FOLDER(true),
    STORE_ID(true),
    NAME(false),
}

data class PcGameMatch(val game: InstalledPcGame, val kind: MatchKind)

/**
 * Where GameNative keeps the games it downloads, worked out from its folders alone (no code of
 * GameNative's is used).
 *
 * With its "use external storage" setting the root is `<volume>/GameNative`, and inside it:
 * `Steam/steamapps/common/<installdir>`, `GOG/games/common/<title>` and `Epic/games/<title>`. Its
 * optional "frontend sync" writes one file per installed game, `<Title>.steam` (or `.gog`, `.epic`,
 * `.amazon`, `.pcgame`) with the store's id as its text. Only Windows builds are downloaded.
 */
object GameNativeLayout {
    /** GameNative's folder on a storage volume when it uses external storage. */
    const val ROOT_NAME = "GameNative"

    /** The games folder of each store, from GameNative's root. */
    val STORE_PATHS: Map<PcStore, List<String>> = linkedMapOf(
        PcStore.STEAM to listOf("Steam", "steamapps", "common"),
        PcStore.GOG to listOf("GOG", "games", "common"),
        PcStore.EPIC to listOf("Epic", "games"),
    )

    private val SYNC_EXTENSIONS = mapOf(
        "steam" to PcStore.STEAM, "gog" to PcStore.GOG, "epic" to PcStore.EPIC,
        "amazon" to PcStore.AMAZON, "pcgame" to PcStore.OTHER,
    )

    /**
     * The games folder of each store, relative to a folder the player picked.
     *
     * [picked] is that folder's own path (its segments, as far as known: say `GameNative`, or
     * `GameNative/Steam/steamapps/common`), [children] the names in it. Picking GameNative's root
     * gives every store it has; picking a store's folder or one inside it (`Steam`, `steamapps`,
     * `common`...) gives that store alone, from there. Empty when it is none of these.
     */
    fun storePaths(picked: List<String>, children: List<String>): Map<PcStore, List<String>> {
        val segs = picked.filter { it.isNotEmpty() }
        for ((store, path) in STORE_PATHS) {
            // The longest end of the store's path that the picked folder ends with.
            for (n in path.size downTo 1) {
                val tail = path.take(n)
                if (segs.size >= n && segs.takeLast(n).zip(tail).all { (a, b) -> a.equals(b, ignoreCase = true) }) {
                    // Only "common" or "games" on their own are too vague to tell the store.
                    val vague = n == 1 && tail[0] != path[0]
                    if (!vague || (segs.size >= 2 && segs[segs.size - 2].equals(path[0], ignoreCase = true))) {
                        return mapOf(store to path.drop(n))
                    }
                }
            }
        }
        val names = children.map { it.lowercase(Locale.ROOT) }.toSet()
        return STORE_PATHS.filter { (_, path) -> path[0].lowercase(Locale.ROOT) in names }
    }

    /** The games a store's folder holds: one per folder in it. */
    fun installed(store: PcStore, folders: List<Pair<String, String?>>): List<InstalledPcGame> =
        folders.filter { (name, _) -> name.isNotBlank() && !name.startsWith(".") }
            .map { (name, ref) -> InstalledPcGame(store, folderName = name, ref = ref) }

    /** A frontend sync file (`<Title>.<store>` with the id inside), or null when it is not one. */
    fun parseSyncFile(fileName: String, content: String): InstalledPcGame? {
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0) return null
        val store = SYNC_EXTENSIONS[fileName.substring(dot + 1).lowercase(Locale.ROOT)] ?: return null
        val id = content.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        return InstalledPcGame(store, title = fileName.substring(0, dot).trim(), appId = id.ifEmpty { null })
    }

    /**
     * The installed games that are [port]'s game (with [fork]'s own store ids when it has them),
     * best first: Steam's folder name, then a store id, then a game name that looks the same
     * (not exact). Each game at most once.
     */
    fun match(port: Port, games: List<InstalledPcGame>, fork: Fork? = null): List<PcGameMatch> {
        val steam = port.steamFor(fork)
        val gogId = port.gogIdFor(fork)
        val epic = port.epicFor(fork)
        val found = LinkedHashMap<InstalledPcGame, MatchKind>()
        fun add(game: InstalledPcGame, kind: MatchKind) {
            val old = found[game]
            if (old == null || kind.ordinal < old.ordinal) found[game] = kind
        }
        val installdir = steam?.installdir
        if (installdir != null) {
            // Steam's own folder, also in a plain folder of games the player copied (OTHER).
            games.filter { (it.store == PcStore.STEAM || it.store == PcStore.OTHER) && it.folderName.equals(installdir, ignoreCase = true) }
                .forEach { add(it, MatchKind.STEAM_FOLDER) }
        }
        if (steam != null) {
            games.filter { it.store == PcStore.STEAM && it.appId == steam.appid.toString() }
                .forEach { add(it, MatchKind.STORE_ID) }
        }
        if (gogId != null) {
            games.filter { it.store == PcStore.GOG && it.appId == gogId }.forEach { add(it, MatchKind.STORE_ID) }
        }
        if (epic != null) {
            val wanted = normalize(epic)
            games.filter {
                it.store == PcStore.EPIC && (it.appId.equals(epic, ignoreCase = true) ||
                    (wanted.isNotEmpty() && (normalize(it.title.orEmpty()) == wanted ||
                        normalize(it.folderName.orEmpty()) == wanted)))
            }.forEach { add(it, MatchKind.STORE_ID) }
        }
        val names = listOfNotNull(port.game, port.name, fork?.name).map(::normalize).filter { it.isNotEmpty() }.toSet()
        games.filter { game ->
            listOfNotNull(game.title, game.folderName).any { normalize(it) in names }
        }.forEach { add(it, MatchKind.NAME) }
        return found.entries.sortedBy { it.value.ordinal }.map { PcGameMatch(it.key, it.value) }
    }

    /**
     * Where a game GameNative installed is, as the player sees it in a file picker: the folders from
     * the volume, `GameNative/Steam/steamapps/common/<folder>` for a Steam game.
     */
    fun pickerPath(store: PcStore, folderName: String): List<String> =
        listOf(ROOT_NAME) + (STORE_PATHS[store] ?: emptyList()) + folderName

    private val MARKS = Regex("[™®©]")
    private val ACCENTS = Regex("\\p{M}+")
    private val SYMBOLS = Regex("[^a-z0-9]+")

    /** A game name without accents, symbols, punctuation, case or a leading "The". */
    fun normalize(name: String): String {
        val plain = Normalizer.normalize(name.replace(MARKS, ""), Normalizer.Form.NFKD)
            .replace(ACCENTS, "")
            .lowercase(Locale.ROOT)
            .replace("&", " and ")
            .replace(SYMBOLS, " ")
            .trim()
        return plain.removePrefix("the ").trim()
    }
}
